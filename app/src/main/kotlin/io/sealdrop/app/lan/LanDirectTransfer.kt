package io.sealdrop.app.lan

import io.sealdrop.app.transfer.SavedDownload
import io.sealdrop.core.crypto.Base64Url
import io.sealdrop.core.crypto.ChainedHasher
import io.sealdrop.core.crypto.CryptoEngine
import io.sealdrop.core.crypto.LanControlMessage
import io.sealdrop.core.crypto.LanCrypto
import io.sealdrop.core.crypto.LanManifest
import io.sealdrop.core.crypto.P2PCrypto
import io.sealdrop.core.crypto.StreamingCrypto
import io.sealdrop.app.security.VaultInboxEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

data class IncomingLanOffer(
    val offerId: String,
    val inboxId: String,
    val manifest: LanManifest,
    val peerAddress: String,
)

sealed class LanTransferPhase {
    data object Idle : LanTransferPhase()
    data object Connecting : LanTransferPhase()
    data object WaitingForAccept : LanTransferPhase()
    data object Transferring : LanTransferPhase()
    data class Completed(val verified: Boolean) : LanTransferPhase()
    data class Failed(val message: String) : LanTransferPhase()
}

data class LanTransferState(
    val isSending: Boolean = false,
    val phase: LanTransferPhase = LanTransferPhase.Idle,
    val filename: String = "",
    val totalBytes: Long = 0L,
    val bytesTransferred: Long = 0L,
    val progress: Float = 0f,
    val savedDownload: SavedDownload? = null,
) {
    val isActive: Boolean
        get() = phase is LanTransferPhase.Connecting ||
            phase is LanTransferPhase.WaitingForAccept ||
            phase is LanTransferPhase.Transferring
}

private class PendingIncomingLanSession(
    val offerId: String,
    val inboxId: String,
    val manifest: LanManifest,
    val dataKey: ByteArray,
    val socket: Socket,
    val input: DataInputStream,
    val output: DataOutputStream,
) {
    fun clearAndClose() {
        dataKey.fill(0)
        runCatching { socket.close() }
    }
}

/**
 * Direct LAN TCP transport implementing `sealdrop-lan-tcp-v1`.
 * Strictly length-prefixed (`[uint32 BE len][payload]`, max 131_072 bytes),
 * X-Wing key-wrapped, AES-256-GCM frame-encrypted, chained SHA-256 verified.
 */
