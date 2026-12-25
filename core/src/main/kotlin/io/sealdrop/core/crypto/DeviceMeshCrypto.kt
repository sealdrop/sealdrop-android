package io.sealdrop.core.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val LOWER_HEX_CHARS = "0123456789abcdef"

private val meshJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

internal fun bytesToLowerHex(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): String {
    val chars = CharArray(length * 2)
    for (i in 0 until length) {
        val v = bytes[offset + i].toInt() and 0xFF
        chars[i * 2] = LOWER_HEX_CHARS[v ushr 4]
        chars[i * 2 + 1] = LOWER_HEX_CHARS[v and 0x0F]
    }
    return String(chars)
}

/**
 * Rotating private LAN beacon helpers matching `sealdrop-lan-v1` byte-for-byte across TS, Swift, and Kotlin.
 */
object LanBeaconCrypto {
    const val SERVICE_TYPE = "_sealdrop._tcp."
    const val INSTANCE_PREFIX = "sd-"
    const val BUCKET_SECONDS = 300L
    const val TAG_BYTES = 8
    const val TAG_HEX_LENGTH = TAG_BYTES * 2
    const val TXT_VERSION_KEY = "v"
    const val TXT_VERSION_VALUE = "1"

    private const val HMAC_SHA256 = "HmacSHA256"

    fun currentBucket(unixEpochSeconds: Long): Long = Math.floorDiv(unixEpochSeconds, BUCKET_SECONDS)

    fun computeTag(fingerprint: String, bucket: Long): String {
        require(fingerprint.isNotEmpty()) { "fingerprint is empty" }
        val mac = Mac.getInstance(HMAC_SHA256)
        mac.init(SecretKeySpec(fingerprint.toByteArray(Charsets.UTF_8), HMAC_SHA256))
        val digest = mac.doFinal("sealdrop-lan-v1:$bucket".toByteArray(Charsets.UTF_8))
        return bytesToLowerHex(digest, 0, TAG_BYTES)
    }

    fun buildServiceName(fingerprint: String, unixEpochSeconds: Long): String =
        "$INSTANCE_PREFIX${computeTag(fingerprint, currentBucket(unixEpochSeconds))}"

    fun matchesServiceName(serviceName: String, fingerprint: String, unixEpochSeconds: Long): Boolean {
        val normalized = serviceName.trim().lowercase()
        if (!normalized.startsWith(INSTANCE_PREFIX)) return false
        if (normalized.length != INSTANCE_PREFIX.length + TAG_HEX_LENGTH) return false
        if (fingerprint.isEmpty()) return false
        val actualBytes = normalized.substring(INSTANCE_PREFIX.length).toByteArray(Charsets.US_ASCII)
        val bucket = currentBucket(unixEpochSeconds)
        for (delta in -1L..1L) {
            val expectedBytes = computeTag(fingerprint, bucket + delta).toByteArray(Charsets.US_ASCII)
            if (MessageDigest.isEqual(actualBytes, expectedBytes)) return true
        }
        return false
    }
}

@Serializable
data class PairDeviceInfo(
    val inboxId: String,
    val displayName: String,
    val publicKey: String,
    val fingerprint: String,
    val origin: String,
    val requiresPin: Boolean,
)

data class EncryptedPairPayload(
    val ciphertext: String,
    val iv: String,
)

/**
 * Two-way device pairing crypto (`sealdrop-pair-a-v1` / `sealdrop-pair-b-v1`).
 */
object PairCrypto {
    const val PAIR_KEY_BYTES = 32
    const val PAIR_KEY_B64_LEN = 43

    private val AAD_OFFER = "sealdrop-pair-a-v1".toByteArray(Charsets.UTF_8)
    private val AAD_REPLY = "sealdrop-pair-b-v1".toByteArray(Charsets.UTF_8)
    private val INBOX_HEX_PATTERN = Regex("^[a-f0-9]{32}$", RegexOption.IGNORE_CASE)
    private val KEY_PARAM_PATTERN = Regex("[#&]k=([^&]+)")
    private val LOCAL_DEV_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

