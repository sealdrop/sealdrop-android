package io.sealdrop.core.crypto

import io.sealdrop.core.api.P2PIceServer
import io.sealdrop.core.api.SealDropClient
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class P2PCryptoTest {
    @Serializable
    private data class SignalDescSample(val type: String, val sdp: String)

    @Serializable
    private data class SignalSample(val kind: String, val description: SignalDescSample)

    @Serializable
    private data class AckSample(val type: String, val ok: Boolean)

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun goldenVectorInteroperability() {
        val masterKey = Base64Url.decode(GOLDEN_MASTER_KEY_B64)
        val baseIv = Base64Url.decode(GOLDEN_BASE_IV_B64)
        val expectedPayload = Base64Url.decode(GOLDEN_PAYLOAD_B64)

        val (joinToken, joinTokenHash) = P2PCrypto.deriveJoinToken(masterKey)
        assertEquals(GOLDEN_JOIN_TOKEN, joinToken)
        assertEquals(GOLDEN_JOIN_TOKEN_HASH, joinTokenHash)

        val builtLink = P2PCrypto.buildLink(GOLDEN_ROOM_ID, masterKey, origin = "https://sealdrop.io")
        assertEquals(GOLDEN_LINK, builtLink)

        val roomKeys = P2PCrypto.deriveRoomKeys(masterKey, GOLDEN_ROOM_ID)

        val envelope = P2PEncryptedSignal(seq = 0L, iv = GOLDEN_SIGNAL_IV, ct = GOLDEN_SIGNAL_CT)
        val decryptedSignalJson = P2PCrypto.decryptSignal(
            envelope = envelope,
            signalKey = roomKeys.signalKey,
            roomId = GOLDEN_ROOM_ID,
            expectedRole = P2PRole.HOST,
        )
        val decodedSignal = json.decodeFromString<SignalSample>(decryptedSignalJson)
        assertEquals(
            SignalSample(kind = "sdp", description = SignalDescSample(type = "offer", sdp = "v=0\r\n")),
            decodedSignal,
        )

        val ctrlFrame = Base64Url.decode(GOLDEN_CTRL_FRAME_B64)
        val decodedCtrl = P2PCrypto.decryptControlFrame(
            frame = ctrlFrame,
            dataKey = roomKeys.dataKey,
            roomId = GOLDEN_ROOM_ID,
            expectedSeq = 3L,
        )
        assertEquals(3L, decodedCtrl.seq)
        assertEquals(AckSample(type = "ack", ok = true), json.decodeFromString<AckSample>(decodedCtrl.payloadJson))

        val chunkFrame = Base64Url.decode(GOLDEN_CHUNK_FRAME_B64)
        val decodedChunk = P2PCrypto.decryptChunk(
            frame = chunkFrame,
            dataKey = roomKeys.dataKey,
            baseIv = baseIv,
            roomId = GOLDEN_ROOM_ID,
            expectedChunkIndex = 2,
        )
        assertArrayEquals(expectedPayload, decodedChunk)
    }

    @Test
    fun roundTripAndNegativeSecurityChecks() {
        val masterKey = P2PCrypto.generateMasterKey()
        val roomA = "a".repeat(32)
        val roomB = "b".repeat(32)
        val keysA = P2PCrypto.deriveRoomKeys(masterKey, roomA)
        val keysB = P2PCrypto.deriveRoomKeys(masterKey, roomB)

        val env = P2PCrypto.encryptSignal("""{"hello":"world"}""", keysA.signalKey, roomA, P2PRole.HOST, seq = 1L)
        assertEquals("""{"hello":"world"}""", P2PCrypto.decryptSignal(env, keysA.signalKey, roomA, P2PRole.HOST))
        assertThrows { P2PCrypto.decryptSignal(env, keysA.signalKey, roomA, P2PRole.PEER) }
        assertThrows { P2PCrypto.decryptSignal(env, keysB.signalKey, roomB, P2PRole.HOST) }

        val ctrl = P2PCrypto.encryptControlFrame("""{"type":"ack","ok":true}""", keysA.dataKey, roomA, seq = 4L)
        val decodedCtrl = P2PCrypto.decryptControlFrame(ctrl, keysA.dataKey, roomA, expectedSeq = 4L)
        assertEquals(4L, decodedCtrl.seq)
        assertEquals("""{"type":"ack","ok":true}""", decodedCtrl.payloadJson)
        assertThrows { P2PCrypto.decryptControlFrame(ctrl, keysA.dataKey, roomA, expectedSeq = 5L) }
        assertThrows { P2PCrypto.decryptControlFrame(ctrl, keysB.dataKey, roomB, expectedSeq = 4L) }

        val baseIv = CryptoEngine.generateIv()
        val payload = "secret-chunk-data".toByteArray(Charsets.UTF_8)
        val chunk = P2PCrypto.encryptChunk(payload, keysA.dataKey, baseIv, roomA, chunkIndex = 0)
        assertArrayEquals(payload, P2PCrypto.decryptChunk(chunk, keysA.dataKey, baseIv, roomA, expectedChunkIndex = 0))
        assertThrows { P2PCrypto.decryptChunk(chunk, keysA.dataKey, baseIv, roomA, expectedChunkIndex = 1) }

        val tampered = chunk.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0xFF).toByte()
        assertThrows { P2PCrypto.decryptChunk(tampered, keysA.dataKey, baseIv, roomA, expectedChunkIndex = 0) }
        assertThrows { P2PCrypto.decryptChunk(byteArrayOf(0x02, 0x00), keysA.dataKey, baseIv, roomA, expectedChunkIndex = 0) }

        assertNull(P2PCrypto.parseFragment("#key=short"))
        assertNull(P2PCrypto.parseFragment("#other=123"))
        assertNull(P2PCrypto.parseFragment("#key=" + "A".repeat(42) + "B")) // non-canonical trailing bits
        assertNotNull(P2PCrypto.parseFragment("#key=" + Base64Url.encode(masterKey)))
    }

    @Test
    fun sealDropLinksParsesDirectP2PLinks() {
        val keyBytes = ByteArray(32) { 0x42 }
        val keyFrag = Base64Url.encode(keyBytes)
        val room = "deadbeef0123456789abcdef01234567"

        val https = SealDropLinks.parse("https://sealdrop.io/p/$room#key=$keyFrag") as? SealDropLink.DirectP2P
        assertNotNull(https)
        assertEquals("https://sealdrop.io", https!!.origin)
        assertEquals(room, https.roomId)
        assertArrayEquals(keyBytes, https.masterKey)

        val customScheme = SealDropLinks.parse("sealdrop://p/$room#key=$keyFrag") as? SealDropLink.DirectP2P
        assertNotNull(customScheme)
        assertEquals("https://sealdrop.io", customScheme!!.origin)
        assertEquals(room, customScheme.roomId)
        assertArrayEquals(keyBytes, customScheme.masterKey)

        val localHttp = SealDropLinks.parse("http://localhost:8787/p/$room#key=$keyFrag") as? SealDropLink.DirectP2P
        assertNotNull(localHttp)
        assertEquals("http://localhost:8787", localHttp!!.origin)

        val emuHttp = SealDropLinks.parse("http://10.0.2.2:8787/p/$room#key=$keyFrag") as? SealDropLink.DirectP2P
        assertNotNull(emuHttp)
        assertEquals("http://10.0.2.2:8787", emuHttp!!.origin)

        assertNull(SealDropLinks.parse("http://sealdrop.io/p/$room#key=$keyFrag"))
        assertNull(SealDropLinks.parse("https://sealdrop.io/p/not-hex#key=$keyFrag"))
        assertNull(SealDropLinks.parse("https://sealdrop.io/p/$room"))
        assertNull(SealDropLinks.parse("https://sealdrop.io/p/$room#key=short"))
    }

    @Test
    fun iceServerDecodingAndWsUrls() {
        val single = json.decodeFromString<P2PIceServer>("""{"urls":"stun:stun.cloudflare.com:3478"}""")
        assertEquals(listOf("stun:stun.cloudflare.com:3478"), single.urls)

        val array = json.decodeFromString<P2PIceServer>(
            """{"urls":["stun:a:3478","turn:b:3478?transport=udp"],"username":"u","credential":"c"}""",
        )
        assertEquals(listOf("stun:a:3478", "turn:b:3478?transport=udp"), array.urls)
        assertEquals("u", array.username)
        assertEquals("c", array.credential)

        val room = "0123456789abcdef0123456789abcdef"
        assertEquals(
            "wss://sealdrop.io/api/p2p/rooms/$room/ws",
            SealDropClient("https://sealdrop.io").p2pWebSocketUrl(room),
        )
        assertEquals(
            "ws://10.0.2.2:8787/api/p2p/rooms/$room/ws",
            SealDropClient("http://10.0.2.2:8787").p2pWebSocketUrl(room),
        )
    }

    private fun assertThrows(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: Throwable) {
            threw = true
        }
        assertTrue("Expected exception to be thrown", threw)
    }

    companion object {
        private const val GOLDEN_ROOM_ID = "0123456789abcdef0123456789abcdef"
        private const val GOLDEN_MASTER_KEY_B64 = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA"
        private const val GOLDEN_BASE_IV_B64 = "oKGio6Slpqeoqaqr"
        private const val GOLDEN_PAYLOAD_B64 = "AAcOFRwjKjE4P0ZNVFtiaXB3foWMk5qhqK-2vcTL0tng5-71_AMKERgfJi00O0JJUFdeZWxzeoGIj5adpKuyuQ"
        private const val GOLDEN_JOIN_TOKEN = "AKS8oXyijpq47o0IGobrki25I4Oyh-P2QF59OwFj-iA"
        private const val GOLDEN_JOIN_TOKEN_HASH = "Lozb7SvbX2UWJv6JK39fHf5gO-e0JT-rWgz6v0ZCeYw"
        private const val GOLDEN_LINK = "https://sealdrop.io/p/0123456789abcdef0123456789abcdef#key=AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA"
        private const val GOLDEN_SIGNAL_IV = "EBESExQVFhcYGRob"
        private const val GOLDEN_SIGNAL_CT = "GCQsjNC52NrylyVP650YIs06HYWIFrwRXfaNqLB-NKFyIvOccev6kHINARPSnmCKtuMd6I8bkDlIOozEwpAMnGqgO4dKfciZLCUQPLY"
        private const val GOLDEN_CTRL_FRAME_B64 = "AQAAAAMgISIjJCUmJygpKiuCG_WYSkmBRFmHth0VG7ySLJKxx9rfrTDmmeycvMDWNaby45B0EqHF"
        private const val GOLDEN_CHUNK_FRAME_B64 = "AgAAAAKzKd8uM_2a97QdhqS1DBHO6NIcVxgn_GNbe1Im6K3YhkYzrCKUMpXXep-zZaWeUVQrHx2uDyhPZIvHkfnHOHtapb7JOuwaVsP4Vej6wWagmw"
    }
}
