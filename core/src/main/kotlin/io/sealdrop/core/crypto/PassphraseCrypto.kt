package io.sealdrop.core.crypto

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class WrappedKeyResult(
    val wrappedKey: String,
    val salt: ByteArray,
    val iv: ByteArray,
)

object PassphraseCrypto {
    const val SALT_BYTES = 16
    const val PBKDF2_ITERATIONS = 600_000
    private const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private const val CODE_LENGTH = 8

    fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): ByteArray {
        require(passphrase.length >= 8) { "passphrase must be at least 8 characters" }
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun wrapKeyWithPassphrase(fileKey: ByteArray, passphrase: String): WrappedKeyResult {
        val salt = CryptoEngine.randomBytes(SALT_BYTES)
        val iv = CryptoEngine.generateIv()
        val wrappingKey = deriveKey(passphrase, salt)
        val wrapped = CryptoEngine.encryptAesGcm(fileKey, wrappingKey, iv)
        return WrappedKeyResult(Base64Url.encode(wrapped), salt, iv)
    }

    fun unwrapKeyWithPassphrase(
        wrappedKeyB64: String,
        passphrase: String,
        salt: ByteArray,
        iv: ByteArray,
    ): ByteArray {
        val wrappingKey = deriveKey(passphrase, salt)
        return CryptoEngine.decryptAesGcm(Base64Url.decode(wrappedKeyB64), wrappingKey, iv)
    }

    fun generateAccessCode(): String {
        val bytes = CryptoEngine.randomBytes(CODE_LENGTH)
        val chars = CharArray(CODE_LENGTH) { i ->
            CODE_ALPHABET[(bytes[i].toInt() and 0xff) % CODE_ALPHABET.length]
        }
        return "${String(chars, 0, 4)}-${String(chars, 4, 4)}"
    }

    fun normalizeAccessCode(code: String): String = code.uppercase().replace("-", "").replace(" ", "")

    fun wrapKeyWithAccessCode(fileKey: ByteArray, code: String): WrappedKeyResult =
        wrapKeyWithPassphrase(fileKey, normalizeAccessCode(code))

    fun unwrapKeyWithAccessCode(
        wrappedKeyB64: String,
        code: String,
        salt: ByteArray,
        iv: ByteArray,
    ): ByteArray = unwrapKeyWithPassphrase(wrappedKeyB64, normalizeAccessCode(code), salt, iv)
}
