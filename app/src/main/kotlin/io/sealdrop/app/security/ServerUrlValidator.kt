package io.sealdrop.app.security

import java.net.URI

object ServerUrlValidator {
    private val LOCAL_DEV_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

    fun normalize(raw: String): Result<String> {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Server URL is required."))
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid server URL."))
        val scheme = uri.scheme?.lowercase()
            ?: return Result.failure(IllegalArgumentException("URL must start with https://"))
        val host = uri.host?.lowercase()
            ?: return Result.failure(IllegalArgumentException("Server URL must include a host."))
        if (uri.userInfo != null) {
            return Result.failure(IllegalArgumentException("User info in server URL is not allowed."))
        }
        val path = uri.rawPath.orEmpty()
        if (path.isNotEmpty() && path != "/") {
            return Result.failure(IllegalArgumentException("Use only the server origin (no path)."))
        }
        if (uri.rawQuery != null || uri.rawFragment != null) {
            return Result.failure(IllegalArgumentException("Server URL must not contain query or fragment."))
        }
        if (scheme == "http" && host !in LOCAL_DEV_HOSTS) {
            return Result.failure(IllegalArgumentException("Remote servers must use https://"))
        }
        if (scheme != "https" && scheme != "http") {
            return Result.failure(IllegalArgumentException("Only https:// (or local dev http://) is allowed."))
        }
        if (uri.port != -1 && uri.port !in 1..65535) {
            return Result.failure(IllegalArgumentException("Invalid port in server URL."))
        }
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        return Result.success("$scheme://$host$portPart")
    }
}
