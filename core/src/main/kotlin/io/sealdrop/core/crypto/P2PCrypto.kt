package io.sealdrop.core.crypto

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class P2PRole(val wire: String) {
    HOST("host"),
    PEER("peer"),
}

data class P2PRoomKeys(
    val signalKey: ByteArray,
    val dataKey: ByteArray,
) {
    fun clear() {
        signalKey.fill(0)
        dataKey.fill(0)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is P2PRoomKeys) return false
        return signalKey.contentEquals(other.signalKey) && dataKey.contentEquals(other.dataKey)
    }

    override fun hashCode(): Int =
        31 * signalKey.contentHashCode() + dataKey.contentHashCode()
}

data class P2PEncryptedSignal(
    val seq: Long,
    val iv: String,
    val ct: String,
)

data class P2PDecryptedControl(
    val seq: Long,
    val payloadJson: String,
)

/**
 * Direct P2P (WebRTC) end-to-end encryption helpers matching `packages/crypto/src/p2p.ts`
 * and Apple `P2PCrypto` byte-for-byte.
 */
object P2PCrypto {
    const val CHUNK_SIZE_BYTES = 49_152 // 48 KiB
    const val MASTER_KEY_BYTES = 32
    const val FRAME_TYPE_CONTROL: Byte = 0x01
    const val FRAME_TYPE_CHUNK: Byte = 0x02
    const val IV_BYTES = 12
    const val GCM_TAG_BYTES = 16
    const val FRAME_HEADER_BYTES = 5 // 1-byte type + 4-byte uint32 BE index/seq

    private const val MAX_UINT32 = 0xFFFF_FFFFL
    private const val HMAC_SHA256 = "HmacSHA256"
    private const val HASH_LEN = 32
    private val ROOM_ID_PATTERN = Regex("^[a-f0-9]{32}$", RegexOption.IGNORE_CASE)
    private val BASE64URL_PATTERN = Regex("^[A-Za-z0-9_-]+$")
    private val KEY_FRAGMENT_PATTERN = Regex("[#&]key=([^&]+)")

    fun isValidRoomId(roomId: String): Boolean = ROOM_ID_PATTERN.matches(roomId)

    fun isBase64Url(value: String): Boolean = value.isNotEmpty() && BASE64URL_PATTERN.matches(value)

    private fun requireRoomIdLength(roomId: String) {
        require(roomId.isNotEmpty() && roomId.length <= 128) { "invalid roomId" }
    }

    private fun requireUint32(value: Long, label: String) {
        require(value in 0L..MAX_UINT32) { "$label must be a uint32" }
    }

    private fun writeUint32BE(target: ByteArray, offset: Int, value: Long) {
        target[offset] = ((value ushr 24) and 0xFFL).toByte()
        target[offset + 1] = ((value ushr 16) and 0xFFL).toByte()
        target[offset + 2] = ((value ushr 8) and 0xFFL).toByte()
        target[offset + 3] = (value and 0xFFL).toByte()
    }

    private fun readUint32BE(source: ByteArray, offset: Int): Long =
        ((source[offset].toLong() and 0xFFL) shl 24) or
            ((source[offset + 1].toLong() and 0xFFL) shl 16) or
            ((source[offset + 2].toLong() and 0xFFL) shl 8) or
            (source[offset + 3].toLong() and 0xFFL)

