package io.sealdrop.core.api

import io.sealdrop.core.crypto.Base64Url
import io.sealdrop.core.crypto.CryptoEngine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class SealDropClient(
    baseUrl: String = DEFAULT_BASE_URL,
    private val http: OkHttpClient = defaultHttpClient(),
) {
    private val origin = baseUrl.trimEnd('/')
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun getCliConfig(plusToken: String? = null): CliConfigResponse {
        val req = Request.Builder()
            .url("$origin/api/cli/config")
            .applyPlusHeader(plusToken)
            .get()
            .build()
        return executeJson(req)
    }

    fun getPlusStatus(plusToken: String): PlusStatusResponse {
        val req = Request.Builder()
            .url("$origin/api/plus/status")
            .header(HEADER_PLUS_TOKEN, plusToken.trim())
            .get()
            .build()
        return executeJson(req)
    }

    fun buildBrowserAuthUrl(
        config: CliConfigResponse,
        requestNonce: String,
        deviceSecret: String,
        sizeBytes: Long,
        expiryPreset: String,
        plusToken: String? = null,
    ): String {
        val secretProof = Base64Url.encode(
            MessageDigest.getInstance("SHA-256").digest(deviceSecret.toByteArray(Charsets.UTF_8)),
        )
        val encoded = listOf(
            "request_nonce" to requestNonce,
            "secret_proof" to secretProof,
            "size_bytes" to sizeBytes.toString(),
            "expiry_preset" to expiryPreset,
        ).joinToString("&") { (k, v) -> "$k=${urlEncode(v)}" }
        val base = "${config.verificationUrl}?$encoded"
        val freeLimit = config.freeMaxFileSizeBytes ?: 2L * 1024 * 1024 * 1024
        val needsPlus = expiryPreset != "p2p" && expiryPreset != "receive" &&
            !plusToken.isNullOrBlank() && sizeBytes > freeLimit
        return if (needsPlus) "$base#plus=${urlEncode(requireNotNull(plusToken).trim())}" else base
    }

    fun newAuthNonce(): Pair<String, String> =
        Base64Url.encode(CryptoEngine.randomBytes(32)) to Base64Url.encode(CryptoEngine.randomBytes(32))

    fun pollAuthStatus(requestNonce: String, deviceSecret: String): AuthStatusResponse {
        val url = "$origin/api/cli/upload-authorizations/status?request_nonce=${urlEncode(requestNonce)}"
        val req = Request.Builder()
            .url(url)
            .header(HEADER_DEVICE_SECRET, deviceSecret)
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 202 || resp.isSuccessful) {
                return json.decodeFromString(resp.body.string())
            }
            throw toApiException(resp)
        }
    }

    fun initSend(
        body: SendInitRequest,
        authGrant: BrowserAuthGrant? = null,
        plusToken: String? = null,
    ): SendInitResponse {
        val req = Request.Builder()
            .url("$origin/api/send/init")
            .applyGrantHeaders(authGrant)
            .applyPlusHeader(plusToken)
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun uploadSendPart(fileId: String, partIndex: Int, partFile: File) {
        val req = Request.Builder()
            .url("$origin/api/send/$fileId/part/$partIndex")
            .put(partFile.asRequestBody(OCTET_MEDIA))
            .build()
        executeEmpty(req)
    }

    fun getSendUploadStatus(fileId: String): UploadStatusResponse {
        val req = Request.Builder()
            .url("$origin/api/send/$fileId/upload-status")
            .get()
            .build()
        return executeJson(req)
    }

    fun completeSend(fileId: String) {
        val req = Request.Builder()
            .url("$origin/api/send/$fileId/complete")
            .put(EMPTY_BODY)
            .build()
        executeEmpty(req)
    }

    fun getSendMetadata(fileId: String): SendMetadataResponse {
        val req = Request.Builder()
            .url("$origin/api/send/$fileId/metadata")
            .get()
            .build()
        return executeJson(req)
    }

    fun <T> downloadSendBlob(fileId: String, consumer: (InputStream) -> T): T {
        val req = Request.Builder()
            .url("$origin/api/send/$fileId/blob")
            .get()
            .build()
        return executeStream(req, consumer)
    }

    fun getSendStatus(fileId: String, deleteToken: String): SendStatusResponse {
        val req = Request.Builder()
            .url("$origin/api/send/$fileId/status")
            .header(HEADER_DELETE_TOKEN, deleteToken)
            .get()
            .build()
        return executeJson(req)
    }

    fun deleteSend(fileId: String, deleteToken: String) {
        val req = Request.Builder()
            .url("$origin/api/send/$fileId")
            .header(HEADER_DELETE_TOKEN, deleteToken)
            .delete()
            .build()
        executeEmpty(req)
    }

    fun initReceive(
        body: ReceiveInitRequest,
        authGrant: BrowserAuthGrant? = null,
        plusToken: String? = null,
    ): ReceiveInitResponse {
        val req = Request.Builder()
            .url("$origin/api/receive/init")
            .applyGrantHeaders(authGrant)
            .applyPlusHeader(plusToken)
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun getReceiveSession(dropId: String): ReceiveSessionResponse {
        val req = Request.Builder()
            .url("$origin/api/receive/$dropId")
            .get()
            .build()
        return executeJson(req)
    }

    fun initReceiveFile(
        dropId: String,
        body: ReceiveFileInitRequest,
        plusToken: String? = null,
    ): ReceiveFileInitResponse {
        val req = Request.Builder()
            .url("$origin/api/receive/$dropId/files/init")
            .applyPlusHeader(plusToken)
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun uploadReceivePart(dropId: String, receivedFileId: String, partIndex: Int, partFile: File) {
        val req = Request.Builder()
            .url("$origin/api/receive/$dropId/files/$receivedFileId/part/$partIndex")
            .put(partFile.asRequestBody(OCTET_MEDIA))
            .build()
        executeEmpty(req)
    }

    fun completeReceiveFile(dropId: String, receivedFileId: String) {
        val req = Request.Builder()
            .url("$origin/api/receive/$dropId/files/$receivedFileId/complete")
            .put(EMPTY_BODY)
            .build()
        executeEmpty(req)
    }

    fun getOwnerFiles(dropId: String): OwnerFilesResponse {
        val req = Request.Builder()
            .url("$origin/api/receive/$dropId/owner/files")
            .get()
            .build()
        return executeJson(req)
    }

    fun <T> downloadOwnerFileBlob(dropId: String, receivedFileId: String, consumer: (InputStream) -> T): T {
        val req = Request.Builder()
            .url("$origin/api/receive/$dropId/owner/files/$receivedFileId/blob")
            .get()
            .build()
        return executeStream(req, consumer)
    }

    fun createOpenLink(body: CreateOpenLinkRequest): CreateOpenLinkResponse {
        val req = Request.Builder()
            .url("$origin/api/open-links")
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun getOpenLink(handoffId: String): OpenLinkResponse {
        val req = Request.Builder()
            .url("$origin/api/open-links/$handoffId")
            .get()
            .build()
        return executeJson(req)
    }

    fun consumeOpenLink(handoffId: String) {
        val req = Request.Builder()
            .url("$origin/api/open-links/$handoffId/consume")
            .post(EMPTY_BODY)
            .build()
        executeEmpty(req)
    }

    private inline fun <reified T> executeJson(req: Request): T {
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw toApiException(resp)
            return json.decodeFromString(resp.body.string())
        }
    }

    private fun executeEmpty(req: Request) {
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw toApiException(resp)
        }
    }

    private fun <T> executeStream(req: Request, consumer: (InputStream) -> T): T {
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw toApiException(resp)
            return resp.body.byteStream().use(consumer)
        }
    }

    private fun toApiException(resp: Response): SealDropApiException {
        val retryAfter = resp.header("Retry-After")?.trim()?.toLongOrNull()
        val rawBody = runCatching { resp.body.string() }.getOrDefault("")
        val parsedError = runCatching { json.decodeFromString<ErrorBody>(rawBody).error }.getOrNull()
        return SealDropApiException(
            statusCode = resp.code,
            errorCode = parsedError,
            retryAfterSeconds = retryAfter,
            message = parsedError ?: "HTTP ${resp.code}",
        )
    }

    private fun Request.Builder.applyGrantHeaders(grant: BrowserAuthGrant?): Request.Builder = apply {
        if (grant != null) {
            header(HEADER_UPLOAD_GRANT, grant.grantId)
            header(HEADER_DEVICE_SECRET, grant.deviceSecret)
        }
    }

    private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun Request.Builder.applyPlusHeader(plusToken: String?): Request.Builder = apply {
        if (!plusToken.isNullOrBlank()) {
            header(HEADER_PLUS_TOKEN, plusToken.trim())
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://sealdrop.io"
        const val HEADER_DELETE_TOKEN = "X-Delete-Token"
        const val HEADER_UPLOAD_GRANT = "X-CLI-Upload-Grant"
        const val HEADER_DEVICE_SECRET = "X-CLI-Device-Secret"
        const val HEADER_PLUS_TOKEN = "X-SealDrop-Plus-Token"

        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val OCTET_MEDIA = "application/octet-stream".toMediaType()
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