class LanDirectTransfer(
    private val scope: CoroutineScope,
    private val cacheDir: File,
    private val commitDownload: suspend (tempFile: File, filename: String, mimeType: String) -> SavedDownload?,
    private val sanitizeFilename: (String) -> String = { it },
    private val sanitizeMimeType: (String) -> String = { it },
) {
    private val _incomingOffer = MutableStateFlow<IncomingLanOffer?>(null)
    val incomingOffer: StateFlow<IncomingLanOffer?> = _incomingOffer.asStateFlow()

    private val _transferState = MutableStateFlow(LanTransferState())
    val transferState: StateFlow<LanTransferState> = _transferState.asStateFlow()

    private val sessionLock = Any()
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var offerTimeoutJob: Job? = null
    private var activeJob: Job? = null
    private var pendingSession: PendingIncomingLanSession? = null
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var serverPort: Int? = null

    val listeningPort: Int?
        get() = serverPort

    fun startServer(inboxProvider: () -> List<VaultInboxEntry>): Int? {
        synchronized(sessionLock) {
            if (serverSocket?.isClosed == false && serverPort != null) {
                return serverPort
            }
        }
        val socket = runCatching {
            ServerSocket(0).apply { reuseAddress = true }
        }.getOrNull() ?: return null
        val port = socket.localPort
        synchronized(sessionLock) {
            serverSocket = socket
            serverPort = port
        }
        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) {
                        handleIncomingConnection(client, inboxProvider)
                    }
                }
            } finally {
                synchronized(sessionLock) {
                    if (serverSocket === socket) {
                        serverSocket = null
                        serverPort = null
                    }
                }
                runCatching { socket.close() }
            }
        }
        return port
    }

    fun stopServer() {
        val (srv, job) = synchronized(sessionLock) {
            val s = serverSocket
            val j = acceptJob
            serverSocket = null
            acceptJob = null
            serverPort = null
            s to j
        }
        job?.cancel()
        runCatching { srv?.close() }
        declinePendingSync()
    }

    fun stopAll() {
        stopServer()
        cancelTransfer()
    }

    fun cancelTransfer() {
        activeJob?.cancel()
        activeJob = null
        runCatching { activeSocket?.close() }
        activeSocket = null
        declinePendingSync()
        if (_transferState.value.isActive) {
            _transferState.value = _transferState.value.copy(
                phase = LanTransferPhase.Failed("LAN transfer cancelled."),
            )
        }
    }

    fun resetState() {
        if (!_transferState.value.isActive) {
            _transferState.value = LanTransferState()
        }
    }

    fun sendFile(
        host: String,
        port: Int,
        targetInboxId: String,
        targetPublicKey: String,
        stagedFile: File,
        displayName: String,
        mimeType: String,
        senderName: String? = null,
        note: String? = null,
        ownsFile: Boolean = false,
        onComplete: ((Boolean) -> Unit)? = null,
    ) {
        activeJob?.cancel()
        activeJob = scope.launch {
            val ok = try {
                sendFileSuspend(
                    host = host,
                    port = port,
                    targetInboxId = targetInboxId,
                    targetPublicKey = targetPublicKey,
                    stagedFile = stagedFile,
                    displayName = displayName,
                    mimeType = mimeType,
                    senderName = senderName,
                    note = note,
                    ownsFile = ownsFile,
                )
            } catch (_: CancellationException) {
                false
            } catch (err: Throwable) {
                _transferState.value = _transferState.value.copy(
                    phase = LanTransferPhase.Failed(
                        err.message?.takeIf { it.isNotBlank() } ?: "LAN transfer failed.",
                    ),
                )
                false
            }
            onComplete?.invoke(ok)
        }
    }

    internal suspend fun sendFileSuspend(
        host: String,
        port: Int,
        targetInboxId: String,
        targetPublicKey: String,
        stagedFile: File,
        displayName: String,
        mimeType: String,
        senderName: String? = null,
        note: String? = null,
        ownsFile: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            require(port in 1..65_535) { "Invalid LAN port." }
            require(stagedFile.exists() && stagedFile.length() > 0L) {
                "Direct LAN transfer requires a non-empty file."
            }
            val addr = InetAddress.getByName(host)
            require(isAllowedLanAddress(addr)) { "Refusing direct TCP connection to non-LAN address." }

            val fileSize = stagedFile.length()
            val cleanName = sanitizeFilename(displayName.ifBlank { stagedFile.name })
            val cleanMime = sanitizeMimeType(mimeType)
            val cleanSender = senderName?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
            val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }?.take(1000)

            _transferState.value = LanTransferState(
                isSending = true,
                phase = LanTransferPhase.Connecting,
                filename = cleanName,
                totalBytes = fileSize,
            )

            val chunkSize = P2PCrypto.CHUNK_SIZE_BYTES
            val chunkCountLong = (fileSize + chunkSize - 1L) / chunkSize
            require(chunkCountLong in 1L..Int.MAX_VALUE.toLong()) { "File has too many chunks." }
            val chunkCount = chunkCountLong.toInt()
            val baseIv = CryptoEngine.generateIv()

            val manifest = LanManifest(
                filename = cleanName,
                mimeType = cleanMime,
                sizeBytes = fileSize,
                chunkSizeBytes = chunkSize,
                chunkCount = chunkCount,
                baseIv = Base64Url.encode(baseIv),
                senderName = cleanSender,
                note = cleanNote,
            )
            val sealed = LanCrypto.createHello(manifest, targetInboxId, targetPublicKey)
            val socket = Socket()
            activeSocket = socket
            try {
                socket.connect(InetSocketAddress(addr, port), CONNECT_TIMEOUT_MS)
                socket.soTimeout = IO_TIMEOUT_MS
                socket.tcpNoDelay = true
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())

                writeFrame(output, LanCrypto.encodeHello(sealed.hello))
                _transferState.value = _transferState.value.copy(phase = LanTransferPhase.WaitingForAccept)

                val responseFrame = readFrame(input)
                val responseCtrl = P2PCrypto.decryptControlFrame(
                    frame = responseFrame,
                    dataKey = sealed.dataKey,
                    roomId = targetInboxId,
                    expectedSeq = LanCrypto.CONTROL_SEQ_ACCEPT,
                )
                val responseMsg = LanCrypto.decodeControlJson(responseCtrl.payloadJson)
                if (responseMsg.type == "cancel") {
                    _transferState.value = _transferState.value.copy(
                        phase = LanTransferPhase.Failed("Recipient declined the transfer."),
                    )
                    return@withContext false
                }
                if (responseMsg.type != "accept") {
                    throw IllegalStateException("Unexpected LAN handshake response.")
                }

                _transferState.value = _transferState.value.copy(phase = LanTransferPhase.Transferring)
                val hasher = ChainedHasher()
                val buf = ByteArray(chunkSize)
                var sentBytes = 0L
                FileInputStream(stagedFile).use { fis ->
                    for (idx in 0 until chunkCount) {
                        val expectedLen = minOf(chunkSize.toLong(), fileSize - sentBytes).toInt()
                        val got = StreamingCrypto.readFully(fis, buf, expectedLen)
                        if (got != expectedLen) {
                            throw EOFException("File changed during LAN transfer.")
                        }
                        val chunk = if (got == buf.size) buf else buf.copyOf(got)
                        hasher.update(chunk)
                        val frame = P2PCrypto.encryptChunk(
                            plaintext = chunk,
                            dataKey = sealed.dataKey,
                            baseIv = baseIv,
                            roomId = targetInboxId,
                            chunkIndex = idx,
                        )
                        writeFrame(output, frame)
                        sentBytes += got
                        _transferState.value = _transferState.value.copy(
                            bytesTransferred = sentBytes,
                            progress = (sentBytes.toFloat() / fileSize.toFloat()).coerceIn(0f, 1f),
                        )
                    }
                }
                buf.fill(0)

                val digest = hasher.digest() ?: throw IllegalStateException("Missing transfer hash.")
                val eofJson = LanCrypto.encodeControlJson(
                    LanControlMessage(type = "eof", sha256 = Base64Url.encode(digest)),
                )
                writeFrame(
                    output,
                    P2PCrypto.encryptControlFrame(
                        plaintextJson = eofJson,
                        dataKey = sealed.dataKey,
                        roomId = targetInboxId,
                        seq = LanCrypto.CONTROL_SEQ_EOF,
                    ),
                )

                val ackFrame = readFrame(input)
                val ackCtrl = P2PCrypto.decryptControlFrame(
                    frame = ackFrame,
                    dataKey = sealed.dataKey,
                    roomId = targetInboxId,
                    expectedSeq = LanCrypto.CONTROL_SEQ_ACK,
                )
                val ackMsg = LanCrypto.decodeControlJson(ackCtrl.payloadJson)
                val verified = ackMsg.type == "ack" && ackMsg.ok == true
                _transferState.value = _transferState.value.copy(
                    phase = LanTransferPhase.Completed(verified = verified),
                    progress = if (verified) 1f else _transferState.value.progress,
                )
                verified
            } finally {
                sealed.clear()
                runCatching { socket.close() }
                if (activeSocket === socket) activeSocket = null
            }
        } finally {
            if (ownsFile) runCatching { stagedFile.delete() }
        }
    }

    fun acceptIncoming() {
        activeJob?.cancel()
        activeJob = scope.launch {
            acceptIncomingSuspend()
        }
    }

    internal suspend fun acceptIncomingSuspend(): Boolean = withContext(Dispatchers.IO) {
        val session = synchronized(sessionLock) {
            val s = pendingSession ?: return@withContext false
            pendingSession = null
            offerTimeoutJob?.cancel()
            offerTimeoutJob = null
            _incomingOffer.value = null
            s
        }
        activeSocket = session.socket
        val tempFile = File(cacheDir, "lan_recv_${UUID.randomUUID()}.part")
        try {
            val manifest = session.manifest
            val baseIv = Base64Url.decodeExact(manifest.baseIv, P2PCrypto.IV_BYTES, "LAN baseIv")
            _transferState.value = LanTransferState(
                isSending = false,
                phase = LanTransferPhase.Transferring,
                filename = sanitizeFilename(manifest.filename),
                totalBytes = manifest.sizeBytes,
            )

            session.socket.soTimeout = IO_TIMEOUT_MS
            val acceptJson = LanCrypto.encodeControlJson(LanControlMessage(type = "accept"))
            writeFrame(
                session.output,
                P2PCrypto.encryptControlFrame(
                    plaintextJson = acceptJson,
                    dataKey = session.dataKey,
                    roomId = session.inboxId,
                    seq = LanCrypto.CONTROL_SEQ_ACCEPT,
                ),
            )

            val hasher = ChainedHasher()
            var received = 0L
            FileOutputStream(tempFile).use { fos ->
                for (idx in 0 until manifest.chunkCount) {
                    val frame = readFrame(session.input)
                    val plain = P2PCrypto.decryptChunk(
                        frame = frame,
                        dataKey = session.dataKey,
                        baseIv = baseIv,
                        roomId = session.inboxId,
                        expectedChunkIndex = idx,
                    )
                    try {
                        val expectedLen = minOf(manifest.chunkSizeBytes.toLong(), manifest.sizeBytes - received)
                        if (plain.size.toLong() != expectedLen) {
                            throw IllegalStateException("Unexpected LAN chunk size.")
                        }
                        hasher.update(plain)
                        fos.write(plain)
                        received += plain.size.toLong()
                        _transferState.value = _transferState.value.copy(
                            bytesTransferred = received,
                            progress = (received.toFloat() / manifest.sizeBytes.toFloat()).coerceIn(0f, 1f),
                        )
                    } finally {
                        plain.fill(0)
                    }
                }
            }

            val eofFrame = readFrame(session.input)
            val eofCtrl = P2PCrypto.decryptControlFrame(
                frame = eofFrame,
                dataKey = session.dataKey,
                roomId = session.inboxId,
                expectedSeq = LanCrypto.CONTROL_SEQ_EOF,
            )
            val eofMsg = LanCrypto.decodeControlJson(eofCtrl.payloadJson)
            val actualHash = hasher.digest()?.let { Base64Url.encode(it) }
            val expectedHash = eofMsg.sha256
            val verified = eofMsg.type == "eof" &&
                expectedHash != null &&
                actualHash != null &&
                received == manifest.sizeBytes &&
                StreamingCrypto.constantTimeEquals(actualHash, expectedHash)

            val saved = if (verified) {
                commitDownload(
                    tempFile,
                    sanitizeFilename(manifest.filename),
                    sanitizeMimeType(manifest.mimeType),
                )
            } else {
                null
            }

            runCatching {
                val ackJson = LanCrypto.encodeControlJson(LanControlMessage(type = "ack", ok = verified))
                writeFrame(
                    session.output,
                    P2PCrypto.encryptControlFrame(
                        plaintextJson = ackJson,
                        dataKey = session.dataKey,
                        roomId = session.inboxId,
                        seq = LanCrypto.CONTROL_SEQ_ACK,
                    ),
                )
            }

            _transferState.value = _transferState.value.copy(
                phase = LanTransferPhase.Completed(verified = verified),
                progress = if (verified) 1f else _transferState.value.progress,
                savedDownload = saved,
            )
            verified
        } catch (err: CancellationException) {
            throw err
        } catch (err: Throwable) {
            _transferState.value = _transferState.value.copy(
                phase = LanTransferPhase.Failed(
                    err.message?.takeIf { it.isNotBlank() } ?: "LAN receive failed.",
                ),
            )
            false
        } finally {
            runCatching { tempFile.delete() }
            if (activeSocket === session.socket) activeSocket = null
            session.clearAndClose()
        }
    }

    fun declineIncoming() {
        scope.launch(Dispatchers.IO) {
            declinePendingSync()
        }
    }

    internal suspend fun declineIncomingSuspend() = withContext(Dispatchers.IO) {
        declinePendingSync()
    }

    private fun declinePendingSync() {
        val session = synchronized(sessionLock) {
            val s = pendingSession ?: return
            pendingSession = null
            offerTimeoutJob?.cancel()
            offerTimeoutJob = null
            _incomingOffer.value = null
            s
        }
        runCatching {
            val cancelJson = LanCrypto.encodeControlJson(LanControlMessage(type = "cancel"))
            writeFrame(
                session.output,
                P2PCrypto.encryptControlFrame(
                    plaintextJson = cancelJson,
                    dataKey = session.dataKey,
                    roomId = session.inboxId,
                    seq = LanCrypto.CONTROL_SEQ_ACCEPT,
                ),
            )
        }
        session.clearAndClose()
    }

    private fun handleIncomingConnection(
        socket: Socket,
        inboxProvider: () -> List<VaultInboxEntry>,
    ) {
        var handedOff = false
        var openedDataKey: ByteArray? = null
        try {
            val busy = synchronized(sessionLock) {
                pendingSession != null || _transferState.value.isActive
            }
            if (busy) {
                runCatching { socket.close() }
                return
            }
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            socket.tcpNoDelay = true
            val input = DataInputStream(socket.getInputStream())
            val output = DataOutputStream(socket.getOutputStream())
            val helloBytes = readFrame(input)
            val hello = LanCrypto.decodeHello(helloBytes)
            val inbox = inboxProvider().firstOrNull { it.inboxId.equals(hello.inboxId, ignoreCase = true) }
                ?: return
            val opened = LanCrypto.openHello(hello, inbox.inboxId, inbox.secretKeyFragment)
            openedDataKey = opened.dataKey
            val offerId = UUID.randomUUID().toString()
            val peerAddress = socket.inetAddress?.hostAddress ?: "LAN"
            val session = PendingIncomingLanSession(
                offerId = offerId,
                inboxId = inbox.inboxId,
                manifest = opened.manifest,
                dataKey = opened.dataKey,
                socket = socket,
                input = input,
                output = output,
            )
            val acceptedAsPending = synchronized(sessionLock) {
                if (pendingSession != null || _transferState.value.isActive) {
                    false
                } else {
                    pendingSession = session
                    offerTimeoutJob?.cancel()
                    offerTimeoutJob = scope.launch(Dispatchers.IO) {
                        delay(OFFER_TIMEOUT_MS)
                        val stillSame = synchronized(sessionLock) { pendingSession?.offerId == offerId }
                        if (stillSame) declinePendingSync()
                    }
                    _incomingOffer.value = IncomingLanOffer(
                        offerId = offerId,
                        inboxId = inbox.inboxId,
                        manifest = opened.manifest,
                        peerAddress = peerAddress,
                    )
                    true
                }
            }
            if (acceptedAsPending) {
                handedOff = true
            }
        } catch (_: Throwable) {
            // Silently close unauthenticated or malformed LAN connections.
        } finally {
            if (!handedOff) {
                openedDataKey?.fill(0)
                runCatching { socket.close() }
            }
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val HANDSHAKE_TIMEOUT_MS = 15_000
        private const val IO_TIMEOUT_MS = 30_000
        private const val OFFER_TIMEOUT_MS = 30_000L

        internal fun writeFrame(output: DataOutputStream, payload: ByteArray) {
            require(payload.isNotEmpty() && payload.size <= LanCrypto.MAX_FRAME_BYTES) {
                "Invalid LAN frame size: ${payload.size}"
            }
            output.writeInt(payload.size)
            output.write(payload)
            output.flush()
        }

        internal fun readFrame(input: DataInputStream): ByteArray {
            val len = input.readInt()
            require(len in 1..LanCrypto.MAX_FRAME_BYTES) { "Invalid LAN frame length: $len" }
            val buf = ByteArray(len)
            input.readFully(buf)
            return buf
        }

        internal fun isAllowedLanAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress || addr.isMulticastAddress) return false
            if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress) return true
            if (addr is Inet6Address) {
                val raw = addr.address
                if (raw.isNotEmpty() && (raw[0].toInt() and 0xFE) == 0xFC) return true
            }
            return false
        }
    }
}