    /**
     * Pure-JDK RFC 5869 HKDF-SHA-256 (API 26 safe, no external providers).
     */
    fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputLength: Int,
    ): ByteArray {
        require(outputLength in 1..(255 * HASH_LEN)) { "invalid HKDF output length" }
        val effectiveSalt = if (salt.isEmpty()) ByteArray(HASH_LEN) else salt
        val extractMac = Mac.getInstance(HMAC_SHA256)
        extractMac.init(SecretKeySpec(effectiveSalt, HMAC_SHA256))
        val prk = extractMac.doFinal(ikm)

        val expandMac = Mac.getInstance(HMAC_SHA256)
        expandMac.init(SecretKeySpec(prk, HMAC_SHA256))

        val okm = ByteArray(outputLength)
        var prev = ByteArray(0)
        var offset = 0
        var counter = 1
        try {
            while (offset < outputLength) {
                expandMac.reset()
                if (prev.isNotEmpty()) expandMac.update(prev)
                if (info.isNotEmpty()) expandMac.update(info)
                expandMac.update(counter.toByte())
                val block = expandMac.doFinal()
                val copyLen = minOf(HASH_LEN, outputLength - offset)
                block.copyInto(okm, offset, 0, copyLen)
                offset += copyLen
                prev.fill(0)
                prev = block
                counter += 1
            }
        } finally {
            prk.fill(0)
            prev.fill(0)
        }
        return okm
    }

    fun generateMasterKey(): ByteArray = CryptoEngine.randomBytes(MASTER_KEY_BYTES)

    /**
     * Derives `(joinToken, joinTokenHash)` where only `joinTokenHash` is sent on room creation.
     */
    fun deriveJoinToken(masterKey: ByteArray): Pair<String, String> {
        require(masterKey.size == MASTER_KEY_BYTES) { "invalid P2P master key length" }
        val tokenBytes = hkdfSha256(
            ikm = masterKey,
            salt = ByteArray(HASH_LEN),
            info = "sealdrop-p2p-join-v1".toByteArray(Charsets.UTF_8),
            outputLength = HASH_LEN,
        )
        return try {
            val joinToken = Base64Url.encode(tokenBytes)
            val hashBytes = MessageDigest.getInstance("SHA-256")
                .digest(joinToken.toByteArray(Charsets.UTF_8))
            joinToken to Base64Url.encode(hashBytes)
        } finally {
            tokenBytes.fill(0)
        }
    }

    fun deriveRoomKeys(masterKey: ByteArray, roomId: String): P2PRoomKeys {
        require(masterKey.size == MASTER_KEY_BYTES) { "invalid P2P master key length" }
        requireRoomIdLength(roomId)
        val salt = "sealdrop-p2p-v1:$roomId".toByteArray(Charsets.UTF_8)
        val signalKey = hkdfSha256(
            ikm = masterKey,
            salt = salt,
            info = "sealdrop-p2p-signal-v1".toByteArray(Charsets.UTF_8),
            outputLength = CryptoEngine.KEY_BYTES,
        )
        val dataKey = hkdfSha256(
            ikm = masterKey,
            salt = salt,
            info = "sealdrop-p2p-data-v1".toByteArray(Charsets.UTF_8),
            outputLength = CryptoEngine.KEY_BYTES,
        )
        return P2PRoomKeys(signalKey = signalKey, dataKey = dataKey)
    }

    fun encryptSignal(
        plaintextJson: String,
        signalKey: ByteArray,
        roomId: String,
        role: P2PRole,
        seq: Long,
    ): P2PEncryptedSignal {
        requireRoomIdLength(roomId)
        requireUint32(seq, "signal seq")
        val iv = CryptoEngine.randomBytes(IV_BYTES)
        val aad = "sealdrop-p2p-signal-v1:$roomId:${role.wire}:$seq".toByteArray(Charsets.UTF_8)
        val ct = CryptoEngine.encryptAesGcm(
            plaintext = plaintextJson.toByteArray(Charsets.UTF_8),
            key = signalKey,
            iv = iv,
            aad = aad,
        )
        return P2PEncryptedSignal(
            seq = seq,
            iv = Base64Url.encode(iv),
            ct = Base64Url.encode(ct),
        )
    }

    fun decryptSignal(
        envelope: P2PEncryptedSignal,
        signalKey: ByteArray,
        roomId: String,
        expectedRole: P2PRole,
    ): String {
        requireRoomIdLength(roomId)
        requireUint32(envelope.seq, "signal seq")
        require(isBase64Url(envelope.iv) && isBase64Url(envelope.ct)) {
            "invalid signal envelope encoding"
        }
        val iv = Base64Url.decode(envelope.iv)
        require(iv.size == IV_BYTES) { "invalid signal IV length" }
        val ct = Base64Url.decode(envelope.ct)
        require(ct.size >= GCM_TAG_BYTES) { "invalid signal ciphertext" }
        val aad = "sealdrop-p2p-signal-v1:$roomId:${expectedRole.wire}:${envelope.seq}".toByteArray(Charsets.UTF_8)
        val pt = CryptoEngine.decryptAesGcm(ciphertext = ct, key = signalKey, iv = iv, aad = aad)
        return pt.toString(Charsets.UTF_8)
    }

    fun encryptControlFrame(
        plaintextJson: String,
        dataKey: ByteArray,
        roomId: String,
        seq: Long,
    ): ByteArray {
        requireRoomIdLength(roomId)
        requireUint32(seq, "control seq")
        val iv = CryptoEngine.randomBytes(IV_BYTES)
        val aad = "sealdrop-p2p-ctrl-v1:$roomId:$seq".toByteArray(Charsets.UTF_8)
        val ct = CryptoEngine.encryptAesGcm(
            plaintext = plaintextJson.toByteArray(Charsets.UTF_8),
            key = dataKey,
            iv = iv,
            aad = aad,
        )
        val frame = ByteArray(FRAME_HEADER_BYTES + IV_BYTES + ct.size)
        frame[0] = FRAME_TYPE_CONTROL
        writeUint32BE(frame, 1, seq)
        iv.copyInto(frame, FRAME_HEADER_BYTES)
        ct.copyInto(frame, FRAME_HEADER_BYTES + IV_BYTES)
        return frame
    }

    fun decryptControlFrame(
        frame: ByteArray,
        dataKey: ByteArray,
        roomId: String,
        expectedSeq: Long? = null,
    ): P2PDecryptedControl {
        requireRoomIdLength(roomId)
        require(frame.size >= FRAME_HEADER_BYTES + IV_BYTES + GCM_TAG_BYTES) {
            "truncated P2P control frame"
        }
        require(frame[0] == FRAME_TYPE_CONTROL) { "unexpected P2P frame type" }
        val seq = readUint32BE(frame, 1)
        if (expectedSeq != null) {
            require(seq == expectedSeq) { "unexpected P2P control sequence number" }
        }
        val iv = frame.copyOfRange(FRAME_HEADER_BYTES, FRAME_HEADER_BYTES + IV_BYTES)
        val ctOffset = FRAME_HEADER_BYTES + IV_BYTES
        val aad = "sealdrop-p2p-ctrl-v1:$roomId:$seq".toByteArray(Charsets.UTF_8)
        val pt = CryptoEngine.decryptAesGcm(
            ciphertext = frame,
            offset = ctOffset,
            length = frame.size - ctOffset,
            key = dataKey,
            iv = iv,
            aad = aad,
        )
        return P2PDecryptedControl(seq = seq, payloadJson = pt.toString(Charsets.UTF_8))
    }

    fun encryptChunk(
        plaintext: ByteArray,
        dataKey: ByteArray,
        baseIv: ByteArray,
        roomId: String,
        chunkIndex: Int,
    ): ByteArray {
        requireRoomIdLength(roomId)
        require(chunkIndex >= 0) { "chunkIndex must be non-negative" }
        require(baseIv.size == IV_BYTES) { "invalid P2P base IV length" }
        val iv = StreamingCrypto.deriveChunkIv(baseIv, chunkIndex.toLong())
        val aad = "sealdrop-p2p-chunk-v1:$roomId:$chunkIndex".toByteArray(Charsets.UTF_8)
        val ct = CryptoEngine.encryptAesGcm(plaintext = plaintext, key = dataKey, iv = iv, aad = aad)
        val frame = ByteArray(FRAME_HEADER_BYTES + ct.size)
        frame[0] = FRAME_TYPE_CHUNK
        writeUint32BE(frame, 1, chunkIndex.toLong())
        ct.copyInto(frame, FRAME_HEADER_BYTES)
        return frame
    }

    fun decryptChunk(
        frame: ByteArray,
        dataKey: ByteArray,
        baseIv: ByteArray,
        roomId: String,
        expectedChunkIndex: Int,
    ): ByteArray {
        requireRoomIdLength(roomId)
        require(expectedChunkIndex >= 0) { "expectedChunkIndex must be non-negative" }
        require(baseIv.size == IV_BYTES) { "invalid P2P base IV length" }
        require(frame.size >= FRAME_HEADER_BYTES + GCM_TAG_BYTES) { "truncated P2P chunk frame" }
        require(frame[0] == FRAME_TYPE_CHUNK) { "unexpected P2P frame type" }
        val chunkIndex = readUint32BE(frame, 1)
        require(chunkIndex == expectedChunkIndex.toLong()) { "unexpected P2P chunk index" }
        val iv = StreamingCrypto.deriveChunkIv(baseIv, chunkIndex)
        val aad = "sealdrop-p2p-chunk-v1:$roomId:$expectedChunkIndex".toByteArray(Charsets.UTF_8)
        return CryptoEngine.decryptAesGcm(
            ciphertext = frame,
            offset = FRAME_HEADER_BYTES,
            length = frame.size - FRAME_HEADER_BYTES,
            key = dataKey,
            iv = iv,
            aad = aad,
        )
    }

    fun buildLink(
        roomId: String,
        masterKey: ByteArray,
        origin: String = "https://sealdrop.io",
    ): String {
        requireRoomIdLength(roomId)
        require(masterKey.size == MASTER_KEY_BYTES) { "invalid P2P master key length" }
        return "${origin.trimEnd('/')}/p/$roomId#key=${Base64Url.encode(masterKey)}"
    }

    fun parseFragment(hash: String): ByteArray? {
        val value = KEY_FRAGMENT_PATTERN.find(hash)?.groupValues?.get(1) ?: return null
        if (value.length != 43 || !Base64Url.isCanonicalForBytes(value, MASTER_KEY_BYTES)) return null
        return runCatching { Base64Url.decode(value) }
            .getOrNull()
            ?.takeIf { it.size == MASTER_KEY_BYTES }
    }
}