    fun generatePairKey(): ByteArray = CryptoEngine.randomBytes(PAIR_KEY_BYTES)

    fun encryptOffer(info: PairDeviceInfo, pairKey: ByteArray): EncryptedPairPayload =
        encryptWithAad(info, pairKey, AAD_OFFER)

    fun decryptOffer(ciphertext: String, iv: String, pairKey: ByteArray): PairDeviceInfo =
        decryptWithAad(ciphertext, iv, pairKey, AAD_OFFER)

    fun encryptReply(info: PairDeviceInfo, pairKey: ByteArray): EncryptedPairPayload =
        encryptWithAad(info, pairKey, AAD_REPLY)

    fun decryptReply(ciphertext: String, iv: String, pairKey: ByteArray): PairDeviceInfo =
        decryptWithAad(ciphertext, iv, pairKey, AAD_REPLY)

    fun verifyDeviceInfo(info: PairDeviceInfo): Boolean {
        if (!INBOX_HEX_PATTERN.matches(info.inboxId)) return false
        if (info.displayName.isBlank() || info.displayName.length > 80) return false
        val originUri = runCatching { URI(info.origin.trim()) }.getOrNull() ?: return false
        val scheme = originUri.scheme?.lowercase() ?: return false
        val host = originUri.host?.lowercase() ?: return false
        if (scheme != "https" && !(scheme == "http" && host in LOCAL_DEV_HOSTS)) return false
        val pubBytes = runCatching {
            Base64Url.decodeExact(info.publicKey, XWingCrypto.PUBLIC_KEY_BYTES, "X-Wing public key")
        }.getOrNull() ?: return false
        val computedFp = Base64Url.encode(MessageDigest.getInstance("SHA-256").digest(pubBytes))
        return StreamingCrypto.constantTimeEquals(computedFp, info.fingerprint)
    }

    fun parsePairKeyFragment(hash: String): ByteArray? {
        val value = KEY_PARAM_PATTERN.find(hash)?.groupValues?.get(1) ?: return null
        if (value.length != PAIR_KEY_B64_LEN || !Base64Url.isCanonicalForBytes(value, PAIR_KEY_BYTES)) return null
        return runCatching { Base64Url.decode(value) }
            .getOrNull()
            ?.takeIf { it.size == PAIR_KEY_BYTES }
    }

    private fun encryptWithAad(
        info: PairDeviceInfo,
        pairKey: ByteArray,
        aad: ByteArray,
    ): EncryptedPairPayload {
        require(pairKey.size == PAIR_KEY_BYTES) { "invalid pairKey length" }
        val iv = CryptoEngine.generateIv()
        val plaintext = meshJson.encodeToString(info).toByteArray(Charsets.UTF_8)
        val ct = CryptoEngine.encryptAesGcm(plaintext = plaintext, key = pairKey, iv = iv, aad = aad)
        return EncryptedPairPayload(
            ciphertext = Base64Url.encode(ct),
            iv = Base64Url.encode(iv),
        )
    }

    private fun decryptWithAad(
        ciphertext: String,
        iv: String,
        pairKey: ByteArray,
        aad: ByteArray,
    ): PairDeviceInfo {
        require(pairKey.size == PAIR_KEY_BYTES) { "invalid pairKey length" }
        val ivBytes = Base64Url.decodeExact(iv, CryptoEngine.IV_BYTES, "pair IV")
        val ctBytes = Base64Url.decode(ciphertext)
        require(ctBytes.size >= CryptoEngine.GCM_TAG_BYTES) { "invalid pair ciphertext" }
        val pt = CryptoEngine.decryptAesGcm(ciphertext = ctBytes, key = pairKey, iv = ivBytes, aad = aad)
        return meshJson.decodeFromString(pt.toString(Charsets.UTF_8))
    }
}

