package io.sealdrop.app.p2p

import io.sealdrop.core.api.P2PIceServer
import io.sealdrop.core.crypto.Base64Url
import io.sealdrop.core.crypto.P2PCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList

private class FakeWebRTCTransport : P2PWebRTCTransport {
    override var onIceCandidate: ((P2PIceCandidatePayload) -> Unit)? = null
    override var onConnectionStateChange: ((String, String) -> Unit)? = null
    override var onDataChannelOpen: (() -> Unit)? = null
    override var onDataChannelClose: (() -> Unit)? = null
    override var onDataChannelMessage: ((ByteArray) -> Unit)? = null
    override var onBufferedAmountLow: (() -> Unit)? = null

    val sentFrames = CopyOnWriteArrayList<ByteArray>()
    var peerForward: ((ByteArray) -> Unit)? = null
    var mutateBeforeForward: ((ByteArray) -> ByteArray)? = null

    override suspend fun prepare() {}
    override suspend fun createPeerConnection(iceServers: List<P2PIceServer>, isOfferer: Boolean) {}
    override suspend fun createOffer(iceRestart: Boolean) = P2PSessionDescription("offer", "v=0\r\n")
    override suspend fun setRemoteOfferAndCreateAnswer(offer: P2PSessionDescription) = P2PSessionDescription("answer", "v=0\r\n")
    override suspend fun setRemoteDescription(description: P2PSessionDescription) {}
    override suspend fun addIceCandidate(candidate: P2PIceCandidatePayload) {}

    override suspend fun sendFrames(frames: List<ByteArray>): Int {
        for (frame in frames) {
            sentFrames.add(frame)
            val outbound = mutateBeforeForward?.invoke(frame) ?: frame
            peerForward?.invoke(outbound)
        }
        return 0
    }

    override suspend fun closePeerConnection() {}
    override fun teardown() {}
}

