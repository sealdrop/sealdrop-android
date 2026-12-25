package io.sealdrop.core.api

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class BrowserAuthGrant(
    val grantId: String,
    val deviceSecret: String,
)

@Serializable
data class CliConfigResponse(
    @SerialName("upload_authorization_required") val uploadAuthorizationRequired: Boolean,
    @SerialName("verification_url") val verificationUrl: String,
    @SerialName("max_file_size_bytes") val maxFileSizeBytes: Long,
    @SerialName("free_max_file_size_bytes") val freeMaxFileSizeBytes: Long? = null,
    @SerialName("plus_active") val plusActive: Boolean = false,
)

@Serializable
data class AuthStatusResponse(
    val status: String,
    @SerialName("grant_id") val grantId: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class PlusLimits(
    @SerialName("max_file_size_bytes") val maxFileSizeBytes: Long,
    @SerialName("daily_upload_bytes") val dailyUploadBytes: Long? = null,
    @SerialName("hourly_upload_count") val hourlyUploadCount: Int? = null,
)

@Serializable
data class PlusStatusResponse(
    val active: Boolean,
    val source: String? = null,
    val plan: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    val reason: String? = null,
    val limits: PlusLimits,
)

@Serializable
data class SendInitRequest(
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("expiry_preset") val expiryPreset: String,
    @SerialName("encrypted_metadata") val encryptedMetadata: String,
    @SerialName("metadata_iv") val metadataIv: String,
    @SerialName("file_iv") val fileIv: String,
    @SerialName("chunk_count") val chunkCount: Int,
    @SerialName("want_delete_link") val wantDeleteLink: Boolean = false,
    @SerialName("turnstile_token") val turnstileToken: String? = null,
)

@Serializable
data class SendInitResponse(
    @SerialName("file_id") val fileId: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("delete_token") val deleteToken: String? = null,
)

@Serializable
data class UploadStatusResponse(
    @SerialName("part_count") val partCount: Int,
    @SerialName("uploaded_parts") val uploadedParts: List<Int>,
)

@Serializable
data class SendMetadataResponse(
    @SerialName("encrypted_metadata") val encryptedMetadata: String,
    @SerialName("metadata_iv") val metadataIv: String,
    @SerialName("file_iv") val fileIv: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("remaining_downloads") val remainingDownloads: Int,
)

@Serializable
data class SendStatusResponse(
    val status: String,
    @SerialName("remaining_downloads") val remainingDownloads: Int,
    @SerialName("storage_cleaned") val storageCleaned: Boolean,
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable
data class ReceiveInitRequest(
    @SerialName("public_key") val publicKey: String,
    @SerialName("key_exchange") val keyExchange: String = "xwing-v1",
    @SerialName("expiry_preset") val expiryPreset: String,
    @SerialName("turnstile_token") val turnstileToken: String? = null,
)

@Serializable
data class ReceiveInitResponse(
    @SerialName("drop_id") val dropId: String,
)

@Serializable
data class ReceiveSessionResponse(
    @SerialName("drop_id") val dropId: String,
    @SerialName("key_exchange") val keyExchange: String,
    @SerialName("public_key") val publicKey: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("max_files") val maxFiles: Int,
    @SerialName("received_file_count") val receivedFileCount: Int,
    @SerialName("is_open") val isOpen: Boolean,
)

@Serializable
data class ReceiveFileInitRequest(
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("encrypted_metadata") val encryptedMetadata: String,
    @SerialName("metadata_iv") val metadataIv: String,
    @SerialName("file_iv") val fileIv: String,
    @SerialName("chunk_count") val chunkCount: Int,
    @SerialName("key_exchange") val keyExchange: String,
    @SerialName("wrapped_file_key") val wrappedFileKey: String,
    @SerialName("ephemeral_public_key") val ephemeralPublicKey: String? = null,
    @SerialName("kem_ciphertext") val kemCiphertext: String? = null,
    @SerialName("wrapped_key_iv") val wrappedKeyIv: String,
)

@Serializable
data class ReceiveFileInitResponse(
    @SerialName("received_file_id") val receivedFileId: String,
)

@Serializable
data class OwnerFileEntry(
    @SerialName("received_file_id") val receivedFileId: String,
    @SerialName("key_exchange") val keyExchange: String,
    @SerialName("encrypted_metadata") val encryptedMetadata: String,
    @SerialName("metadata_iv") val metadataIv: String,
    @SerialName("file_iv") val fileIv: String,
    @SerialName("wrapped_file_key") val wrappedFileKey: String,
    @SerialName("ephemeral_public_key") val ephemeralPublicKey: String? = null,
    @SerialName("kem_ciphertext") val kemCiphertext: String? = null,
    @SerialName("wrapped_key_iv") val wrappedKeyIv: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("chunk_count") val chunkCount: Int,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class OwnerFilesResponse(
    val files: List<OwnerFileEntry>,
)

@Serializable
data class CreateOpenLinkRequest(
    @SerialName("encrypted_payload") val encryptedPayload: String,
    @SerialName("payload_iv") val payloadIv: String,
    @SerialName("kdf_salt") val kdfSalt: String,
    @SerialName("kdf_iterations") val kdfIterations: Int,
)

@Serializable
data class CreateOpenLinkResponse(
    @SerialName("handoff_id") val handoffId: String,
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable
data class OpenLinkResponse(
    @SerialName("encrypted_payload") val encryptedPayload: String,
    @SerialName("payload_iv") val payloadIv: String,
    @SerialName("kdf_salt") val kdfSalt: String,
    @SerialName("kdf_iterations") val kdfIterations: Int,
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable
internal data class ErrorBody(
    val error: String? = null,
)

@Serializable
data class InboxCreateRequest(
    @SerialName("public_key") val publicKey: String,
    @SerialName("key_exchange") val keyExchange: String = "xwing-v1",
    @SerialName("owner_token_hash") val ownerTokenHash: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("upload_pin") val uploadPin: String? = null,
    @SerialName("turnstile_token") val turnstileToken: String? = null,
)

@Serializable
data class InboxCreateResponse(
    @SerialName("inbox_id") val inboxId: String,
    val tier: String,
    @SerialName("max_files") val maxFiles: Int,
    @SerialName("max_storage_bytes") val maxStorageBytes: Long,
    @SerialName("max_file_size_bytes") val maxFileSizeBytes: Long,
    @SerialName("file_ttl_days") val fileTtlDays: Int,
    @SerialName("inactivity_days") val inactivityDays: Int,
    @SerialName("created_at") val createdAt: String,
    @SerialName("expires_after_inactivity_at") val expiresAfterInactivityAt: String,
)

@Serializable
data class InboxPublicInfoResponse(
    @SerialName("inbox_id") val inboxId: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("key_exchange") val keyExchange: String,
    @SerialName("public_key") val publicKey: String,
    @SerialName("is_accepting") val isAccepting: Boolean,
    @SerialName("requires_pin") val requiresPin: Boolean,
    @SerialName("unavailable_reason") val unavailableReason: String? = null,
    @SerialName("max_file_size_bytes") val maxFileSizeBytes: Long,
)

@Serializable
data class InboxFileInitRequest(
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("encrypted_metadata") val encryptedMetadata: String,
    @SerialName("metadata_iv") val metadataIv: String,
    @SerialName("file_iv") val fileIv: String,
    @SerialName("chunk_count") val chunkCount: Int,
    @SerialName("key_exchange") val keyExchange: String = "xwing-v1",
    @SerialName("wrapped_file_key") val wrappedFileKey: String,
    @SerialName("kem_ciphertext") val kemCiphertext: String,
    @SerialName("wrapped_key_iv") val wrappedKeyIv: String,
    @SerialName("turnstile_token") val turnstileToken: String? = null,
)

@Serializable
data class InboxFileInitResponse(
    @SerialName("file_id") val fileId: String,
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable
data class InboxFileEntry(
    @SerialName("file_id") val fileId: String,
    @SerialName("key_exchange") val keyExchange: String,
    @SerialName("encrypted_metadata") val encryptedMetadata: String,
    @SerialName("metadata_iv") val metadataIv: String,
    @SerialName("file_iv") val fileIv: String,
    @SerialName("wrapped_file_key") val wrappedFileKey: String,
    @SerialName("kem_ciphertext") val kemCiphertext: String,
    @SerialName("wrapped_key_iv") val wrappedKeyIv: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("chunk_count") val chunkCount: Int,
    @SerialName("created_at") val createdAt: String,
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable
data class InboxOwnerStatus(
    @SerialName("inbox_id") val inboxId: String,
    @SerialName("display_name") val displayName: String,
    val tier: String,
    @SerialName("key_exchange") val keyExchange: String,
    @SerialName("public_key") val publicKey: String,
    @SerialName("is_paused") val isPaused: Boolean,
    @SerialName("auto_paused_reason") val autoPausedReason: String? = null,
    @SerialName("requires_pin") val requiresPin: Boolean,
    @SerialName("file_count") val fileCount: Int,
    @SerialName("storage_used_bytes") val storageUsedBytes: Long,
    @SerialName("max_files") val maxFiles: Int,
    @SerialName("max_storage_bytes") val maxStorageBytes: Long,
    @SerialName("max_file_size_bytes") val maxFileSizeBytes: Long,
    @SerialName("file_ttl_days") val fileTtlDays: Int,
    @SerialName("inactivity_days") val inactivityDays: Int,
    @SerialName("last_owner_seen_at") val lastOwnerSeenAt: String,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class InboxOwnerFilesResponse(
    val inbox: InboxOwnerStatus,
    val files: List<InboxFileEntry>,
)

@Serializable
data class InboxPatchResponse(
    val inbox: InboxOwnerStatus,
)

@Serializable
data class InboxDomainResolveResponse(
    val domain: String,
    @SerialName("inbox_id") val inboxId: String,
    val fingerprint: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("key_exchange") val keyExchange: String,
    @SerialName("public_key") val publicKey: String,
    @SerialName("is_accepting") val isAccepting: Boolean,
    @SerialName("requires_pin") val requiresPin: Boolean,
    @SerialName("unavailable_reason") val unavailableReason: String? = null,
    @SerialName("max_file_size_bytes") val maxFileSizeBytes: Long,
) {
    fun asPublicInfo(): InboxPublicInfoResponse = InboxPublicInfoResponse(
        inboxId = inboxId,
        displayName = displayName,
        keyExchange = keyExchange,
        publicKey = publicKey,
        isAccepting = isAccepting,
        requiresPin = requiresPin,
        unavailableReason = unavailableReason,
        maxFileSizeBytes = maxFileSizeBytes,
    )
}

@Serializable
data class InboxOwnerSummaryResponse(
    @SerialName("file_count") val fileCount: Int,
    @SerialName("is_paused") val isPaused: Boolean,
    @SerialName("auto_paused_reason") val autoPausedReason: String? = null,
    @SerialName("pending_knock_count") val pendingKnockCount: Int = 0,
)

@Serializable
data class OkResponse(
    val ok: Boolean = true,
)

@Serializable
data class PairCreateRequest(
    @SerialName("encrypted_offer") val encryptedOffer: String,
    @SerialName("offer_iv") val offerIv: String,
)

@Serializable
data class PairCreateResponse(
    @SerialName("pair_id") val pairId: String,
    @SerialName("host_token") val hostToken: String,
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable
data class PairSessionResponse(
    @SerialName("pair_id") val pairId: String,
    @SerialName("encrypted_offer") val encryptedOffer: String,
    @SerialName("offer_iv") val offerIv: String,
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable
data class PairCompleteRequest(
    @SerialName("encrypted_reply") val encryptedReply: String,
    @SerialName("reply_iv") val replyIv: String,
)

@Serializable
data class PairCompleteResponse(
    val ok: Boolean = true,
)

@Serializable
data class PairStatusResponse(
    val completed: Boolean,
    @SerialName("encrypted_reply") val encryptedReply: String? = null,
    @SerialName("reply_iv") val replyIv: String? = null,
)

@Serializable
data class InboxKnockRequest(
    @SerialName("key_exchange") val keyExchange: String = "xwing-v1",
    @SerialName("kem_ciphertext") val kemCiphertext: String,
    @SerialName("wrapped_key") val wrappedKey: String,
    @SerialName("wrapped_key_iv") val wrappedKeyIv: String,
    @SerialName("encrypted_payload") val encryptedPayload: String,
    @SerialName("payload_iv") val payloadIv: String,
    @SerialName("turnstile_token") val turnstileToken: String? = null,
)

@Serializable
data class InboxKnockResponse(
    @SerialName("knock_id") val knockId: String,
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable
data class InboxKnockEntry(
    @SerialName("knock_id") val knockId: String,
    @SerialName("key_exchange") val keyExchange: String,
    @SerialName("kem_ciphertext") val kemCiphertext: String,
    @SerialName("wrapped_key") val wrappedKey: String,
    @SerialName("wrapped_key_iv") val wrappedKeyIv: String,
    @SerialName("encrypted_payload") val encryptedPayload: String,
    @SerialName("payload_iv") val payloadIv: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable
data class InboxOwnerKnocksResponse(
    val knocks: List<InboxKnockEntry> = emptyList(),
)

object IceServerUrlsSerializer : KSerializer<List<String>> {
    private val listSerializer = ListSerializer(String.serializer())
    override val descriptor: SerialDescriptor = listSerializer.descriptor

    override fun deserialize(decoder: Decoder): List<String> {
        val jsonDecoder = decoder as? JsonDecoder
            ?: return listSerializer.deserialize(decoder)
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> {
                val single = element.contentOrNull?.trim()
                if (single.isNullOrEmpty()) emptyList() else listOf(single)
            }
            is JsonArray -> element.mapNotNull { item ->
                (item as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            }
            else -> throw SerializationException("Expected string or string array for ICE server urls")
        }
    }

    override fun serialize(encoder: Encoder, value: List<String>) {
        listSerializer.serialize(encoder, value)
    }
}

@Serializable
data class P2PIceServer(
    @Serializable(with = IceServerUrlsSerializer::class) val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
)

@Serializable
data class P2PRoomCreateRequest(
    @SerialName("join_token_hash") val joinTokenHash: String,
    @SerialName("turnstile_token") val turnstileToken: String? = null,
)

@Serializable
data class P2PRoomCreateResponse(
    @SerialName("room_id") val roomId: String,
    @SerialName("host_token") val hostToken: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("ice_servers") val iceServers: List<P2PIceServer> = emptyList(),
)

class SealDropApiException(
    val statusCode: Int,
    val errorCode: String?,
    val retryAfterSeconds: Long? = null,
    message: String = errorCode ?: "HTTP $statusCode",
) : RuntimeException(message)