@Serializable
data class P2PKnockPayload(
    val type: String = TYPE_V1,
    val roomId: String,
    val masterKey: String,
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
    val senderName: String? = null,
    val note: String? = null,
) {
    companion object {
        const val TYPE_V1 = "p2p_knock_v1"
    }
}

data class EncryptedP2PKnock(
    val keyExchange: String = XWingCrypto.IDENTIFIER,
    val kemCiphertext: String,
    val wrappedKey: String,
    val wrappedKeyIv: String,
    val encryptedPayload: String,
    val payloadIv: String,
)

/**
 * Zero-knowledge P2P knock crypto (`sealdrop-p2p-knock-v1:<inboxId>`).
 */
object P2PKnockCrypto {
    private fun payloadAad(inboxId: String): ByteArray {
        require(inboxId.isNotEmpty() && inboxId.length <= 128) { "invalid inboxId" }
        return "sealdrop-p2p-knock-v1:$inboxId".toByteArray(Charsets.UTF_8)
    }

    fun encrypt(
        payload: P2PKnockPayload,
        targetInboxId: String,
        targetPublicKey: String,
    ): EncryptedP2PKnock {
        require(payload.type == P2PKnockPayload.TYPE_V1) { "unsupported knock type" }
        require(P2PCrypto.isValidRoomId(payload.roomId)) { "invalid P2P roomId" }
        require(Base64Url.isCanonicalForBytes(payload.masterKey, P2PCrypto.MASTER_KEY_BYTES)) {
            "invalid P2P masterKey"
        }
        val ephemeralKey = CryptoEngine.generateFileKey()
        return try {
            val wrapped = XWingCrypto.wrapFileKey(ephemeralKey, targetPublicKey, targetInboxId)
            val iv = CryptoEngine.generateIv()
            val plaintext = meshJson.encodeToString(payload).toByteArray(Charsets.UTF_8)
            val ct = CryptoEngine.encryptAesGcm(
                plaintext = plaintext,
                key = ephemeralKey,
                iv = iv,
                aad = payloadAad(targetInboxId),
            )
            EncryptedP2PKnock(
                keyExchange = XWingCrypto.IDENTIFIER,
                kemCiphertext = wrapped.kemCiphertext,
                wrappedKey = wrapped.wrappedKey,
                wrappedKeyIv = wrapped.wrappedKeyIv,
                encryptedPayload = Base64Url.encode(ct),
                payloadIv = Base64Url.encode(iv),
            )
        } finally {
            ephemeralKey.fill(0)
        }
    }

    fun decrypt(
        knock: EncryptedP2PKnock,
        inboxId: String,
        ownerPrivateKeyFragment: String,
    ): P2PKnockPayload {
        require(knock.keyExchange == XWingCrypto.IDENTIFIER) { "unsupported knock key exchange" }
        val ephemeralKey = XWingCrypto.unwrapFileKey(
            wrappedKey = knock.wrappedKey,
            kemCiphertext = knock.kemCiphertext,
            wrappedKeyIv = knock.wrappedKeyIv,
            ownerPrivateKeyFragment = ownerPrivateKeyFragment,
            dropId = inboxId,
        )
        return try {
            val ivBytes = Base64Url.decodeExact(knock.payloadIv, CryptoEngine.IV_BYTES, "knock payload IV")
            val ctBytes = Base64Url.decode(knock.encryptedPayload)
            require(ctBytes.size >= CryptoEngine.GCM_TAG_BYTES) { "invalid knock ciphertext" }
            val pt = CryptoEngine.decryptAesGcm(
                ciphertext = ctBytes,
                key = ephemeralKey,
                iv = ivBytes,
                aad = payloadAad(inboxId),
            )
            val parsed = meshJson.decodeFromString<P2PKnockPayload>(pt.toString(Charsets.UTF_8))
            require(parsed.type == P2PKnockPayload.TYPE_V1) { "unexpected knock payload type" }
            require(P2PCrypto.isValidRoomId(parsed.roomId)) { "invalid knock roomId" }
            require(Base64Url.isCanonicalForBytes(parsed.masterKey, P2PCrypto.MASTER_KEY_BYTES)) {
                "invalid knock masterKey"
            }
            require(parsed.sizeBytes > 0L) { "invalid knock sizeBytes" }
            parsed
        } finally {
            ephemeralKey.fill(0)
        }
    }
}

