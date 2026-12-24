package io.sealdrop.core.crypto

import java.net.URI

sealed class SealDropLink {
    data class Send(
        val origin: String,
        val fileId: String,
        val rawKey: ByteArray?,
        val wrappedKey: String? = null,
        val salt: ByteArray? = null,
        val iv: ByteArray? = null,
        val isAccessCode: Boolean = false,
    ) : SealDropLink()

    data class Delete(
        val origin: String,
        val fileId: String,
        val deleteToken: String,
    ) : SealDropLink()

    data class ReceiveDrop(
        val origin: String,
        val dropId: String,
    ) : SealDropLink()

    data class Owner(
        val origin: String,
        val dropId: String,
        val privateKeyFragment: String,
    ) : SealDropLink()
}

object SealDropLinks {
    private val HEX_ID = Regex("^[a-f0-9]{16,64}$", RegexOption.IGNORE_CASE)
    private val SAFE_TOKEN = Regex("^[A-Za-z0-9._~-]+$")
    private val LOCAL_DEV_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")
    private val KEY_PARAM = Regex("[#&]key=([^&]+)")
    private val AC_PARAM = Regex("[#&]ac=1(&|$)")
    private val DELETE_TOKEN_PARAM = Regex("[#&]token=([^&]+)")
    private val PRIVATE_KEY_PARAM = Regex("[#&]privateKey=([^&]+)")

    fun buildSendLink(fileId: String, rawKey: ByteArray, origin: String = "https://sealdrop.io"): String =
        "${origin.trimEnd('/')}/s/$fileId#key=${Base64Url.encode(rawKey)}"

    fun buildPassphraseLink(fileId: String, wrapped: WrappedKeyResult, origin: String = "https://sealdrop.io"): String =
        "${origin.trimEnd('/')}/s/$fileId#key=${wrapped.wrappedKey}:${Base64Url.encode(wrapped.salt)}:${Base64Url.encode(wrapped.iv)}"

    fun buildAccessCodeLink(fileId: String, wrapped: WrappedKeyResult, origin: String = "https://sealdrop.io"): String =
        "${buildPassphraseLink(fileId, wrapped, origin)}&ac=1"

    fun buildDeleteLink(fileId: String, deleteToken: String, origin: String = "https://sealdrop.io"): String =
        "${origin.trimEnd('/')}/s/$fileId/delete#token=$deleteToken"

    fun buildDropLink(dropId: String, origin: String = "https://sealdrop.io"): String =
        "${origin.trimEnd('/')}/r/$dropId"

    fun buildOwnerLink(dropId: String, privateKeyFragment: String, origin: String = "https://sealdrop.io"): String =
        "${origin.trimEnd('/')}/r/$dropId/owner#privateKey=$privateKeyFragment"

    fun parse(input: String): SealDropLink? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host ?: return null
        if (scheme == "http" && host.lowercase() !in LOCAL_DEV_HOSTS) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        val origin = "$scheme://$host$portPart"
        val segments = (uri.rawPath ?: "").trim('/').split('/').filter { it.isNotEmpty() }
        val hash = uri.rawFragment?.let { "#$it" } ?: ""

        // /s/<fileId>/delete#token=...
        if (segments.size == 3 && segments[0] == "s" && segments[2] == "delete") {
            val fileId = segments[1]
            if (!HEX_ID.matches(fileId)) return null
            val token = DELETE_TOKEN_PARAM.find(hash)?.groupValues?.get(1) ?: return null
            if (!SAFE_TOKEN.matches(token)) return null
            return SealDropLink.Delete(origin, fileId, token)
        }

        // /s/<fileId>#key=...
        if (segments.size == 2 && segments[0] == "s") {
            val fileId = segments[1]
            if (!HEX_ID.matches(fileId)) return null
            val keyVal = KEY_PARAM.find(hash)?.groupValues?.get(1) ?: return null
            val parts = keyVal.split(":")
            if (parts.size == 3) {
                val salt = runCatching { Base64Url.decode(parts[1]) }.getOrNull() ?: return null
                val iv = runCatching { Base64Url.decode(parts[2]) }.getOrNull() ?: return null
                return SealDropLink.Send(
                    origin = origin,
                    fileId = fileId,
                    rawKey = null,
                    wrappedKey = parts[0],
                    salt = salt,
                    iv = iv,
                    isAccessCode = AC_PARAM.containsMatchIn(hash),
                )
            }
            val rawKey = runCatching { Base64Url.decode(keyVal) }.getOrNull() ?: return null
            if (rawKey.size != CryptoEngine.KEY_BYTES) return null
            return SealDropLink.Send(origin, fileId, rawKey)
        }

        // /r/<dropId>/owner#privateKey=...
        if (segments.size == 3 && segments[0] == "r" && segments[2] == "owner") {
            val dropId = segments[1]
            if (!HEX_ID.matches(dropId)) return null
            val privFrag = PRIVATE_KEY_PARAM.find(hash)?.groupValues?.get(1) ?: return null
            return SealDropLink.Owner(origin, dropId, privFrag)
        }

        // /r/<dropId>
        if (segments.size == 2 && segments[0] == "r") {
            val dropId = segments[1]
            if (!HEX_ID.matches(dropId)) return null
            return SealDropLink.ReceiveDrop(origin, dropId)
        }

        return null
    }
}
