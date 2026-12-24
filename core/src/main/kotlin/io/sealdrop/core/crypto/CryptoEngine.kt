package io.sealdrop.core.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class FileMetadata(
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
    val storageFormat: String? = null,
    val chunkSizeBytes: Int? = null,
    val chunkCount: Int? = null,
    val padded: Boolean? = null,
    val paddedSizeBytes: Long? = null,
    val note: String? = null,
    val senderName: String? = null,
    val sha256: String? = null,
)

object CryptoEngine {
    const val KEY_BYTES = 32
    const val IV_BYTES = 12
    const val GCM_TAG_BITS = 128
    const val GCM_TAG_BYTES = 16

    private val secureRandom = SecureRandom()
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun randomBytes(length: Int): ByteArray = ByteArray(length).also { secureRandom.nextBytes(it) }

    fun fillRandom(dest: ByteArray, offset: Int = 0, length: Int = dest.size - offset) {
        if (offset == 0 && length == dest.size) {
            secureRandom.nextBytes(dest)
            return
        }
        val scratch = ByteArray(minOf(length, 64 * 1024))
        var pos = offset
        var remaining = length
        while (remaining > 0) {
            val take = minOf(remaining, scratch.size)
            secureRandom.nextBytes(scratch)
            scratch.copyInto(dest, pos, 0, take)
            pos += take
            remaining -= take
        }
        scratch.fill(0)
    }

    fun generateFileKey(): ByteArray = randomBytes(KEY_BYTES)

    fun generateIv(): ByteArray = randomBytes(IV_BYTES)

    fun encryptAesGcm(
        plaintext: ByteArray,
        key: ByteArray,
        iv: ByteArray,
        aad: ByteArray? = null,
    ): ByteArray {
        require(key.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        require(iv.size == IV_BYTES) { "GCM IV must be 12 bytes" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null) cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    fun decryptAesGcm(
        ciphertext: ByteArray,
        key: ByteArray,
        iv: ByteArray,
        aad: ByteArray? = null,
    ): ByteArray = decryptAesGcm(ciphertext, 0, ciphertext.size, key, iv, aad)

    fun decryptAesGcm(
        ciphertext: ByteArray,
        offset: Int,
        length: Int,
        key: ByteArray,
        iv: ByteArray,
        aad: ByteArray? = null,
    ): ByteArray {
        require(key.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        require(iv.size == IV_BYTES) { "GCM IV must be 12 bytes" }
        require(offset >= 0 && length >= GCM_TAG_BYTES && offset + length <= ciphertext.size) { "ciphertext too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext, offset, length)
    }

    fun encryptMetadata(meta: FileMetadata, key: ByteArray, iv: ByteArray): ByteArray {
        val encoded = json.encodeToString(meta).toByteArray(Charsets.UTF_8)
        return encryptAesGcm(encoded, key, iv)
    }

    fun decryptMetadata(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): FileMetadata {
        val decoded = decryptAesGcm(ciphertext, key, iv)
        return json.decodeFromString(decoded.toString(Charsets.UTF_8))
    }
}
