package io.sealdrop.app.p2p

import android.webkit.WebView
import io.sealdrop.app.transfer.SavedDownload
import io.sealdrop.core.api.BrowserAuthGrant
import io.sealdrop.core.api.P2PIceServer
import io.sealdrop.core.api.P2PRoomCreateRequest
import io.sealdrop.core.api.SealDropClient
import io.sealdrop.core.crypto.Base64Url
import io.sealdrop.core.crypto.ChainedHasher
import io.sealdrop.core.crypto.CryptoEngine
import io.sealdrop.core.crypto.P2PCrypto
import io.sealdrop.core.crypto.P2PEncryptedSignal
import io.sealdrop.core.crypto.P2PRole as CryptoP2PRole
import io.sealdrop.core.crypto.P2PRoomKeys
import io.sealdrop.core.crypto.StreamingCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.time.Instant
import java.util.UUID
import kotlin.math.min

enum class P2PRole {
    IDLE,
    SENDING,
    RECEIVING,
}

sealed class P2PPhase {
    data object Idle : P2PPhase()
    data object CreatingRoom : P2PPhase()
    data object WaitingForPeer : P2PPhase()
    data object Connecting : P2PPhase()
    data object WaitingForAccept : P2PPhase()
    data object ReadyToAccept : P2PPhase()
    data object Transferring : P2PPhase()
    data object Reconnecting : P2PPhase()
    data class Completed(val verified: Boolean) : P2PPhase()
    data class Failed(val message: String) : P2PPhase()
}

data class P2PSessionState(
    val role: P2PRole = P2PRole.IDLE,
    val phase: P2PPhase = P2PPhase.Idle,
    val shareLink: String? = null,
    val roomId: String? = null,
    val expiresAtIso: String? = null,
    val filename: String = "",
    val mimeType: String = "application/octet-stream",
    val totalBytes: Long = 0L,
    val bytesTransferred: Long = 0L,
    val progress: Float = 0f,
    val startedAtMs: Long? = null,
    val note: String? = null,
    val savedDownload: SavedDownload? = null,
) {
    val isActive: Boolean
        get() = role != P2PRole.IDLE &&
            phase !is P2PPhase.Idle &&
            phase !is P2PPhase.Completed &&
            phase !is P2PPhase.Failed
}

@Serializable
internal data class P2PFileManifest(
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
    val chunkSizeBytes: Int,
    val chunkCount: Int,
    val baseIv: String,
    val note: String? = null,
)

@Serializable
internal data class P2PSignalPayload(
    val kind: String, // "sdp" | "ice" | "ice_restart_request" | "pc_reset" | "pc_reset_request"
    val description: P2PSessionDescription? = null,
    val candidate: P2PIceCandidatePayload? = null,
    val generation: Int? = null,
)

@Serializable
internal data class P2PControlPayload(
    val type: String, // "manifest" | "accept" | "eof" | "ack" | "cancel"
    val manifest: P2PFileManifest? = null,
    val resumeFromChunk: Int? = null,
    val sha256: String? = null,
    val ok: Boolean? = null,
)

@Serializable
private data class P2PServerMessage(
    val type: String,
    val from: String? = null,
    val seq: Long? = null,
    val iv: String? = null,
    val ct: String? = null,
    val role: String? = null,
    @SerialName("ice_servers") val iceServers: List<P2PIceServer>? = null,
)

@Serializable
private data class P2PClientAuthMessage(
    val type: String = "auth",
    val role: String,
    val token: String,
    @SerialName("reconnect_token") val reconnectToken: String? = null,
)

@Serializable
private data class P2PClientSignalMessage(
    val type: String = "signal",
    val seq: Long,
    val iv: String,
    val ct: String,
)

/**
 * Direct P2P (WebRTC) session engine matching `apps/web/src/lib/p2p.ts` and
 * `apps/macos/SealDropMac/App/MacP2PSessionManager.swift` wire-for-wire.
 */