@Serializable
data class LanManifest(
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
    val chunkSizeBytes: Int = P2PCrypto.CHUNK_SIZE_BYTES,
    val chunkCount: Int,
    val baseIv: String,
    val senderName: String? = null,
    val note: String? = null,
)

@Serializable
data class LanHello(
    val v: Int = LanCrypto.PROTOCOL_VERSION,
    val inboxId: String,
    val kemCiphertext: String,
    val wrappedKey: String,
    val wrappedKeyIv: String,
    val encryptedManifest: String,
    val manifestIv: String,
)

@Serializable
data class LanControlMessage(
    val type: String,
    val sha256: String? = null,
    val ok: Boolean? = null,
)

data class LanHelloSealed(
    val hello: LanHello,
    val dataKey: ByteArray,
) {
    fun clear() {
        dataKey.fill(0)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LanHelloSealed) return false
        return hello == other.hello && dataKey.contentEquals(other.dataKey)
    }

    override fun hashCode(): Int = 31 * hello.hashCode() + dataKey.contentHashCode()
}

data class LanHelloOpened(
    val manifest: LanManifest,
    val dataKey: ByteArray,
) {
    fun clear() {
        dataKey.fill(0)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LanHelloOpened) return false
        return manifest == other.manifest && dataKey.contentEquals(other.dataKey)
    }

    override fun hashCode(): Int = 31 * manifest.hashCode() + dataKey.contentHashCode()
}

/**
 * Direct LAN TCP transfer crypto (`sealdrop-lan-tcp-v1`).
 */
object LanCrypto {
    const val PROTOCOL_VERSION = 1
    const val MAX_FRAME_BYTES = 131_072
    const val CONTROL_SEQ_ACCEPT = 0L
    const val CONTROL_SEQ_EOF = 1L
    const val CONTROL_SEQ_ACK = 2L

    private val DATA_INFO = "sealdrop-lan-data-v1".toByteArray(Charsets.UTF_8)

    private fun dataSalt(inboxId: String): ByteArray {
        require(inboxId.isNotEmpty() && inboxId.length <= 128) { "invalid inboxId" }
        return "sealdrop-lan-v1:$inboxId".toByteArray(Charsets.UTF_8)
    }

    private fun manifestAad(inboxId: String): ByteArray {
        require(inboxId.isNotEmpty() && inboxId.length <= 128) { "invalid inboxId" }
        return "sealdrop-lan-manifest-v1:$inboxId".toByteArray(Charsets.UTF_8)
    }

    fun deriveDataKey(sessionKey: ByteArray, targetInboxId: String): ByteArray {
        require(sessionKey.size == CryptoEngine.KEY_BYTES) { "sessionKey must be 32 bytes" }
        return P2PCrypto.hkdfSha256(
            ikm = sessionKey,
            salt = dataSalt(targetInboxId),
            info = DATA_INFO,
            outputLength = CryptoEngine.KEY_BYTES,
        )
    }

