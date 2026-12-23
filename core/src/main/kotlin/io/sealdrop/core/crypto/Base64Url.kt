package io.sealdrop.core.crypto

import java.util.Base64

object Base64Url {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val VALID_REGEX = Regex("^[A-Za-z0-9_-]+$")
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun encode(bytes: ByteArray): String = encoder.encodeToString(bytes)

    fun decode(value: String): ByteArray {
        require(value.isNotEmpty() && VALID_REGEX.matches(value)) { "invalid base64url" }
        return decoder.decode(value)
    }

    fun isCanonicalForBytes(value: String, byteLength: Int): Boolean {
        val expectedLength = (byteLength * 4 + 2) / 3
        if (value.length != expectedLength || !VALID_REGEX.matches(value)) return false
        val remainder = byteLength % 3
        if (remainder == 0) return true
        val last = ALPHABET.indexOf(value.last())
        if (last < 0) return false
        return if (remainder == 1) (last and 0x0f) == 0 else (last and 0x03) == 0
    }

    fun decodeExact(value: String, expectedBytes: Int, label: String): ByteArray {
        require(isCanonicalForBytes(value, expectedBytes)) { "invalid $label: expected $expectedBytes canonical base64url bytes" }
        val bytes = decode(value)
        require(bytes.size == expectedBytes) { "invalid $label: expected $expectedBytes bytes" }
        return bytes
    }
}