class P2PSessionManager(
    private val scope: CoroutineScope,
    private val httpClient: OkHttpClient,
    private val cacheDir: File,
    private val transportFactory: () -> P2PWebRTCTransport,
    private val commitDownload: suspend (tempFile: File, filename: String, mimeType: String) -> SavedDownload?,
    private val resolveRoomAuth: suspend (client: SealDropClient, origin: String, plusToken: String?) -> Pair<String?, BrowserAuthGrant?>,
    private val sanitizeFilename: (String) -> String = { it },
    private val sanitizeMimeType: (String) -> String = { it },
) {
    private val wireJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    private val _state = MutableStateFlow(P2PSessionState())
    val state: StateFlow<P2PSessionState> = _state.asStateFlow()

    private val _webViewFlow = MutableStateFlow<WebView?>(null)
    val webViewFlow: StateFlow<WebView?> = _webViewFlow.asStateFlow()

    private val stateMutex = Mutex()
    private val chainLock = Any()
    private val lowWaterLock = Any()
    private val lowWaterWaiters = mutableListOf<CompletableDeferred<Unit>>()
    private var lowWaterGen: Long = 0L

    // Session runtime handles
    @Volatile private var sessionId: String = UUID.randomUUID().toString()
    private var transport: P2PWebRTCTransport? = null
    private var webViewObserverJob: Job? = null
    private var webSocket: WebSocket? = null
    private var keepaliveJob: Job? = null
    private var pongJob: Job? = null
    private var reconnectJob: Job? = null
    private var iceGraceJob: Job? = null
    private var iceRestartFallbackJob: Job? = null
    private var recoveryDeadlineJob: Job? = null
    private var ackTimeoutJob: Job? = null
    private var sendLoopJob: Job? = null
    private var messageChainJob: Job? = null
    private var signalChainJob: Job? = null

    // Crypto & room state
    private var origin: String = SealDropClient.DEFAULT_BASE_URL
    private var roomKeys: P2PRoomKeys? = null
    private var authToken: String? = null
    private var joinToken: String? = null
    private var reconnectToken: String? = null
    private var roomExpiresAtMs: Long? = null
    private var iceServers: List<P2PIceServer> = DEFAULT_ICE_SERVERS

    // Signaling & WebRTC state
    private var outSeq: Long = 0L
    private var lastPeerSeq: Long = -1L
    private var generation: Int = 0
    private var activeEpoch: Int = 0
    private var resumeAttempts: Int = 0
    private var remoteDescSet: Boolean = false
    private val pendingIce = mutableListOf<P2PIceCandidatePayload>()
    private var wsAuthed: Boolean = false
    private var counterpartPresent: Boolean = false
    private var permanentlyClosed: Boolean = false
    private var reconnectAttempt: Int = 0
    private var pcActive: Boolean = false
    private var channelOpened: Boolean = false
    private var degraded: Boolean = false
    private var iceRestartInFlight: Boolean = false
    private var iceRestartAttemptedForGen: Boolean = false
    private var pendingIceRestart: Boolean = false
    private var pendingRebuild: Boolean = false
    private var pendingPcResetGen: Int? = null
    private var lastConnectionState: String = "new"
    private var lastIceState: String = "new"

    // Transfer state (preserved across PC replacements)
    private var stagedSendFile: File? = null
    private var deleteStagedSendFile: Boolean = false
    private var sendRaf: RandomAccessFile? = null
    private var receiveTempFile: File? = null
    private var receiveOut: FileOutputStream? = null
    private var hasher = ChainedHasher()
    private var nextChunkToHash: Int = 0
    private var lastResumeFrom: Int = 0
    private var chunkCount: Int = 0
    private var epochBaseIv: ByteArray? = null
    private var transferStarted: Boolean = false
    @Volatile private var acceptReceivedForEpoch: Boolean = false
    @Volatile private var eofSentForEpoch: Boolean = false
    @Volatile private var finishingReceive: Boolean = false
    private var manifest: P2PFileManifest? = null
    private var accepted: Boolean = false
    private var expectedChunk: Int = 0
    private var lastControlSeq: Long = -1L
    private var waitingForResumedManifest: Boolean = false

    fun startSend(
        origin: String,
        stagedFile: File,
        displayName: String,
        mimeType: String,
        note: String?,
        plusToken: String?,
        ownsFile: Boolean = true,
        onRoomCreated: (suspend (roomId: String, masterKeyBase64Url: String) -> Unit)? = null,
    ) {
        scope.launch {
            startSendSuspend(
                origin = origin,
                stagedFile = stagedFile,
                displayName = displayName,
                mimeType = mimeType,
                note = note,
                plusToken = plusToken,
                ownsFile = ownsFile,
                onRoomCreated = onRoomCreated,
            )
        }
    }

    internal suspend fun startSendSuspend(
        origin: String,
        stagedFile: File,
        displayName: String,
        mimeType: String,
        note: String?,
        plusToken: String?,
        ownsFile: Boolean = true,
        connectSignaling: Boolean = true,
        onRoomCreated: (suspend (roomId: String, masterKeyBase64Url: String) -> Unit)? = null,
    ) {
        resetInternal()
        if (!stagedFile.exists() || stagedFile.length() <= 0L) {
            if (ownsFile) stagedFile.delete()
            _state.value = P2PSessionState(
                role = P2PRole.SENDING,
                phase = P2PPhase.Failed("Direct P2P requires a non-empty file."),
            )
            return
        }

        val currentSession = sessionId
        val sizeBytes = stagedFile.length()
        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }?.take(1000)
        val cleanName = sanitizeFilename(displayName.ifBlank { stagedFile.name })
        val cleanMime = sanitizeMimeType(mimeType)

        stateMutex.withLock {
            this.origin = origin.trimEnd('/')
            this.stagedSendFile = stagedFile
            this.deleteStagedSendFile = ownsFile
            this.chunkCount = maxOf(1, ((sizeBytes + P2PCrypto.CHUNK_SIZE_BYTES - 1L) / P2PCrypto.CHUNK_SIZE_BYTES).toInt())
            this.hasher = ChainedHasher()
            this.nextChunkToHash = 0
            this.lastResumeFrom = 0
        }

        _state.value = P2PSessionState(
            role = P2PRole.SENDING,
            phase = P2PPhase.CreatingRoom,
            filename = cleanName,
            mimeType = cleanMime,
            totalBytes = sizeBytes,
            note = cleanNote,
        )

        if (!connectSignaling) return

        val masterKey = P2PCrypto.generateMasterKey()
        try {
            val client = SealDropClient(baseUrl = origin, http = httpClient)
            val (_, joinTokenHash) = P2PCrypto.deriveJoinToken(masterKey)
            val (turnstileToken, grant) = resolveRoomAuth(client, origin, plusToken)
            if (sessionId != currentSession) return

            val room = withContext(Dispatchers.IO) {
                client.createP2PRoom(
                    request = P2PRoomCreateRequest(
                        joinTokenHash = joinTokenHash,
                        turnstileToken = turnstileToken,
                    ),
                    grant = grant,
                    plusToken = plusToken,
                )
            }
            if (sessionId != currentSession) return

            val keys = P2PCrypto.deriveRoomKeys(masterKey, room.roomId)
            val link = P2PCrypto.buildLink(room.roomId, masterKey, origin = this.origin)
            val raf = withContext(Dispatchers.IO) { RandomAccessFile(stagedFile, "r") }
            val expiresMs = runCatching { Instant.parse(room.expiresAt).toEpochMilli() }.getOrNull()

            stateMutex.withLock {
                if (sessionId != currentSession) {
                    runCatching { raf.close() }
                    keys.clear()
                    return
                }
                this.roomKeys = keys
                this.authToken = room.hostToken
                this.iceServers = room.iceServers.ifEmpty { DEFAULT_ICE_SERVERS }
                this.roomExpiresAtMs = expiresMs
                this.sendRaf = raf
            }

            _state.value = _state.value.copy(
                phase = P2PPhase.WaitingForPeer,
                shareLink = link,
                roomId = room.roomId,
                expiresAtIso = room.expiresAt,
            )
            connectSocket(currentSession)
            onRoomCreated?.invoke(room.roomId, Base64Url.encode(masterKey))
        } catch (err: CancellationException) {
            if (sessionId == currentSession && currentCoroutineContext().isActive) {
                fail(err.message?.takeIf { it.isNotBlank() } ?: "Verification was cancelled.")
                return
            }
            throw err
        } catch (err: Throwable) {
            if (sessionId == currentSession) {
                fail(err.message?.takeIf { it.isNotBlank() } ?: "Could not start Direct P2P session.")
            }
        } finally {
            masterKey.fill(0)
        }
    }

    fun startReceive(origin: String, roomId: String, masterKey: ByteArray) {
        val keyCopy = masterKey.copyOf()
        scope.launch {
            try {
                startReceiveSuspend(origin, roomId, keyCopy)
            } finally {
                keyCopy.fill(0)
            }
        }
    }

    internal suspend fun startReceiveSuspend(
        origin: String,
        roomId: String,
        masterKey: ByteArray,
        connectSignaling: Boolean = true,
    ) {
        resetInternal()
        val cleanRoomId = roomId.trim().lowercase()
        if (!P2PCrypto.isValidRoomId(cleanRoomId) || masterKey.size != P2PCrypto.MASTER_KEY_BYTES) {
            _state.value = P2PSessionState(
                role = P2PRole.RECEIVING,
                phase = P2PPhase.Failed("Invalid Direct P2P link."),
            )
            return
        }

        val currentSession = sessionId
        val (jt, _) = P2PCrypto.deriveJoinToken(masterKey)
        val keys = P2PCrypto.deriveRoomKeys(masterKey, cleanRoomId)
        val recToken = Base64Url.encode(CryptoEngine.randomBytes(32))

        stateMutex.withLock {
            this.origin = origin.trimEnd('/')
            this.joinToken = jt
            this.reconnectToken = recToken
            this.roomKeys = keys
            this.hasher = ChainedHasher()
        }

        _state.value = P2PSessionState(
            role = P2PRole.RECEIVING,
            phase = P2PPhase.Connecting,
            roomId = cleanRoomId,
        )

        if (connectSignaling) {
            connectSocket(currentSession)
        }
    }

    fun acceptReceive() {
        scope.launch { acceptReceiveSuspend() }
    }

    internal suspend fun acceptReceiveSuspend() {
        val currentSession = sessionId
        val roomId: String
        val dataKey: ByteArray
        val epoch: Int
        val shouldSendNow: Boolean
        stateMutex.withLock {
            val m = manifest ?: return
            val keys = roomKeys ?: return
            val rid = _state.value.roomId ?: return
            if (_state.value.role != P2PRole.RECEIVING || accepted) return
            val tempFile = File(cacheDir, "p2p_recv_${UUID.randomUUID()}.part")
            val out = withContext(Dispatchers.IO) { FileOutputStream(tempFile) }
            receiveTempFile = tempFile
            receiveOut = out
            accepted = true
            expectedChunk = 0
            epoch = activeEpoch
            roomId = rid
            dataKey = keys.dataKey
            shouldSendNow = !waitingForResumedManifest
        }
        _state.value = _state.value.copy(
            phase = P2PPhase.Transferring,
            startedAtMs = System.currentTimeMillis(),
            bytesTransferred = 0L,
            progress = 0f,
        )
        if (shouldSendNow) {
            runCatching { sendAcceptControl(roomId, dataKey, epoch) }
                .onFailure { if (sessionId == currentSession) fail(it.message ?: "Could not accept transfer.") }
        }
    }

    fun cancel() {
        scope.launch {
            val wasActive = _state.value.isActive
            val currentRole = _state.value.role
            val rid = _state.value.roomId
            val keys = roomKeys
            val activeTransport = transport
            if (wasActive && rid != null && keys != null && activeTransport != null && channelOpened) {
                val seq = maxOf(0L, lastControlSeq + 1L)
                runCatching {
                    val cancelFrame = P2PCrypto.encryptControlFrame(
                        plaintextJson = wireJson.encodeToString(P2PControlPayload(type = "cancel")),
                        dataKey = keys.dataKey,
                        roomId = rid,
                        seq = seq,
                    )
                    activeTransport.sendFrames(listOf(cancelFrame))
                }
            }
            cleanupTransportAndSockets(closeReason = if (currentRole == P2PRole.SENDING) "cancel" else "done")
            cleanupTempFiles()
            if (wasActive) {
                _state.value = _state.value.copy(phase = P2PPhase.Failed("Transfer cancelled."))
            }
        }
    }

    fun reset() {
        scope.launch { resetInternal() }
    }

    internal suspend fun resetInternal() {
        sessionId = UUID.randomUUID().toString()
        cleanupTransportAndSockets(closeReason = "done")
        cleanupTempFiles()
        stateMutex.withLock {
            roomKeys?.clear()
            roomKeys = null
            authToken = null
            joinToken = null
            reconnectToken = null
            roomExpiresAtMs = null
            iceServers = DEFAULT_ICE_SERVERS
            outSeq = 0L
            lastPeerSeq = -1L
            generation = 0
            activeEpoch = 0
            resumeAttempts = 0
            remoteDescSet = false
            pendingIce.clear()
            wsAuthed = false
            counterpartPresent = false
            permanentlyClosed = false
            reconnectAttempt = 0
            pcActive = false
            channelOpened = false
            degraded = false
            iceRestartInFlight = false
            iceRestartAttemptedForGen = false
            pendingIceRestart = false
            pendingRebuild = false
            pendingPcResetGen = null
            lastConnectionState = "new"
            lastIceState = "new"
            epochBaseIv = null
            transferStarted = false
            acceptReceivedForEpoch = false
            eofSentForEpoch = false
            finishingReceive = false
            manifest = null
            accepted = false
            expectedChunk = 0
            lastControlSeq = -1L
            waitingForResumedManifest = false
            chunkCount = 0
            nextChunkToHash = 0
            lastResumeFrom = 0
            hasher = ChainedHasher()
        }
        _state.value = P2PSessionState()
    }

    /**
     * Test helper to wire a fake transport directly without opening a WebSocket.
     */
    internal suspend fun attachTransportForTest(
        roomId: String,
        keys: P2PRoomKeys,
        bridge: P2PWebRTCTransport,
        raf: RandomAccessFile? = null,
    ) {
        val currentSession = sessionId
        stateMutex.withLock {
            this.roomKeys = keys
            this.transport = bridge
            this.pcActive = true
            if (raf != null) this.sendRaf = raf
        }
        _state.value = _state.value.copy(roomId = roomId)
        wireTransportCallbacks(bridge, currentSession)
    }

    internal suspend fun triggerDataChannelOpenForTest() {
        handleDataChannelOpen(sessionId)
    }

    internal suspend fun injectDataChannelMessageForTest(frame: ByteArray) {
        handleDataChannelMessage(frame, sessionId)
    }

    // ─── Signaling WebSocket ─────────────────────────────────────────────────

    private fun canReconnectSocket(): Boolean {
        if (!_state.value.isActive || permanentlyClosed) return false
        val exp = roomExpiresAtMs
        return exp == null || System.currentTimeMillis() < exp
    }

    private fun connectSocket(session: String) {
        if (session != sessionId || !canReconnectSocket()) return
        val roomId = _state.value.roomId ?: return
        clearKeepalive()
        reconnectJob?.cancel()
        reconnectJob = null
        wsAuthed = false
        counterpartPresent = false

        val wsUrl = runCatching { SealDropClient(baseUrl = origin, http = httpClient).p2pWebSocketUrl(roomId) }
            .getOrElse {
                fail("Invalid signaling server URL.")
                return
            }

        val authMsg = when {
            _state.value.role == P2PRole.SENDING && authToken != null -> P2PClientAuthMessage(
                role = "host",
                token = requireNotNull(authToken),
            )
            joinToken != null && reconnectToken != null -> P2PClientAuthMessage(
                role = "peer",
                token = requireNotNull(joinToken),
                reconnectToken = reconnectToken,
            )
            else -> {
                fail("Missing P2P credentials.")
                return
            }
        }

        val req = Request.Builder().url(wsUrl).build()
        var activeSocket: WebSocket? = null
        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                scope.launch {
                    if (session != sessionId || webSocket !== ws) return@launch
                    reconnectAttempt = 0
                    ws.send(wireJson.encodeToString(authMsg))
                    startKeepalive(ws, session)
                }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                synchronized(chainLock) {
                    val prev = signalChainJob
                    signalChainJob = scope.launch {
                        prev?.join()
                        if (session != sessionId || webSocket !== ws) return@launch
                        handleServerMessage(text, session)
                    }
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                scope.launch {
                    handleSocketClosed(ws, code, reason)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                scope.launch {
                    handleSocketClosed(ws, response?.code, null)
                }
            }
        }
        activeSocket = httpClient.newWebSocket(req, listener)
        webSocket = activeSocket
    }

    private suspend fun handleServerMessage(raw: String, session: String) {
        if (session != sessionId) return
        val msg = runCatching { wireJson.decodeFromString<P2PServerMessage>(raw) }.getOrNull() ?: return

        when (msg.type) {
            "pong" -> {
                pongJob?.cancel()
                pongJob = null
            }
            "authed" -> {
                val needPeerPc: Boolean
                stateMutex.withLock {
                    wsAuthed = true
                    if (!msg.iceServers.isNullOrEmpty()) {
                        iceServers = msg.iceServers
                    }
                    needPeerPc = _state.value.role == P2PRole.RECEIVING &&
                        !pcActive && manifest == null && generation == 0 && !waitingForResumedManifest
                }
                if (needPeerPc) {
                    ensureTransportAndCreatePC(isOfferer = false, gen = 0, session = session)
                }
            }
            "peer_disconnected" -> {
                counterpartPresent = false
            }
            "peer_ready" -> {
                if (_state.value.role != P2PRole.SENDING) return
                counterpartPresent = true
                when {
                    pendingRebuild -> scheduleOrStartRebuild(session)
                    pendingIceRestart && pcActive -> triggerHostIceRestart(force = true, session = session)
                    !pcActive && !transferStarted && !channelOpened -> startHostOffer(generation, session)
                }
            }
            "host_ready" -> {
                if (_state.value.role != P2PRole.RECEIVING) return
                counterpartPresent = true
                val resetGen = pendingPcResetGen
                when {
                    resetGen != null -> {
                        pendingPcResetGen = null
                        sendSignal(P2PSignalPayload(kind = "pc_reset_request", generation = resetGen))
                    }
                    pendingIceRestart -> {
                        pendingIceRestart = false
                        sendSignal(P2PSignalPayload(kind = "ice_restart_request"))
                    }
                }
            }
            "peer_left" -> {
                if (finishingReceive) return
                if (_state.value.role == P2PRole.SENDING && eofSentForEpoch && channelOpened) return
                fail("The other device left the P2P session.")
            }
            "signal" -> {
                val seq = msg.seq ?: return
                val iv = msg.iv ?: return
                val ct = msg.ct ?: return
                val keys = roomKeys ?: return
                val rid = _state.value.roomId ?: return
                val expectedRole = if (_state.value.role == P2PRole.SENDING) CryptoP2PRole.PEER else CryptoP2PRole.HOST
                if (msg.from != expectedRole.wire) return
                if (seq <= lastPeerSeq) {
                    fail("Signaling replay detected.")
                    return
                }
                val decrypted = runCatching {
                    val plaintext = P2PCrypto.decryptSignal(
                        envelope = P2PEncryptedSignal(seq = seq, iv = iv, ct = ct),
                        signalKey = keys.signalKey,
                        roomId = rid,
                        expectedRole = expectedRole,
                    )
                    wireJson.decodeFromString<P2PSignalPayload>(plaintext)
                }.getOrElse {
                    fail("Encrypted signaling error.")
                    return
                }
                lastPeerSeq = seq
                handleDecryptedSignal(decrypted, session)
            }
        }
    }

    private suspend fun handleDecryptedSignal(payload: P2PSignalPayload, session: String) {
        if (session != sessionId) return
        when (payload.kind) {
            "pc_reset_request" -> {
                if (_state.value.role != P2PRole.SENDING) return
                if (payload.generation != null && payload.generation != generation) return
                scheduleOrStartRebuild(session)
            }
            "ice_restart_request" -> {
                if (_state.value.role != P2PRole.SENDING) return
                iceGraceJob?.cancel()
                iceGraceJob = null
                if (pcActive) {
                    triggerHostIceRestart(force = true, session = session)
                } else {
                    scheduleOrStartRebuild(session)
                }
            }
            "pc_reset" -> {
                val nextGen = payload.generation ?: return
                if (_state.value.role != P2PRole.RECEIVING || nextGen <= generation || nextGen > MAX_RESUME_ATTEMPTS) return
                iceGraceJob?.cancel()
                iceGraceJob = null
                startRecoveryDeadline(session)
                transport?.closePeerConnection()
                pcActive = false
                generation = nextGen
                remoteDescSet = false
                pendingIce.clear()
                waitingForResumedManifest = manifest != null
                pendingIceRestart = false
                pendingPcResetGen = null
                _state.value = _state.value.copy(
                    phase = if (manifest != null) P2PPhase.Reconnecting else P2PPhase.Connecting,
                )
                ensureTransportAndCreatePC(isOfferer = false, gen = nextGen, session = session)
            }
            "sdp" -> {
                val sigGen = payload.generation ?: 0
                val desc = payload.description ?: return
                if (sigGen != generation) return
                if (_state.value.role == P2PRole.SENDING) {
                    val active = transport ?: return
                    if (!pcActive) return
                    runCatching {
                        active.setRemoteDescription(desc)
                        remoteDescSet = true
                        val queued = pendingIce.toList()
                        pendingIce.clear()
                        for (cand in queued) {
                            runCatching { active.addIceCandidate(cand) }
                        }
                    }
                } else {
                    if (!pcActive) {
                        ensureTransportAndCreatePC(isOfferer = false, gen = generation, session = session)
                    }
                    val active = transport ?: return
                    runCatching {
                        val answer = active.setRemoteOfferAndCreateAnswer(desc)
                        remoteDescSet = true
                        val queued = pendingIce.toList()
                        pendingIce.clear()
                        for (cand in queued) {
                            runCatching { active.addIceCandidate(cand) }
                        }
                        sendSignal(
                            P2PSignalPayload(
                                kind = "sdp",
                                description = answer,
                                generation = if (generation > 0) generation else null,
                            ),
                        )
                    }.onFailure {
                        fail("Failed to negotiate WebRTC connection.")
                    }
                }
            }
            "ice" -> {
                val sigGen = payload.generation ?: 0
                val cand = payload.candidate ?: return
                if (sigGen != generation) return
                val active = transport
                if (remoteDescSet && active != null && pcActive) {
                    runCatching { active.addIceCandidate(cand) }
                } else {
                    pendingIce.add(cand)
                }
            }
        }
    }

    private fun sendSignal(payload: P2PSignalPayload) {
        val ws = webSocket ?: return
        val keys = roomKeys ?: return
        val rid = _state.value.roomId ?: return
        if (!_state.value.isActive) return
        val seq = outSeq++
        val myRole = if (_state.value.role == P2PRole.SENDING) CryptoP2PRole.HOST else CryptoP2PRole.PEER
        val env = runCatching {
            P2PCrypto.encryptSignal(
                plaintextJson = wireJson.encodeToString(payload),
                signalKey = keys.signalKey,
                roomId = rid,
                role = myRole,
                seq = seq,
            )
        }.getOrNull() ?: return
        ws.send(wireJson.encodeToString(P2PClientSignalMessage(seq = env.seq, iv = env.iv, ct = env.ct)))
    }

    private fun handleSocketClosed(socket: WebSocket, code: Int?, reason: String?) {
        if (webSocket !== socket) return
        clearKeepalive()
        webSocket = null
        wsAuthed = false
        counterpartPresent = false
        if (finishingReceive) return

        if (code == 4001) {
            permanentlyClosed = true
            fail("The other device cancelled the transfer.")
            return
        }
        if (code == 1000 && (reason == "connected" || reason == "done") && channelOpened) {
            permanentlyClosed = true
            return
        }
        if (code != null && code in TERMINAL_CLOSE_CODES) {
            permanentlyClosed = true
            if (!isConnectionHealthy()) {
                fail("P2P room closed or expired.")
            }
            return
        }
        if (canReconnectSocket()) {
            scheduleReconnect(sessionId)
        } else if (!isConnectionHealthy()) {
            fail("Signaling connection lost.")
        }
    }

    private fun scheduleReconnect(session: String) {
        if (session != sessionId || !canReconnectSocket() || reconnectJob != null) return
        val delayMs = min(MAX_RECONNECT_BACKOFF_MS, 1000L shl min(reconnectAttempt, 4))
        reconnectAttempt += 1
        reconnectJob = scope.launch {
            delay(delayMs)
            reconnectJob = null
            if (session == sessionId && canReconnectSocket()) {
                connectSocket(session)
            }
        }
    }

    private fun probeOrReconnectSocket(session: String) {
        if (session != sessionId || !canReconnectSocket()) return
        val socket = webSocket ?: run {
            connectSocket(session)
            return
        }
        pongJob?.cancel()
        pongJob = scope.launch {
            delay(PONG_TIMEOUT_MS)
            if (session == sessionId && webSocket === socket && canReconnectSocket()) {
                webSocket = null
                wsAuthed = false
                counterpartPresent = false
                runCatching { socket.close(4000, "stale") }
                connectSocket(session)
            }
        }
        val sent = runCatching { socket.send("""{"type":"ping"}""") }.getOrDefault(false)
        if (!sent) {
            pongJob?.cancel()
            pongJob = null
            webSocket = null
            connectSocket(session)
        }
    }

    private fun startKeepalive(socket: WebSocket, session: String) {
        keepaliveJob?.cancel()
        keepaliveJob = scope.launch {
            while (isActive) {
                delay(KEEPALIVE_INTERVAL_MS)
                if (session != sessionId || webSocket !== socket) return@launch
                runCatching { socket.send("""{"type":"ping"}""") }
            }
        }
    }

    private fun clearKeepalive() {
        keepaliveJob?.cancel()
        keepaliveJob = null
        pongJob?.cancel()
        pongJob = null
    }

    // ─── WebRTC Lifecycle & Recovery ─────────────────────────────────────────

    private suspend fun ensureTransportAndCreatePC(isOfferer: Boolean, gen: Int, session: String) {
        if (session != sessionId) return
        val bridge = transport ?: transportFactory().also { created ->
            transport = created
            webViewObserverJob?.cancel()
            if (created is AndroidWebViewWebRTCBridge) {
                webViewObserverJob = scope.launch {
                    created.webViewFlow.collectLatest { view ->
                        _webViewFlow.value = view
                    }
                }
            }
            wireTransportCallbacks(created, session)
        }

        try {
            bridge.prepare()
            if (session != sessionId || gen != generation) return
            remoteDescSet = false
            pendingIce.clear()
            acceptReceivedForEpoch = false
            eofSentForEpoch = false
            iceRestartInFlight = false
            iceRestartAttemptedForGen = false
            bridge.createPeerConnection(iceServers = iceServers, isOfferer = isOfferer)
            pcActive = true
        } catch (err: CancellationException) {
            throw err
        } catch (err: Throwable) {
            if (session == sessionId) {
                fail(err.message?.takeIf { it.isNotBlank() } ?: "Could not initialize WebRTC.")
            }
        }
    }

    private fun wireTransportCallbacks(bridge: P2PWebRTCTransport, session: String) {
        bridge.onIceCandidate = { cand ->
            scope.launch {
                if (session != sessionId) return@launch
                sendSignal(
                    P2PSignalPayload(
                        kind = "ice",
                        candidate = cand,
                        generation = if (generation > 0) generation else null,
                    ),
                )
            }
        }
        bridge.onConnectionStateChange = { connState, iceState ->
            scope.launch {
                if (session != sessionId) return@launch
                handleConnectionStateChange(connState, iceState, session)
            }
        }
        bridge.onDataChannelOpen = {
            scope.launch {
                if (session != sessionId) return@launch
                handleDataChannelOpen(session)
            }
        }
        bridge.onDataChannelClose = {
            scope.launch {
                if (session != sessionId) return@launch
                handleDataChannelClose(session)
            }
        }
        bridge.onBufferedAmountLow = {
            wakeLowWaterWaiters()
        }
        bridge.onDataChannelMessage = { data ->
            synchronized(chainLock) {
                val prev = messageChainJob
                messageChainJob = scope.launch {
                    prev?.join()
                    if (session != sessionId || !_state.value.isActive) return@launch
                    handleDataChannelMessage(data, session)
                }
            }
        }
    }

    private suspend fun startHostOffer(gen: Int, session: String) {
        _state.value = _state.value.copy(
            phase = if (channelOpened) P2PPhase.Reconnecting else P2PPhase.Connecting,
        )
        ensureTransportAndCreatePC(isOfferer = true, gen = gen, session = session)
        val active = transport ?: return
        if (session != sessionId || gen != generation || !pcActive) return
        runCatching {
            val offer = active.createOffer(iceRestart = false)
            sendSignal(
                P2PSignalPayload(
                    kind = "sdp",
                    description = offer,
                    generation = if (gen > 0) gen else null,
                ),
            )
        }.onFailure {
            if (session == sessionId) fail("Failed to create WebRTC offer.")
        }
    }

    private suspend fun triggerHostIceRestart(force: Boolean, session: String) {
        if (session != sessionId || _state.value.role != P2PRole.SENDING) return
        if (!pcActive || lastConnectionState == "closed") {
            scheduleOrStartRebuild(session)
            return
        }
        if (iceRestartInFlight && !force) return
        if (!wsAuthed || !counterpartPresent) {
            pendingIceRestart = true
            probeOrReconnectSocket(session)
            return
        }
        iceGraceJob?.cancel()
        iceGraceJob = null
        iceRestartInFlight = true
        iceRestartAttemptedForGen = true
        pendingIceRestart = false
        val gen = generation
        val active = transport ?: return
        runCatching {
            val offer = active.createOffer(iceRestart = true)
            if (session != sessionId || gen != generation) return
            sendSignal(
                P2PSignalPayload(
                    kind = "sdp",
                    description = offer,
                    generation = if (gen > 0) gen else null,
                ),
            )
            iceRestartFallbackJob?.cancel()
            iceRestartFallbackJob = scope.launch {
                delay(ICE_RESTART_FALLBACK_MS)
                if (session == sessionId && generation == gen && !isConnectionHealthy()) {
                    scheduleOrStartRebuild(session)
                }
            }
        }.onFailure {
            scheduleOrStartRebuild(session)
        }
    }

    private suspend fun scheduleOrStartRebuild(session: String) {
        if (session != sessionId || _state.value.role != P2PRole.SENDING || !_state.value.isActive) return
        if (permanentlyClosed || resumeAttempts >= MAX_RESUME_ATTEMPTS) {
            fail("P2P connection lost after multiple retries.")
            return
        }
        ackTimeoutJob?.cancel()
        ackTimeoutJob = null
        sendLoopJob?.cancel()
        sendLoopJob = null
        wakeLowWaterWaiters()
        iceGraceJob?.cancel()
        iceGraceJob = null
        iceRestartFallbackJob?.cancel()
        iceRestartFallbackJob = null
        degraded = true
        startRecoveryDeadline(session)
        transport?.closePeerConnection()
        pcActive = false
        acceptReceivedForEpoch = false
        eofSentForEpoch = false
        remoteDescSet = false
        pendingIce.clear()
        iceRestartInFlight = false
        iceRestartAttemptedForGen = false
        if (channelOpened) _state.value = _state.value.copy(phase = P2PPhase.Reconnecting)

        if (!wsAuthed || !counterpartPresent) {
            pendingRebuild = true
            probeOrReconnectSocket(session)
            return
        }

        pendingRebuild = false
        pendingIceRestart = false
        resumeAttempts += 1
        generation += 1
        sendSignal(P2PSignalPayload(kind = "pc_reset", generation = generation))
        startHostOffer(generation, session)
    }

    private fun handleConnectionStateChange(connState: String, iceState: String, session: String) {
        if (finishingReceive) return
        lastConnectionState = connState
        lastIceState = iceState
        if (isConnectionHealthy()) {
            degraded = false
            iceRestartInFlight = false
            pendingIceRestart = false
            iceGraceJob?.cancel()
            iceGraceJob = null
            iceRestartFallbackJob?.cancel()
            iceRestartFallbackJob = null
            if (!waitingForResumedManifest) {
                recoveryDeadlineJob?.cancel()
                recoveryDeadlineJob = null
                val nextPhase = when {
                    _state.value.role == P2PRole.SENDING && acceptReceivedForEpoch -> P2PPhase.Transferring
                    _state.value.role == P2PRole.SENDING && channelOpened -> P2PPhase.WaitingForAccept
                    _state.value.role == P2PRole.SENDING -> P2PPhase.Connecting
                    accepted -> P2PPhase.Transferring
                    manifest != null -> P2PPhase.ReadyToAccept
                    else -> _state.value.phase
                }
                _state.value = _state.value.copy(phase = nextPhase)
            }
            return
        }

        if (connState == "disconnected" || iceState == "disconnected") {
            degraded = true
            startRecoveryDeadline(session)
            if (channelOpened) _state.value = _state.value.copy(phase = P2PPhase.Reconnecting)
            probeOrReconnectSocket(session)
            if (iceGraceJob == null && !iceRestartInFlight) {
                iceGraceJob = scope.launch {
                    delay(ICE_GRACE_MS)
                    if (session == sessionId && !isConnectionHealthy()) {
                        if (_state.value.role == P2PRole.SENDING) {
                            triggerHostIceRestart(force = false, session = session)
                        } else {
                            requestPeerIceRestart(session)
                        }
                    }
                }
            }
            return
        }

        if (connState == "failed" || connState == "closed" || iceState == "failed" || iceState == "closed") {
            degraded = true
            iceGraceJob?.cancel()
            iceGraceJob = null
            startRecoveryDeadline(session)
            if (channelOpened) _state.value = _state.value.copy(phase = P2PPhase.Reconnecting)
            probeOrReconnectSocket(session)
            if (_state.value.role == P2PRole.SENDING) {
                scope.launch {
                    if (!iceRestartAttemptedForGen && connState != "closed" && channelOpened) {
                        triggerHostIceRestart(force = false, session = session)
                    } else {
                        scheduleOrStartRebuild(session)
                    }
                }
            } else {
                requestPeerIceRestart(session)
            }
        }
    }

    private fun requestPeerIceRestart(session: String) {
        if (!wsAuthed || !counterpartPresent) {
            pendingIceRestart = true
            probeOrReconnectSocket(session)
            return
        }
        pendingIceRestart = false
        sendSignal(P2PSignalPayload(kind = "ice_restart_request"))
    }

    private fun startRecoveryDeadline(session: String) {
        if (finishingReceive || recoveryDeadlineJob != null) return
        recoveryDeadlineJob = scope.launch {
            delay(RECOVERY_DEADLINE_MS)
            if (session == sessionId && _state.value.isActive && !finishingReceive) {
                fail("P2P connection could not recover.")
            }
        }
    }

    private fun isConnectionHealthy(): Boolean =
        lastConnectionState == "connected" ||
            (lastConnectionState != "failed" &&
                lastConnectionState != "closed" &&
                lastConnectionState != "disconnected" &&
                (lastIceState == "connected" || lastIceState == "completed"))

    // ─── DataChannel Transfer ────────────────────────────────────────────────

    private suspend fun handleDataChannelOpen(session: String) {
        if (session != sessionId) return
        channelOpened = true
        val snapshot = _state.value
        val keys = roomKeys ?: return
        val rid = snapshot.roomId ?: return
        val activeTransport = transport ?: return
        if (snapshot.role != P2PRole.SENDING) return

        if (!transferStarted) {
            _state.value = snapshot.copy(phase = P2PPhase.WaitingForAccept)
        }
        val baseIv = CryptoEngine.generateIv()
        epochBaseIv = baseIv
        val manifestPayload = P2PFileManifest(
            filename = snapshot.filename,
            mimeType = snapshot.mimeType,
            sizeBytes = snapshot.totalBytes,
            chunkSizeBytes = P2PCrypto.CHUNK_SIZE_BYTES,
            chunkCount = chunkCount,
            baseIv = Base64Url.encode(baseIv),
            note = snapshot.note,
        )
        val seq = generation.toLong() * 4L
        runCatching {
            val frame = P2PCrypto.encryptControlFrame(
                plaintextJson = wireJson.encodeToString(
                    P2PControlPayload(type = "manifest", manifest = manifestPayload),
                ),
                dataKey = keys.dataKey,
                roomId = rid,
                seq = seq,
            )
            activeTransport.sendFrames(listOf(frame))
        }.onFailure {
            if (session == sessionId) fail(it.message ?: "Could not send file manifest.")
        }
    }

    private suspend fun handleDataChannelClose(session: String) {
        if (session != sessionId || !_state.value.isActive || finishingReceive) return
        if (permanentlyClosed) {
            fail("The other device disconnected.")
            return
        }
        if (_state.value.role == P2PRole.SENDING) {
            scheduleOrStartRebuild(session)
        } else {
            degraded = true
            startRecoveryDeadline(session)
            val genToReset = generation
            transport?.closePeerConnection()
            pcActive = false
            _state.value = _state.value.copy(
                phase = if (manifest != null) P2PPhase.Reconnecting else P2PPhase.Connecting,
            )
            if (wsAuthed && counterpartPresent) {
                sendSignal(P2PSignalPayload(kind = "pc_reset_request", generation = genToReset))
            } else {
                pendingPcResetGen = genToReset
                probeOrReconnectSocket(session)
            }
        }
    }

    private suspend fun handleDataChannelMessage(frame: ByteArray, session: String) {
        if (session != sessionId || frame.isEmpty()) return
        val firstByte = frame[0]
        val keys = roomKeys ?: return
        val rid = _state.value.roomId ?: return

        if (_state.value.role == P2PRole.SENDING) {
            if (firstByte != P2PCrypto.FRAME_TYPE_CONTROL) return
            runCatching {
                if (!acceptReceivedForEpoch) {
                    val expectedSeq = generation.toLong() * 4L + 1L
                    val ctrl = P2PCrypto.decryptControlFrame(frame, keys.dataKey, rid, expectedSeq)
                    val payload = wireJson.decodeFromString<P2PControlPayload>(ctrl.payloadJson)
                    if (payload.type == "cancel") {
                        fail("Recipient declined the transfer.")
                        return
                    }
                    require(payload.type == "accept") { "Unexpected P2P protocol frame." }
                    val startChunk = payload.resumeFromChunk ?: 0
                    require(startChunk in lastResumeFrom..nextChunkToHash && startChunk <= chunkCount) {
                        "Invalid resume offset."
                    }
                    lastResumeFrom = startChunk
                    transferStarted = true
                    acceptReceivedForEpoch = true
                    degraded = false
                    recoveryDeadlineJob?.cancel()
                    recoveryDeadlineJob = null
                    _state.value = _state.value.copy(
                        phase = P2PPhase.Transferring,
                        startedAtMs = _state.value.startedAtMs ?: System.currentTimeMillis(),
                    )
                    startSendChunks(fromChunk = startChunk, epoch = generation, session = session)
                } else if (eofSentForEpoch) {
                    val expectedSeq = generation.toLong() * 4L + 3L
                    val ctrl = P2PCrypto.decryptControlFrame(frame, keys.dataKey, rid, expectedSeq)
                    val payload = wireJson.decodeFromString<P2PControlPayload>(ctrl.payloadJson)
                    if (payload.type != "ack") return
                    val verified = payload.ok == true
                    _state.value = _state.value.copy(
                        progress = 1f,
                        bytesTransferred = _state.value.totalBytes,
                        phase = P2PPhase.Completed(verified = verified),
                    )
                    cleanupTransportAndSockets(closeReason = "done", cancelMessageChain = false)
                    cleanupTempFiles()
                }
            }.onFailure {
                if (session == sessionId) {
                    cleanupTransportAndSockets(closeReason = "done", cancelMessageChain = false)
                    cleanupTempFiles()
                    _state.value = _state.value.copy(phase = P2PPhase.Failed("P2P control verification failed."))
                }
            }
            return
        }

        // Receiver path
        runCatching {
            val currentManifest = manifest
            if (currentManifest == null) {
                require(firstByte == P2PCrypto.FRAME_TYPE_CONTROL) { "Unexpected frame type." }
                val ctrl = P2PCrypto.decryptControlFrame(frame, keys.dataKey, rid, expectedSeq = 0L)
                val payload = wireJson.decodeFromString<P2PControlPayload>(ctrl.payloadJson)
                val m = payload.manifest
                require(
                    payload.type == "manifest" &&
                        m != null &&
                        m.filename.isNotBlank() &&
                        m.sizeBytes > 0L &&
                        m.chunkCount > 0,
                ) { "Invalid manifest." }
                val baseIv = Base64Url.decode(m.baseIv)
                require(baseIv.size == P2PCrypto.IV_BYTES) { "Invalid base IV." }
                manifest = m
                epochBaseIv = baseIv
                chunkCount = m.chunkCount
                activeEpoch = 0
                lastControlSeq = 0L
                _state.value = _state.value.copy(
                    phase = P2PPhase.ReadyToAccept,
                    filename = sanitizeFilename(m.filename),
                    mimeType = sanitizeMimeType(m.mimeType),
                    totalBytes = m.sizeBytes,
                    note = m.note,
                )
                return
            }

            if (waitingForResumedManifest) {
                require(firstByte == P2PCrypto.FRAME_TYPE_CONTROL) { "Unexpected frame type." }
                val expectedSeq = generation.toLong() * 4L
                require(expectedSeq > lastControlSeq) { "Sequence mismatch." }
                val ctrl = P2PCrypto.decryptControlFrame(frame, keys.dataKey, rid, expectedSeq)
                val payload = wireJson.decodeFromString<P2PControlPayload>(ctrl.payloadJson)
                val m = payload.manifest
                require(
                    payload.type == "manifest" &&
                        m != null &&
                        m.baseIv != currentManifest.baseIv &&
                        manifestsMatchImmutable(currentManifest, m),
                ) { "Resumed manifest mismatch." }
                val newBaseIv = Base64Url.decode(m.baseIv)
                require(newBaseIv.size == P2PCrypto.IV_BYTES) { "Invalid base IV." }
                manifest = m
                epochBaseIv = newBaseIv
                activeEpoch = generation
                lastControlSeq = expectedSeq
                waitingForResumedManifest = false
                degraded = false
                recoveryDeadlineJob?.cancel()
                recoveryDeadlineJob = null
                if (accepted) {
                    _state.value = _state.value.copy(phase = P2PPhase.Transferring)
                    sendAcceptControl(rid, keys.dataKey, activeEpoch)
                } else {
                    _state.value = _state.value.copy(phase = P2PPhase.ReadyToAccept)
                }
                return
            }

            val baseIv = epochBaseIv ?: error("Missing base IV.")
            check(accepted) { "Received data before accept." }

            if (firstByte == P2PCrypto.FRAME_TYPE_CHUNK) {
                val plaintext = P2PCrypto.decryptChunk(
                    frame = frame,
                    dataKey = keys.dataKey,
                    baseIv = baseIv,
                    roomId = rid,
                    expectedChunkIndex = expectedChunk,
                )
                val out = receiveOut ?: error("Missing output stream.")
                withContext(Dispatchers.IO) { out.write(plaintext) }
                hasher.update(plaintext)
                expectedChunk += 1
                val transferred = min(currentManifest.sizeBytes, _state.value.bytesTransferred + plaintext.size)
                val pct = min(0.99f, expectedChunk.toFloat() / maxOf(1, currentManifest.chunkCount).toFloat())
                _state.value = _state.value.copy(
                    bytesTransferred = transferred,
                    progress = pct,
                )
                return
            }

            if (firstByte == P2PCrypto.FRAME_TYPE_CONTROL) {
                val expectedEof = activeEpoch.toLong() * 4L + 2L
                val ctrl = P2PCrypto.decryptControlFrame(frame, keys.dataKey, rid, expectedEof)
                val payload = wireJson.decodeFromString<P2PControlPayload>(ctrl.payloadJson)
                require(payload.type == "eof" && expectedChunk == currentManifest.chunkCount) {
                    "Incomplete transfer at EOF."
                }
                lastControlSeq = expectedEof
                withContext(Dispatchers.IO) {
                    receiveOut?.flush()
                    receiveOut?.close()
                }
                receiveOut = null

                val actualSha = hasher.digest()?.let { Base64Url.encode(it) }
                val expectedSha = payload.sha256
                val verified = actualSha != null &&
                    !expectedSha.isNullOrEmpty() &&
                    StreamingCrypto.constantTimeEquals(actualSha, expectedSha)

                val ackSeq = activeEpoch.toLong() * 4L + 3L
                val ackFrame = P2PCrypto.encryptControlFrame(
                    plaintextJson = wireJson.encodeToString(P2PControlPayload(type = "ack", ok = verified)),
                    dataKey = keys.dataKey,
                    roomId = rid,
                    seq = ackSeq,
                )
                finishingReceive = true
                val temp = receiveTempFile
                val commitResult = if (verified && temp != null && temp.exists()) {
                    runCatching {
                        commitDownload(
                            temp,
                            sanitizeFilename(currentManifest.filename),
                            sanitizeMimeType(currentManifest.mimeType),
                        )
                    }
                } else {
                    null
                }
                runCatching { transport?.sendFrames(listOf(ackFrame)) }
                delay(RECEIVER_ACK_FLUSH_MS)
                cleanupTransportAndSockets(closeReason = "done", cancelMessageChain = false)
                cleanupTempFiles()
                val commitError = commitResult?.exceptionOrNull()
                _state.value = _state.value.copy(
                    bytesTransferred = currentManifest.sizeBytes,
                    progress = 1f,
                    savedDownload = commitResult?.getOrNull(),
                    phase = when {
                        !verified -> P2PPhase.Completed(verified = false)
                        commitError != null -> P2PPhase.Failed(
                            commitError.message?.takeIf { it.isNotBlank() }
                                ?: "Could not save verified file to Downloads.",
                        )
                        else -> P2PPhase.Completed(verified = true)
                    },
                )
            }
        }.onFailure {
            if (session == sessionId && !finishingReceive) fail("P2P receive verification failed.")
        }
    }

    private suspend fun sendAcceptControl(roomId: String, dataKey: ByteArray, epoch: Int) {
        val seq = epoch.toLong() * 4L + 1L
        if (seq <= lastControlSeq) return
        val activeTransport = transport ?: return
        lastControlSeq = seq
        val payload = P2PControlPayload(
            type = "accept",
            resumeFromChunk = if (expectedChunk > 0) expectedChunk else null,
        )
        val frame = P2PCrypto.encryptControlFrame(
            plaintextJson = wireJson.encodeToString(payload),
            dataKey = dataKey,
            roomId = roomId,
            seq = seq,
        )
        activeTransport.sendFrames(listOf(frame))
    }

    private fun startSendChunks(fromChunk: Int, epoch: Int, session: String) {
        sendLoopJob?.cancel()
        val raf = sendRaf ?: return
        val baseIv = epochBaseIv ?: return
        val keys = roomKeys ?: return
        val rid = _state.value.roomId ?: return
        val activeTransport = transport ?: return
        val totalChunks = chunkCount
        val totalBytes = _state.value.totalBytes

        sendLoopJob = scope.launch {
            try {
                val batch = ArrayList<ByteArray>(SEND_BATCH_SIZE)
                for (i in fromChunk until totalChunks) {
                    if (!isActive || session != sessionId || generation != epoch) return@launch
                    val offset = i.toLong() * P2PCrypto.CHUNK_SIZE_BYTES.toLong()
                    val slice = withContext(Dispatchers.IO) {
                        val want = min(P2PCrypto.CHUNK_SIZE_BYTES.toLong(), maxOf(0L, totalBytes - offset)).toInt()
                        if (want <= 0) return@withContext ByteArray(0)
                        val buf = ByteArray(want)
                        raf.seek(offset)
                        raf.readFully(buf)
                        buf
                    }
                    if (slice.isEmpty()) break
                    if (i == nextChunkToHash) {
                        hasher.update(slice)
                        nextChunkToHash = i + 1
                    }
                    val frame = P2PCrypto.encryptChunk(slice, keys.dataKey, baseIv, rid, i)
                    batch.add(frame)

                    if (batch.size >= SEND_BATCH_SIZE || i == totalChunks - 1) {
                        val genBeforeSend = synchronized(lowWaterLock) { lowWaterGen }
                        val buffered = activeTransport.sendFrames(batch.toList())
                        batch.clear()
                        val sentBytes = min(totalBytes, (i + 1).toLong() * P2PCrypto.CHUNK_SIZE_BYTES.toLong())
                        val pct = min(0.99f, (i + 1).toFloat() / maxOf(1, totalChunks).toFloat())
                        _state.value = _state.value.copy(bytesTransferred = sentBytes, progress = pct)
                        if (buffered > HIGH_WATER_BYTES) {
                            awaitLowWater(session, epoch, genBeforeSend, activeTransport)
                        }
                    }
                }

                if (!isActive || session != sessionId || generation != epoch) return@launch
                val sha256 = hasher.digest()?.let { Base64Url.encode(it) }.orEmpty()
                val eofFrame = P2PCrypto.encryptControlFrame(
                    plaintextJson = wireJson.encodeToString(P2PControlPayload(type = "eof", sha256 = sha256)),
                    dataKey = keys.dataKey,
                    roomId = rid,
                    seq = epoch.toLong() * 4L + 2L,
                )
                // Mark eofSentForEpoch before sending so an immediate ack never races past this flag.
                eofSentForEpoch = true
                activeTransport.sendFrames(listOf(eofFrame))
                ackTimeoutJob?.cancel()
                ackTimeoutJob = scope.launch {
                    delay(ACK_TIMEOUT_MS)
                    if (session == sessionId && generation == epoch && _state.value.isActive) {
                        fail("Timed out waiting for recipient confirmation.")
                    }
                }
            } catch (_: CancellationException) {
                return@launch
            } catch (err: Throwable) {
                if (session == sessionId && generation == epoch) {
                    fail(err.message?.takeIf { it.isNotBlank() } ?: "Failed sending P2P data.")
                }
            }
        }
    }

    private suspend fun awaitLowWater(
        session: String,
        epoch: Int,
        expectedGen: Long,
        activeTransport: P2PWebRTCTransport,
    ) {
        val deadlineMs = System.currentTimeMillis() + LOW_WATER_MAX_WAIT_MS
        var targetGen = expectedGen
        while (session == sessionId && generation == epoch && _state.value.isActive) {
            val waiter = synchronized(lowWaterLock) {
                if (lowWaterGen != targetGen) return
                CompletableDeferred<Unit>().also { lowWaterWaiters.add(it) }
            }
            val remainingMs = deadlineMs - System.currentTimeMillis()
            if (remainingMs <= 0L) {
                synchronized(lowWaterLock) { lowWaterWaiters.remove(waiter) }
                return
            }
            val signaled = try {
                withTimeoutOrNull(min(LOW_WATER_RECHECK_MS, remainingMs)) {
                    waiter.await()
                } != null
            } finally {
                synchronized(lowWaterLock) {
                    lowWaterWaiters.remove(waiter)
                }
            }
            if (signaled) return
            val currentBuffered = runCatching { activeTransport.getBufferedAmount() }.getOrDefault(0)
            if (currentBuffered <= HIGH_WATER_BYTES) return
            targetGen = synchronized(lowWaterLock) { lowWaterGen }
        }
    }

    private fun wakeLowWaterWaiters() {
        val waiters = synchronized(lowWaterLock) {
            lowWaterGen += 1L
            val copy = lowWaterWaiters.toList()
            lowWaterWaiters.clear()
            copy
        }
        waiters.forEach { it.complete(Unit) }
    }

    // ─── Cleanup ─────────────────────────────────────────────────────────────

    private fun fail(message: String) {
        cleanupTransportAndSockets(closeReason = "done")
        cleanupTempFiles()
        _state.value = _state.value.copy(phase = P2PPhase.Failed(message))
    }

    private fun cleanupTransportAndSockets(
        closeReason: String,
        cancelMessageChain: Boolean = true,
        cancelSignalChain: Boolean = true,
    ) {
        sendLoopJob?.cancel()
        sendLoopJob = null
        ackTimeoutJob?.cancel()
        ackTimeoutJob = null
        recoveryDeadlineJob?.cancel()
        recoveryDeadlineJob = null
        iceGraceJob?.cancel()
        iceGraceJob = null
        iceRestartFallbackJob?.cancel()
        iceRestartFallbackJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        val (msgJob, sigJob) = synchronized(chainLock) {
            val pair = messageChainJob to signalChainJob
            messageChainJob = null
            signalChainJob = null
            pair
        }
        if (cancelMessageChain) msgJob?.cancel()
        if (cancelSignalChain) sigJob?.cancel()
        webViewObserverJob?.cancel()
        webViewObserverJob = null
        clearKeepalive()
        wakeLowWaterWaiters()

        val ws = webSocket
        webSocket = null
        ws?.close(1000, closeReason)

        val bridge = transport
        transport = null
        _webViewFlow.value = null
        bridge?.teardown()
        pcActive = false

        runCatching { sendRaf?.close() }
        sendRaf = null
        runCatching { receiveOut?.close() }
        receiveOut = null
    }

    fun cleanupTempFiles() {
        runCatching { sendRaf?.close() }
        sendRaf = null
        runCatching { receiveOut?.close() }
        receiveOut = null
        receiveTempFile?.let { file ->
            runCatching { file.delete() }
        }
        receiveTempFile = null
        if (deleteStagedSendFile) {
            stagedSendFile?.let { file ->
                runCatching { file.delete() }
            }
        }
        stagedSendFile = null
        deleteStagedSendFile = false
    }

    fun dispose() {
        finishingReceive = false
        cleanupTransportAndSockets(closeReason = "done")
        cleanupTempFiles()
        roomKeys?.clear()
        roomKeys = null
    }

    private fun manifestsMatchImmutable(a: P2PFileManifest, b: P2PFileManifest): Boolean =
        a.filename == b.filename &&
            a.mimeType == b.mimeType &&
            a.sizeBytes == b.sizeBytes &&
            a.chunkSizeBytes == b.chunkSizeBytes &&
            a.chunkCount == b.chunkCount &&
            (a.note ?: "") == (b.note ?: "")

    companion object {
        private const val HIGH_WATER_BYTES = 1_048_576
        private const val LOW_WATER_RECHECK_MS = 250L
        private const val LOW_WATER_MAX_WAIT_MS = 15_000L
        private const val SEND_BATCH_SIZE = 4
        private const val KEEPALIVE_INTERVAL_MS = 25_000L
        private const val PONG_TIMEOUT_MS = 3_000L
        private const val MAX_RECONNECT_BACKOFF_MS = 10_000L
        private const val ICE_GRACE_MS = 2_500L
        private const val ICE_RESTART_FALLBACK_MS = 12_000L
        private const val RECOVERY_DEADLINE_MS = 60_000L
        private const val ACK_TIMEOUT_MS = 30_000L
        private const val RECEIVER_ACK_FLUSH_MS = 250L
        private const val MAX_RESUME_ATTEMPTS = 5
        private val TERMINAL_CLOSE_CODES = setOf(4003, 4008, 4009)
        val DEFAULT_ICE_SERVERS = listOf(P2PIceServer(urls = listOf("stun:stun.cloudflare.com:3478")))
    }
}
