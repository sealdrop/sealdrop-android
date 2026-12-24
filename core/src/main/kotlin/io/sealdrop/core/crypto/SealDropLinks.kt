package io.sealdrop.core.crypto

import java.net.URI
import java.security.MessageDigest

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

    data class InboxUpload(
        val origin: String,
        val inboxId: String,
        val fingerprint: String? = null,
    ) : SealDropLink()

    data class InboxDomain(
        val origin: String,
        val domain: String,
    ) : SealDropLink()

    data class InboxOwner(
        val origin: String,
        val inboxId: String,
        val secretKeyFragment: String,
        val ownerToken: String,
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
    private val FINGERPRINT_PARAM = Regex("[#&]fp=([^&]+)")
    private val SK_PARAM = Regex("[#&]sk=([^&]+)")
    private val OT_PARAM = Regex("[#&]ot=([^&]+)")
    private val INBOX_HEX_ID = Regex("^[a-f0-9]{32}$", RegexOption.IGNORE_CASE)
    private val DOMAIN_PATTERN = Regex("^(?=.{4,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")
    private val IPV4_PATTERN = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")
    private val BLOCKED_SUFFIXES = listOf(".local", ".internal", ".arpa", ".localhost", ".invalid", ".test")

    fun normalizeInboxDomain(raw: String): String? {
        var domain = raw.trim()
        if (domain.startsWith("@")) domain = domain.substring(1)
        while (domain.endsWith(".")) domain = domain.dropLast(1)
        domain = domain.lowercase()
        if (domain.isEmpty() || domain == "localhost" || domain.contains(":")) return null
        if (IPV4_PATTERN.matches(domain)) return null
        if (BLOCKED_SUFFIXES.any { domain.endsWith(it) }) return null
        return if (DOMAIN_PATTERN.matches(domain)) domain else null
    }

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

    fun generateInboxOwnerToken(): String = Base64Url.encode(CryptoEngine.randomBytes(32))

    fun hashInboxOwnerToken(ownerToken: String): String =
        Base64Url.encode(MessageDigest.getInstance("SHA-256").digest(ownerToken.toByteArray(Charsets.UTF_8)))

    fun computePublicKeyFingerprint(publicKeyBase64Url: String): String {
        val raw = Base64Url.decode(publicKeyBase64Url)
        require(raw.isNotEmpty()) { "public key is empty" }
        return Base64Url.encode(MessageDigest.getInstance("SHA-256").digest(raw))
    }

    fun buildInboxLink(
        inboxId: String,
        fingerprint: String? = null,
        origin: String = "https://sealdrop.io",
    ): String {
        val base = "${origin.trimEnd('/')}/to/$inboxId"
        return if (!fingerprint.isNullOrBlank()) "$base#fp=$fingerprint" else base
    }

    fun buildInboxOwnerLink(
        inboxId: String,
        secretKeyFragment: String,
        ownerToken: String,
        origin: String = "https://sealdrop.io",
    ): String = "${origin.trimEnd('/')}/to/$inboxId/owner#sk=$secretKeyFragment&ot=$ownerToken"

    fun parse(input: String): SealDropLink? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("@")) {
            val domain = normalizeInboxDomain(trimmed) ?: return null
            return SealDropLink.InboxDomain("https://sealdrop.io", domain)
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme == "sealdrop") {
            val host = uri.host?.lowercase() ?: return null
            if (host == "to") {
                val segs = (uri.rawPath ?: "").trim('/').split('/').filter { it.isNotEmpty() }
                val first = segs.firstOrNull() ?: return null
                if (segs.size == 1 && (first.startsWith("@") || first.contains("."))) {
                    val domain = normalizeInboxDomain(first) ?: return null
                    return SealDropLink.InboxDomain("https://sealdrop.io", domain)
                }
            }
            return null
        }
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

        // /to/<inboxId>/owner#sk=...&ot=...
        if (segments.size == 3 && segments[0] == "to" && segments[2] == "owner") {
            val inboxId = segments[1]
            if (!INBOX_HEX_ID.matches(inboxId)) return null
            val sk = SK_PARAM.find(hash)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() } ?: return null
            val ot = OT_PARAM.find(hash)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() } ?: return null
            return SealDropLink.InboxOwner(origin, inboxId.lowercase(), sk, ot)
        }

        // /to/<inboxId>[#fp=...] or /to/@<domain>
        if (segments.size == 2 && segments[0] == "to") {
            val target = segments[1]
            if (target.startsWith("@") || target.contains(".")) {
                val domain = normalizeInboxDomain(target) ?: return null
                return SealDropLink.InboxDomain(origin, domain)
            }
            if (!INBOX_HEX_ID.matches(target)) return null
            val fp = FINGERPRINT_PARAM.find(hash)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }
            return SealDropLink.InboxUpload(origin, target.lowercase(), fp)
        }

        return null
    }
}