class P2PSessionManagerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    @Test
    fun fullEncryptedManifestAcceptChunkEofAckFlow() = runBlocking {
        val roomId = "0123456789abcdef0123456789abcdef"
        val masterKey = P2PCrypto.generateMasterKey()
        val senderKeys = P2PCrypto.deriveRoomKeys(masterKey, roomId)
        val receiverKeys = P2PCrypto.deriveRoomKeys(masterKey, roomId)

        val payload = ByteArray(140 * 1024) { idx -> ((idx * 37) and 0xFF).toByte() }
        val srcFile = tempFolder.newFile("secret-report.bin").apply { writeBytes(payload) }
        val cacheDir = tempFolder.newFolder("cache")
        var committedBytes: ByteArray? = null
        var committedName: String? = null

        val senderScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val senderBridge = FakeWebRTCTransport()
        val receiverBridge = FakeWebRTCTransport()

        val sender = P2PSessionManager(
            scope = senderScope,
            httpClient = OkHttpClient(),
            cacheDir = cacheDir,
            transportFactory = { senderBridge },
            commitDownload = { _, _, _ -> error("sender should not commit download") },
            resolveRoomAuth = { _, _, _ -> null to null },
        )
        val receiver = P2PSessionManager(
            scope = receiverScope,
            httpClient = OkHttpClient(),
            cacheDir = cacheDir,
            transportFactory = { receiverBridge },
            commitDownload = { file, name, _ ->
                committedBytes = file.readBytes()
                committedName = name
                null
            },
            resolveRoomAuth = { _, _, _ -> null to null },
        )

        senderBridge.peerForward = { frame -> receiverBridge.onDataChannelMessage?.invoke(frame) }
        receiverBridge.peerForward = { frame -> senderBridge.onDataChannelMessage?.invoke(frame) }

        try {
            sender.startSendSuspend(
                origin = "https://sealdrop.io",
                stagedFile = srcFile,
                displayName = "secret-report.bin",
                mimeType = "application/octet-stream",
                note = "Top secret note",
                plusToken = null,
                ownsFile = false,
                connectSignaling = false,
            )
            receiver.startReceiveSuspend(
                origin = "https://sealdrop.io",
                roomId = roomId,
                masterKey = masterKey,
                connectSignaling = false,
            )

            sender.attachTransportForTest(roomId, senderKeys, senderBridge, RandomAccessFile(srcFile, "r"))
            receiver.attachTransportForTest(roomId, receiverKeys, receiverBridge)

            sender.triggerDataChannelOpenForTest()
            awaitUntil({ "receiver ReadyToAccept (sender=${sender.state.value.phase}, receiver=${receiver.state.value.phase})" }) {
                receiver.state.value.phase is P2PPhase.ReadyToAccept
            }
            assertEquals("secret-report.bin", receiver.state.value.filename)
            assertEquals("Top secret note", receiver.state.value.note)
            assertEquals(payload.size.toLong(), receiver.state.value.totalBytes)

            receiver.acceptReceiveSuspend()
            awaitUntil({ "both Completed (sender=${sender.state.value.phase}, receiver=${receiver.state.value.phase})" }) {
                sender.state.value.phase is P2PPhase.Completed &&
                    receiver.state.value.phase is P2PPhase.Completed
            }

            assertEquals(P2PPhase.Completed(verified = true), sender.state.value.phase)
            assertEquals(P2PPhase.Completed(verified = true), receiver.state.value.phase)
            assertEquals("secret-report.bin", committedName)
            assertArrayEquals(payload, committedBytes)
            assertTrue(cacheDir.listFiles().orEmpty().none { it.name.startsWith("p2p_recv_") })
        } finally {
            sender.dispose()
            receiver.dispose()
            senderScope.cancel()
            receiverScope.cancel()
        }
    }

    @Test
    fun sha256MismatchRejectsAndDiscardsCorruptedFile() = runBlocking {
        val roomId = "abcdef0123456789abcdef0123456789"
        val masterKey = P2PCrypto.generateMasterKey()
        val senderKeys = P2PCrypto.deriveRoomKeys(masterKey, roomId)
        val receiverKeys = P2PCrypto.deriveRoomKeys(masterKey, roomId)

        val payload = ByteArray(10 * 1024) { idx -> (idx and 0xFF).toByte() }
        val srcFile = tempFolder.newFile("sample.bin").apply { writeBytes(payload) }
        val cacheDir = tempFolder.newFolder("cache2")
        var committed = false

        val senderScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val senderBridge = FakeWebRTCTransport()
        val receiverBridge = FakeWebRTCTransport()

        val sender = P2PSessionManager(
            scope = senderScope,
            httpClient = OkHttpClient(),
            cacheDir = cacheDir,
            transportFactory = { senderBridge },
            commitDownload = { _, _, _ -> error("unexpected") },
            resolveRoomAuth = { _, _, _ -> null to null },
        )
        val receiver = P2PSessionManager(
            scope = receiverScope,
            httpClient = OkHttpClient(),
            cacheDir = cacheDir,
            transportFactory = { receiverBridge },
            commitDownload = { _, _, _ ->
                committed = true
                null
            },
            resolveRoomAuth = { _, _, _ -> null to null },
        )

        senderBridge.mutateBeforeForward = { frame ->
            if (frame.isNotEmpty() && frame[0] == P2PCrypto.FRAME_TYPE_CONTROL) {
                val ctrl = P2PCrypto.decryptControlFrame(frame, senderKeys.dataKey, roomId)
                val parsed = json.decodeFromString<P2PControlPayload>(ctrl.payloadJson)
                if (parsed.type == "eof") {
                    val wrongSha = Base64Url.encode(ByteArray(32) { 0x55 })
                    P2PCrypto.encryptControlFrame(
                        json.encodeToString(P2PControlPayload(type = "eof", sha256 = wrongSha)),
                        senderKeys.dataKey,
                        roomId,
                        ctrl.seq,
                    )
                } else {
                    frame
                }
            } else {
                frame
            }
        }
        senderBridge.peerForward = { frame -> receiverBridge.onDataChannelMessage?.invoke(frame) }
        receiverBridge.peerForward = { frame -> senderBridge.onDataChannelMessage?.invoke(frame) }

        try {
            sender.startSendSuspend(
                origin = "https://sealdrop.io",
                stagedFile = srcFile,
                displayName = "sample.bin",
                mimeType = "application/octet-stream",
                note = null,
                plusToken = null,
                ownsFile = false,
                connectSignaling = false,
            )
            receiver.startReceiveSuspend(
                origin = "https://sealdrop.io",
                roomId = roomId,
                masterKey = masterKey,
                connectSignaling = false,
            )

            sender.attachTransportForTest(roomId, senderKeys, senderBridge, RandomAccessFile(srcFile, "r"))
            receiver.attachTransportForTest(roomId, receiverKeys, receiverBridge)

            sender.triggerDataChannelOpenForTest()
            awaitUntil({ "receiver ReadyToAccept mismatch (sender=${sender.state.value.phase}, receiver=${receiver.state.value.phase})" }) {
                receiver.state.value.phase is P2PPhase.ReadyToAccept
            }
            receiver.acceptReceiveSuspend()
            awaitUntil({ "both Completed mismatch (sender=${sender.state.value.phase}, receiver=${receiver.state.value.phase})" }) {
                sender.state.value.phase is P2PPhase.Completed &&
                    receiver.state.value.phase is P2PPhase.Completed
            }

            assertEquals(P2PPhase.Completed(verified = false), sender.state.value.phase)
            assertEquals(P2PPhase.Completed(verified = false), receiver.state.value.phase)
            assertFalse(committed)
            assertNull(receiver.state.value.savedDownload)
            assertTrue(cacheDir.listFiles().orEmpty().none { it.name.startsWith("p2p_recv_") })
        } finally {
            sender.dispose()
            receiver.dispose()
            senderScope.cancel()
            receiverScope.cancel()
        }
    }

    private suspend fun awaitUntil(label: () -> String, timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            delay(15L)
        }
        throw AssertionError("Timed out waiting for: ${label()}")
    }
}