    fun createHello(
        manifest: LanManifest,
        targetInboxId: String,
        targetPublicKey: String,
    ): LanHelloSealed {
        require(manifest.sizeBytes > 0L) { "manifest sizeBytes must be positive" }
        require(manifest.chunkSizeBytes in 1..65_536) { "invalid manifest chunkSizeBytes" }
        require(Base64Url.isCanonicalForBytes(manifest.baseIv, P2PCrypto.IV_BYTES)) { "invalid manifest baseIv" }
        val expectedChunks = ((manifest.sizeBytes + manifest.chunkSizeBytes - 1L) / manifest.chunkSizeBytes).toInt()
        require(manifest.chunkCount == expectedChunks) { "manifest chunkCount mismatch" }

        val sessionKey = CryptoEngine.generateFileKey()
        return try {
            val wrapped = XWingCrypto.wrapFileKey(sessionKey, targetPublicKey, targetInboxId)
            val dataKey = deriveDataKey(sessionKey, targetInboxId)
            val iv = CryptoEngine.generateIv()
            val plaintext = meshJson.encodeToString(manifest).toByteArray(Charsets.UTF_8)
            val ct = CryptoEngine.encryptAesGcm(
                plaintext = plaintext,
                key = dataKey,
                iv = iv,
                aad = manifestAad(targetInboxId),
            )
            val hello = LanHello(
                v = PROTOCOL_VERSION,
                inboxId = targetInboxId,
                kemCiphertext = wrapped.kemCiphertext,
                wrappedKey = wrapped.wrappedKey,
                wrappedKeyIv = wrapped.wrappedKeyIv,
                encryptedManifest = Base64Url.encode(ct),
                manifestIv = Base64Url.encode(iv),
            )
            LanHelloSealed(hello = hello, dataKey = dataKey)
        } finally {
            sessionKey.fill(0)
        }
    }

    fun openHello(
        hello: LanHello,
        expectedInboxId: String,
        ownerPrivateKeyFragment: String,
    ): LanHelloOpened {
        require(hello.v == PROTOCOL_VERSION) { "unsupported LAN protocol version" }
        require(hello.inboxId == expectedInboxId) { "LAN hello inbox mismatch" }
        val sessionKey = XWingCrypto.unwrapFileKey(
            wrappedKey = hello.wrappedKey,
            kemCiphertext = hello.kemCiphertext,
            wrappedKeyIv = hello.wrappedKeyIv,
            ownerPrivateKeyFragment = ownerPrivateKeyFragment,
            dropId = expectedInboxId,
        )
        return try {
            val dataKey = deriveDataKey(sessionKey, expectedInboxId)
            val ivBytes = Base64Url.decodeExact(hello.manifestIv, CryptoEngine.IV_BYTES, "LAN manifest IV")
            val ctBytes = Base64Url.decode(hello.encryptedManifest)
            require(ctBytes.size >= CryptoEngine.GCM_TAG_BYTES) { "invalid LAN manifest ciphertext" }
            val pt = try {
                CryptoEngine.decryptAesGcm(
                    ciphertext = ctBytes,
                    key = dataKey,
                    iv = ivBytes,
                    aad = manifestAad(expectedInboxId),
                )
            } catch (err: Throwable) {
                dataKey.fill(0)
                throw err
            }
            val manifest = meshJson.decodeFromString<LanManifest>(pt.toString(Charsets.UTF_8))
            if (manifest.sizeBytes <= 0L ||
                manifest.chunkSizeBytes !in 1..65_536 ||
                !Base64Url.isCanonicalForBytes(manifest.baseIv, P2PCrypto.IV_BYTES)
            ) {
                dataKey.fill(0)
                throw IllegalArgumentException("invalid LAN manifest")
            }
            val expectedChunksLong = (manifest.sizeBytes + manifest.chunkSizeBytes - 1L) / manifest.chunkSizeBytes
            if (expectedChunksLong > Int.MAX_VALUE.toLong() || manifest.chunkCount != expectedChunksLong.toInt()) {
                dataKey.fill(0)
                throw IllegalArgumentException("LAN manifest chunkCount mismatch")
            }
            LanHelloOpened(manifest = manifest, dataKey = dataKey)
        } finally {
            sessionKey.fill(0)
        }
    }

    fun encodeHello(hello: LanHello): ByteArray =
        meshJson.encodeToString(hello).toByteArray(Charsets.UTF_8)

    fun decodeHello(bytes: ByteArray): LanHello =
        meshJson.decodeFromString(bytes.toString(Charsets.UTF_8))

    fun encodeControlJson(message: LanControlMessage): String =
        meshJson.encodeToString(message)

    fun decodeControlJson(jsonText: String): LanControlMessage =
        meshJson.decodeFromString(jsonText)
}
