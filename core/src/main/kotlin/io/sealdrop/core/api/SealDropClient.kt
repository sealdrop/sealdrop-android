package io.sealdrop.core.api

import io.sealdrop.core.crypto.Base64Url
import io.sealdrop.core.crypto.CryptoEngine
import io.sealdrop.core.crypto.P2PCrypto
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class SealDropClient(
    baseUrl: String = DEFAULT_BASE_URL,
    private val http: OkHttpClient = defaultHttpClient(),
) {
    private val origin = baseUrl.trimEnd('/')
    private val originUrl: HttpUrl = origin.toHttpUrl()
    private val activeCalls: MutableSet<Call> =
        Collections.newSetFromMap(ConcurrentHashMap<Call, Boolean>())
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun cancelAll() {
        val snapshot = activeCalls.toList()
        activeCalls.clear()
        snapshot.forEach { call -> runCatching { call.cancel() }.getOrNull() }
    }

    private fun apiUrl(vararg segments: String): HttpUrl =
        originUrl.newBuilder().apply {
            segments.forEach { addPathSegment(it) }
        }.build()

    private fun validateHeaderValue(value: String, label: String): String {
        val trimmed = value.trim()
        require(trimmed.isNotEmpty()) { "$label is empty." }
        require(trimmed.none { it.code < 0x20 || it.code >= 0x7f }) {
            "$label contains invalid characters."
        }
        return trimmed
    }

    fun getCliConfig(plusToken: String? = null): CliConfigResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "cli", "config"))
            .applyPlusHeader(plusToken)
            .get()
            .build()
        return executeJson(req)
    }

    fun getPlusStatus(plusToken: String): PlusStatusResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "plus", "status"))
            .header(HEADER_PLUS_TOKEN, validateHeaderValue(plusToken, "Plus token"))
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
        val parsedVerifyUrl = config.verificationUrl.trim().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Server returned an untrusted verification URL.")
        val sameScheme = parsedVerifyUrl.scheme == originUrl.scheme
        val sameHost = parsedVerifyUrl.host.equals(originUrl.host, ignoreCase = true)
        val samePort = parsedVerifyUrl.port == originUrl.port
        val allowedScheme = parsedVerifyUrl.scheme == "https" ||
            (parsedVerifyUrl.scheme == "http" && originUrl.scheme == "http")
        if (!allowedScheme || !sameScheme || !sameHost || !samePort) {
            throw IllegalArgumentException("Server returned an untrusted verification URL.")
        }

        val secretProof = Base64Url.encode(
            MessageDigest.getInstance("SHA-256").digest(deviceSecret.toByteArray(Charsets.UTF_8)),
        )
        val encoded = listOf(
            "request_nonce" to requestNonce,
            "secret_proof" to secretProof,
            "size_bytes" to sizeBytes.toString(),
            "expiry_preset" to expiryPreset,
        ).joinToString("&") { (k, v) -> "$k=${urlEncode(v)}" }
        val base = "${parsedVerifyUrl.toString().substringBefore('#').substringBefore('?')}?$encoded"
        val freeLimit = config.freeMaxFileSizeBytes ?: 2L * 1024 * 1024 * 1024
        val needsPlus = expiryPreset != "p2p" && expiryPreset != "receive" &&
            !plusToken.isNullOrBlank() && sizeBytes > freeLimit
        return if (needsPlus) {
            val cleanToken = validateHeaderValue(requireNotNull(plusToken), "Plus token")
            "$base#plus=${urlEncode(cleanToken)}"
        } else {
            base
        }
    }

    fun newAuthNonce(): Pair<String, String> =
        Base64Url.encode(CryptoEngine.randomBytes(32)) to Base64Url.encode(CryptoEngine.randomBytes(32))

    fun pollAuthStatus(requestNonce: String, deviceSecret: String): AuthStatusResponse {
        val url = apiUrl("api", "cli", "upload-authorizations", "status")
            .newBuilder()
            .addQueryParameter("request_nonce", requestNonce)
            .build()
        val req = Request.Builder()
            .url(url)
            .header(HEADER_DEVICE_SECRET, validateHeaderValue(deviceSecret, "Device secret"))
            .get()
            .build()
        return executeTracked(req) { resp ->
            if (resp.code == 202 || resp.isSuccessful) {
                json.decodeFromString(resp.body.string())
            } else {
                throw toApiException(resp)
            }
        }
    }

    fun initSend(
        body: SendInitRequest,
        authGrant: BrowserAuthGrant? = null,
        plusToken: String? = null,
    ): SendInitResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "send", "init"))
            .applyGrantHeaders(authGrant)
            .applyPlusHeader(plusToken)
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun uploadSendPart(fileId: String, partIndex: Int, partFile: File) {
        val req = Request.Builder()
            .url(apiUrl("api", "send", fileId, "part", partIndex.toString()))
            .put(partFile.asRequestBody(OCTET_MEDIA))
            .build()
        executeEmpty(req)
    }

    fun getSendUploadStatus(fileId: String): UploadStatusResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "send", fileId, "upload-status"))
            .get()
            .build()
        return executeJson(req)
    }

    fun completeSend(fileId: String) {
        val req = Request.Builder()
            .url(apiUrl("api", "send", fileId, "complete"))
            .put(EMPTY_BODY)
            .build()
        executeEmpty(req)
    }

    fun getSendMetadata(fileId: String): SendMetadataResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "send", fileId, "metadata"))
            .get()
            .build()
        return executeJson(req)
    }

    fun <T> downloadSendBlob(fileId: String, consumer: (InputStream) -> T): T {
        val req = Request.Builder()
            .url(apiUrl("api", "send", fileId, "blob"))
            .get()
            .build()
        return executeStream(req, consumer)
    }

    fun getSendStatus(fileId: String, deleteToken: String): SendStatusResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "send", fileId, "status"))
            .header(HEADER_DELETE_TOKEN, validateHeaderValue(deleteToken, "Delete token"))
            .get()
            .build()
        return executeJson(req)
    }

    fun deleteSend(fileId: String, deleteToken: String) {
        val req = Request.Builder()
            .url(apiUrl("api", "send", fileId))
            .header(HEADER_DELETE_TOKEN, validateHeaderValue(deleteToken, "Delete token"))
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
            .url(apiUrl("api", "receive", "init"))
            .applyGrantHeaders(authGrant)
            .applyPlusHeader(plusToken)
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun getReceiveSession(dropId: String): ReceiveSessionResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "receive", dropId))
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
            .url(apiUrl("api", "receive", dropId, "files", "init"))
            .applyPlusHeader(plusToken)
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun uploadReceivePart(dropId: String, receivedFileId: String, partIndex: Int, partFile: File) {
        val req = Request.Builder()
            .url(apiUrl("api", "receive", dropId, "files", receivedFileId, "part", partIndex.toString()))
            .put(partFile.asRequestBody(OCTET_MEDIA))
            .build()
        executeEmpty(req)
    }

    fun completeReceiveFile(dropId: String, receivedFileId: String) {
        val req = Request.Builder()
            .url(apiUrl("api", "receive", dropId, "files", receivedFileId, "complete"))
            .put(EMPTY_BODY)
            .build()
        executeEmpty(req)
    }

    fun getOwnerFiles(dropId: String): OwnerFilesResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "receive", dropId, "owner", "files"))
            .get()
            .build()
        return executeJson(req)
    }

    fun <T> downloadOwnerFileBlob(dropId: String, receivedFileId: String, consumer: (InputStream) -> T): T {
        val req = Request.Builder()
            .url(apiUrl("api", "receive", dropId, "owner", "files", receivedFileId, "blob"))
            .get()
            .build()
        return executeStream(req, consumer)
    }

    fun createOpenLink(body: CreateOpenLinkRequest): CreateOpenLinkResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "open-links"))
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun getOpenLink(handoffId: String): OpenLinkResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "open-links", handoffId))
            .get()
            .build()
        return executeJson(req)
    }

    fun consumeOpenLink(handoffId: String) {
        val req = Request.Builder()
            .url(apiUrl("api", "open-links", handoffId, "consume"))
            .post(EMPTY_BODY)
            .build()
        executeEmpty(req)
    }

    // ─── Personal Sealed Inbox ───────────────────────────────────────────────

    fun createInbox(
        body: InboxCreateRequest,
        authGrant: BrowserAuthGrant? = null,
        plusToken: String? = null,
    ): InboxCreateResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", "create"))
            .applyGrantHeaders(authGrant)
            .applyPlusHeader(plusToken)
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun getInboxPublicInfo(inboxId: String): InboxPublicInfoResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId))
            .get()
            .build()
        return executeJson(req)
    }

    fun initInboxFile(
        inboxId: String,
        body: InboxFileInitRequest,
        pin: String? = null,
        authGrant: BrowserAuthGrant? = null,
        plusToken: String? = null,
    ): InboxFileInitResponse {
        val builder = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId, "files", "init"))
            .applyGrantHeaders(authGrant)
            .applyPlusHeader(plusToken)
        if (!pin.isNullOrBlank()) {
            builder.header(HEADER_INBOX_PIN, validateHeaderValue(pin, "Inbox PIN"))
        }
        return executeJson(builder.post(json.encodeToString(body).toRequestBody(JSON_MEDIA)).build())
    }

    fun uploadInboxPart(inboxId: String, fileId: String, partIndex: Int, partFile: File) {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId, "files", fileId, "part", partIndex.toString()))
            .put(partFile.asRequestBody(OCTET_MEDIA))
            .build()
        executeEmpty(req)
    }

    fun getInboxUploadStatus(inboxId: String, fileId: String): UploadStatusResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId, "files", fileId, "upload-status"))
            .get()
            .build()
        return executeJson(req)
    }

    fun completeInboxFile(inboxId: String, fileId: String) {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId, "files", fileId, "complete"))
            .put(EMPTY_BODY)
            .build()
        executeEmpty(req)
    }

    fun resolveDomainInbox(domain: String): InboxDomainResolveResponse {
        val url = apiUrl("api", "inbox", "resolve-domain").newBuilder()
            .addQueryParameter("domain", domain)
            .build()
        val req = Request.Builder().url(url).get().build()
        return executeJson(req)
    }

    fun getInboxOwnerSummary(inboxId: String, ownerToken: String): InboxOwnerSummaryResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId, "owner", "summary"))
            .header(HEADER_INBOX_OWNER_TOKEN, validateHeaderValue(ownerToken, "Inbox owner token"))
            .get()
            .build()
        return executeJson(req)
    }

    fun getInboxOwnerFiles(inboxId: String, ownerToken: String): InboxOwnerFilesResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId, "owner", "files"))
            .header(HEADER_INBOX_OWNER_TOKEN, validateHeaderValue(ownerToken, "Inbox owner token"))
            .get()
            .build()
        return executeJson(req)
    }

    fun <T> downloadInboxOwnerBlob(
        inboxId: String,
        fileId: String,
        ownerToken: String,
        consumer: (InputStream) -> T,
    ): T {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId, "owner", "files", fileId, "blob"))
            .header(HEADER_INBOX_OWNER_TOKEN, validateHeaderValue(ownerToken, "Inbox owner token"))
            .get()
            .build()
        return executeStream(req, consumer)
    }

    fun deleteInboxOwnerFile(inboxId: String, fileId: String, ownerToken: String) {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId, "owner", "files", fileId))
            .header(HEADER_INBOX_OWNER_TOKEN, validateHeaderValue(ownerToken, "Inbox owner token"))
            .delete()
            .build()
        executeEmpty(req)
    }

    fun patchInbox(
        inboxId: String,
        ownerToken: String,
        displayName: String? = null,
        isPaused: Boolean? = null,
        clearPin: Boolean = false,
        newPin: String? = null,
    ): InboxPatchResponse {
        // Use buildJsonObject so clearPin emits explicit "upload_pin": null despite explicitNulls = false.
        val payload = buildJsonObject {
            if (displayName != null) put("display_name", displayName)
            if (isPaused != null) put("is_paused", isPaused)
            when {
                clearPin -> put("upload_pin", JsonNull)
                newPin != null -> put("upload_pin", newPin)
            }
        }
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId))
            .header(HEADER_INBOX_OWNER_TOKEN, validateHeaderValue(ownerToken, "Inbox owner token"))
            .patch(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun burnInbox(inboxId: String, ownerToken: String) {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId))
            .header(HEADER_INBOX_OWNER_TOKEN, validateHeaderValue(ownerToken, "Inbox owner token"))
            .delete()
            .build()
        executeEmpty(req)
    }

    // ─── Two-Way Device Pairing ──────────────────────────────────────────────

    fun createPairSession(body: PairCreateRequest): PairCreateResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", "pair"))
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun getPairSession(pairId: String): PairSessionResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", "pair", pairId.trim().lowercase()))
            .get()
            .build()
        return executeJson(req)
    }

    fun completePairSession(pairId: String, body: PairCompleteRequest): PairCompleteResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", "pair", pairId.trim().lowercase(), "complete"))
            .post(json.encodeToString(body).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun getPairSessionStatus(pairId: String, hostToken: String): PairStatusResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", "pair", pairId.trim().lowercase(), "status"))
            .header(HEADER_PAIR_HOST_TOKEN, validateHeaderValue(hostToken, "Pair host token"))
            .get()
            .build()
        return executeJson(req)
    }

    // ─── Zero-Knowledge P2P Knock ────────────────────────────────────────────

    fun sendInboxKnock(
        inboxId: String,
        body: InboxKnockRequest,
        pin: String? = null,
        authGrant: BrowserAuthGrant? = null,
        plusToken: String? = null,
    ): InboxKnockResponse {
        val builder = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId.trim().lowercase(), "knock"))
            .applyGrantHeaders(authGrant)
            .applyPlusHeader(plusToken)
        if (!pin.isNullOrBlank()) {
            builder.header(HEADER_INBOX_PIN, validateHeaderValue(pin, "Inbox PIN"))
        }
        return executeJson(builder.post(json.encodeToString(body).toRequestBody(JSON_MEDIA)).build())
    }

    fun getInboxOwnerKnocks(inboxId: String, ownerToken: String): InboxOwnerKnocksResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId.trim().lowercase(), "owner", "knocks"))
            .header(HEADER_INBOX_OWNER_TOKEN, validateHeaderValue(ownerToken, "Inbox owner token"))
            .get()
            .build()
        return executeJson(req)
    }

    fun deleteInboxKnock(inboxId: String, knockId: String, ownerToken: String): OkResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "inbox", inboxId.trim().lowercase(), "owner", "knocks", knockId.trim()))
            .header(HEADER_INBOX_OWNER_TOKEN, validateHeaderValue(ownerToken, "Inbox owner token"))
            .delete()
            .build()
        return executeJson(req)
    }

    // ─── Direct P2P (WebRTC Signaling) ───────────────────────────────────────

    fun createP2PRoom(
        request: P2PRoomCreateRequest,
        grant: BrowserAuthGrant? = null,
        plusToken: String? = null,
    ): P2PRoomCreateResponse {
        val req = Request.Builder()
            .url(apiUrl("api", "p2p", "rooms"))
            .applyGrantHeaders(grant)
            .applyPlusHeader(plusToken)
            .post(json.encodeToString(request).toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(req)
    }

    fun p2pWebSocketUrl(roomId: String): String {
        val cleanId = roomId.trim().lowercase()
        require(P2PCrypto.isValidRoomId(cleanId)) { "invalid room id" }
        val wsScheme = if (originUrl.scheme == "http") "ws" else "wss"
        val defaultPort = if (originUrl.scheme == "http") 80 else 443
        val hostPart = if (':' in originUrl.host && !originUrl.host.startsWith("[")) {
            "[${originUrl.host}]"
        } else {
            originUrl.host
        }
        val portPart = if (originUrl.port != defaultPort) ":${originUrl.port}" else ""
        return "$wsScheme://$hostPart$portPart/api/p2p/rooms/$cleanId/ws"
    }

    private fun <T> executeTracked(req: Request, block: (Response) -> T): T {
        val call = http.newCall(req)
        activeCalls.add(call)
        return try {
            call.execute().use(block)
        } finally {
            activeCalls.remove(call)
        }
    }

    private inline fun <reified T> executeJson(req: Request): T =
        executeTracked(req) { resp ->
            if (!resp.isSuccessful) throw toApiException(resp)
            json.decodeFromString(resp.body.string())
        }

    private fun executeEmpty(req: Request) {
        executeTracked(req) { resp ->
            if (!resp.isSuccessful) throw toApiException(resp)
        }
    }

    private fun <T> executeStream(req: Request, consumer: (InputStream) -> T): T =
        executeTracked(req) { resp ->
            if (!resp.isSuccessful) throw toApiException(resp)
            resp.body.byteStream().use(consumer)
        }

    private fun toApiException(resp: Response): SealDropApiException {
        val retryAfter = resp.header("Retry-After")?.trim()?.toLongOrNull()
        val rawBody = runCatching {
            val source = resp.body.source()
            source.request(MAX_ERROR_BODY_BYTES)
            val len = minOf(source.buffer.size, MAX_ERROR_BODY_BYTES)
            source.buffer.clone().readUtf8(len)
        }.getOrDefault("")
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
            header(HEADER_UPLOAD_GRANT, validateHeaderValue(grant.grantId, "Upload grant"))
            header(HEADER_DEVICE_SECRET, validateHeaderValue(grant.deviceSecret, "Device secret"))
        }
    }

    private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun Request.Builder.applyPlusHeader(plusToken: String?): Request.Builder = apply {
        if (!plusToken.isNullOrBlank()) {
            header(HEADER_PLUS_TOKEN, validateHeaderValue(plusToken, "Plus token"))
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://sealdrop.io"
        const val HEADER_DELETE_TOKEN = "X-Delete-Token"
        const val HEADER_INBOX_OWNER_TOKEN = "X-Inbox-Owner-Token"
        const val HEADER_INBOX_PIN = "X-Inbox-Pin"
        const val HEADER_PAIR_HOST_TOKEN = "X-Pair-Host-Token"
        const val HEADER_UPLOAD_GRANT = "X-CLI-Upload-Grant"
        const val HEADER_DEVICE_SECRET = "X-CLI-Device-Secret"
        const val HEADER_PLUS_TOKEN = "X-SealDrop-Plus-Token"

        private const val MAX_ERROR_BODY_BYTES = 64L * 1024L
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
