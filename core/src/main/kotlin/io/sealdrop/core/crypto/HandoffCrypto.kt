package io.sealdrop.core.crypto

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class HandoffCode(val handoffId: String, val secret: String) {
    val displayCode: String get() = HandoffCrypto.formatHandoffCode(handoffId, secret)
}

data class HandoffEncryptResult(
    val handoffId: String,
    val secret: String,
    val displayCode: String,
    val encryptedPayload: String,
    val payloadIv: String,
    val kdfSalt: String,
    val kdfIterations: Int,
)

object HandoffCrypto {
    const val HANDOFF_KDF_ITERATIONS = 100_000
    private const val ID_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private const val ID_LENGTH = 6
    private const val SECRET_DIGITS = 9
    private const val SALT_BYTES = 16

    fun generateHandoffId(): String {
        val bytes = CryptoEngine.randomBytes(ID_LENGTH)
        return String(CharArray(ID_LENGTH) { i -> ID_ALPHABET[(bytes[i].toInt() and 0xff) % ID_ALPHABET.length] })
    }

    private fun generateSecret(): String {
        val bytes = CryptoEngine.randomBytes(SECRET_DIGITS)
        return String(CharArray(SECRET_DIGITS) { i -> ('0' + ((bytes[i].toInt() and 0xff) % 10)) })
    }

    fun formatHandoffCode(handoffId: String, secret: String): String =
        "$handoffId ${secret.substring(0, 3)} ${secret.substring(3, 6)} ${secret.substring(6, 9)}"

    fun parseHandoffCode(code: String): HandoffCode? {
        val stripped = code.replace(Regex("[\\s-]"), "").uppercase()
        if (stripped.length != ID_LENGTH + SECRET_DIGITS) return null
        val id = stripped.substring(0, ID_LENGTH)
        val secret = stripped.substring(ID_LENGTH)
        if (!id.all { it in ID_ALPHABET }) return null
        if (!secret.all { it.isDigit() }) return null
        return HandoffCode(id, secret)
    }

    private fun deriveHandoffKey(secret: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, iterations, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun encryptHandoffUrl(fullUrl: String): HandoffEncryptResult {
        val handoffId = generateHandoffId()
        val secret = generateSecret()
        val salt = CryptoEngine.randomBytes(SALT_BYTES)
        val iv = CryptoEngine.generateIv()
        val key = deriveHandoffKey(secret, salt, HANDOFF_KDF_ITERATIONS)
        val ct = CryptoEngine.encryptAesGcm(fullUrl.toByteArray(Charsets.UTF_8), key, iv)
        return HandoffEncryptResult(
            handoffId = handoffId,
            secret = secret,
            displayCode = formatHandoffCode(handoffId, secret),
            encryptedPayload = Base64Url.encode(ct),
            payloadIv = Base64Url.encode(iv),
            kdfSalt = Base64Url.encode(salt),
            kdfIterations = HANDOFF_KDF_ITERATIONS,
        )
    }

    fun decryptHandoffUrl(
        secret: String,
        encryptedPayload: String,
        payloadIv: String,
        kdfSalt: String,
        kdfIterations: Int,
    ): String {
        require(kdfIterations == HANDOFF_KDF_ITERATIONS) {
            "Unsupported handoff KDF iteration count."
        }
        val salt = Base64Url.decode(kdfSalt)
        val iv = Base64Url.decode(payloadIv)
        val ct = Base64Url.decode(encryptedPayload)
        val key = deriveHandoffKey(secret, salt, HANDOFF_KDF_ITERATIONS)
        return CryptoEngine.decryptAesGcm(ct, key, iv).toString(Charsets.UTF_8)
    }
}
