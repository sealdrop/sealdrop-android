package io.sealdrop.app

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.sealdrop.app.auth.TurnstileManager
import io.sealdrop.app.auth.TurnstileRequest
import io.sealdrop.app.inbox.InboxPollScheduler
import io.sealdrop.app.inbox.InboxPollWorker
import io.sealdrop.app.lan.IncomingLanOffer
import io.sealdrop.app.lan.LanDirectTransfer
import io.sealdrop.app.lan.LanDiscoveryManager
import io.sealdrop.app.lan.LanPeerEndpoint
import io.sealdrop.app.lan.LanTransferPhase
import io.sealdrop.app.lan.LanTransferState
import io.sealdrop.app.p2p.AndroidWebViewWebRTCBridge
import io.sealdrop.app.p2p.P2PPhase
import io.sealdrop.app.p2p.P2PRole
import io.sealdrop.app.p2p.P2PSessionManager
import io.sealdrop.app.p2p.P2PSessionState
import io.sealdrop.app.security.ServerUrlValidator
import io.sealdrop.app.security.VaultDropEntry
import io.sealdrop.app.security.VaultInboxEntry
import io.sealdrop.app.security.VaultPairedTarget
import io.sealdrop.app.security.VaultSendRecord
import io.sealdrop.app.security.VaultState
import io.sealdrop.app.transfer.DecryptedInboxFile
import io.sealdrop.app.transfer.DecryptedOwnerFile
import io.sealdrop.app.transfer.HandoffOutcome
import io.sealdrop.app.transfer.ProtectionMode
import io.sealdrop.app.transfer.SavedDownload
import io.sealdrop.app.transfer.SendOutcome
import io.sealdrop.app.transfer.TransferProgress
import io.sealdrop.core.api.InboxKnockRequest
import io.sealdrop.core.api.InboxOwnerStatus
import io.sealdrop.core.api.InboxPublicInfoResponse
import io.sealdrop.core.api.PairCompleteRequest
import io.sealdrop.core.api.PairCreateRequest
import io.sealdrop.core.api.PlusStatusResponse
import io.sealdrop.core.api.ReceiveSessionResponse
import io.sealdrop.core.api.SealDropApiException
import io.sealdrop.core.api.SealDropClient
import io.sealdrop.core.api.SendStatusResponse
import io.sealdrop.core.crypto.Base64Url
import io.sealdrop.core.crypto.CryptoEngine
import io.sealdrop.core.crypto.EncryptedP2PKnock
import io.sealdrop.core.crypto.FileMetadata
import io.sealdrop.core.crypto.HandoffCrypto
import io.sealdrop.core.crypto.P2PKnockCrypto
import io.sealdrop.core.crypto.P2PKnockPayload
import io.sealdrop.core.crypto.PaddingLevel
import io.sealdrop.core.crypto.PairCrypto
import io.sealdrop.core.crypto.PairDeviceInfo
import io.sealdrop.core.crypto.PassphraseCrypto
import io.sealdrop.core.crypto.SealDropLink
import io.sealdrop.core.crypto.SealDropLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.util.UUID

enum class SealTab { SEND, RECEIVE, OPEN }

data class SelectedFileItem(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
)

data class OpenSendPreview(
    val link: SealDropLink.Send,
    val metadata: FileMetadata,
    val fileKey: ByteArray,
    val fileIv: String,
    val expiresAt: String,
    val remainingDownloads: Int,
) {
    fun clearKey() {
        fileKey.fill(0)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpenSendPreview) return false
        return link == other.link &&
            metadata == other.metadata &&
            fileKey.contentEquals(other.fileKey) &&
            fileIv == other.fileIv &&
            expiresAt == other.expiresAt &&
            remainingDownloads == other.remainingDownloads
    }

    override fun hashCode(): Int {
        var result = link.hashCode()
        result = 31 * result + metadata.hashCode()
        result = 31 * result + fileKey.contentHashCode()
        result = 31 * result + fileIv.hashCode()
        result = 31 * result + expiresAt.hashCode()
        result = 31 * result + remainingDownloads
        return result
    }
}

data class OpenOwnerInboxState(
    val origin: String,
    val dropId: String,
    val label: String,
    val privateKeyFragment: String,
    val keyExchange: String,
    val files: List<DecryptedOwnerFile> = emptyList(),
    val failedCount: Int = 0,
    val isLoading: Boolean = false,
    val error: String? = null,
    val savedToVault: Boolean = false,
)

data class ExternalDropUploadState(
    val origin: String,
    val dropId: String,
    val session: ReceiveSessionResponse? = null,
    val files: List<SelectedFileItem> = emptyList(),
    val note: String = "",
    val isLoading: Boolean = false,
    val uploadedFilename: String? = null,
    val error: String? = null,
)

data class DeleteLinkState(
    val link: SealDropLink.Delete,
    val status: SendStatusResponse? = null,
    val deleted: Boolean = false,
    val isLoading: Boolean = false,
    val error: String? = null,
)

data class OpenPersonalInboxState(
    val origin: String,
    val inboxId: String,
    val secretKeyFragment: String,
    val ownerToken: String,
    val publicUrl: String,
    val ownerUrl: String,
    val fingerprint: String,
    val status: InboxOwnerStatus? = null,
    val files: List<DecryptedInboxFile> = emptyList(),
    val failedCount: Int = 0,
    val isLoading: Boolean = false,
    val error: String? = null,
)

data class ExternalInboxUploadState(
    val origin: String,
    val inboxId: String,
    val pinnedFingerprint: String? = null,
    val verifiedDomain: String? = null,
    val info: InboxPublicInfoResponse? = null,
    val computedFingerprint: String? = null,
    val fingerprintMismatch: Boolean = false,
    val unavailableMessage: String? = null,
    val files: List<SelectedFileItem> = emptyList(),
    val senderName: String = "",
    val note: String = "",
    val uploadPin: String = "",
    val isLoading: Boolean = false,
    val uploadedFilename: String? = null,
    val error: String? = null,
)

data class TwoWayPairHostState(
    val pairId: String = "",
    val hostToken: String = "",
    val shareUrl: String = "",
    val expiresAt: String = "",
    val sourceInboxName: String = "",
    val pairedDeviceName: String? = null,
    val isLoading: Boolean = false,
    val completed: Boolean = false,
    val error: String? = null,
)

data class InboxSyncShareState(
    val inboxName: String,
    val code: String,
    val deepLink: String,
    val expiresAt: String,
)

data class ActiveBeamState(
    val target: VaultPairedTarget,
    val mode: String, // "lan" | "knock" | "fallback"
    val countdownSeconds: Int = 15,
    val filename: String = "",
    val sizeBytes: Long = 0L,
    val senderName: String = "",
    val note: String = "",
    val uploadPin: String = "",
    val canFallback: Boolean = false,
    val statusText: String? = null,
    val error: String? = null,
)

data class IncomingKnockBanner(
    val knockId: String,
    val inboxId: String,
    val inboxName: String,
    val origin: String,
    val ownerToken: String,
    val payload: P2PKnockPayload,
    val expiresAtMs: Long? = null,
)

data class IncomingBeamBanner(
    val isLan: Boolean,
    val title: String,
    val filename: String,
    val sizeBytes: Long,
    val senderName: String? = null,
    val note: String? = null,
    val knock: IncomingKnockBanner? = null,
    val lanOffer: IncomingLanOffer? = null,
)

class SealDropViewModel(application: android.app.Application) : AndroidViewModel(application) {
    private val app = application as SealDropApp
    private val vault = app.vault
    private val transfers = app.transferManager

    private val p2pManager = P2PSessionManager(
        scope = viewModelScope,
        httpClient = app.httpClient,
        cacheDir = app.cacheDir,
        transportFactory = { AndroidWebViewWebRTCBridge(app) },
        commitDownload = { tempFile, filename, mimeType ->
            transfers.commitToDownloads(tempFile, filename, mimeType)
        },
        resolveRoomAuth = { client, origin, plusToken ->
            transfers.resolveP2PUploadAuth(client, origin, plusToken)
        },
        sanitizeFilename = transfers::sanitizeFilename,
        sanitizeMimeType = transfers::sanitizeMimeType,
    )

    private val lanDirectTransfer = LanDirectTransfer(
        scope = viewModelScope,
        cacheDir = app.cacheDir,
        commitDownload = { tempFile, filename, mimeType ->
            transfers.commitToDownloads(tempFile, filename, mimeType)
        },
        sanitizeFilename = transfers::sanitizeFilename,
        sanitizeMimeType = transfers::sanitizeMimeType,
    )

    private val lanDiscovery = LanDiscoveryManager(app, viewModelScope)

    val vaultState: StateFlow<VaultState> = vault.state
    val vaultLoadFailed: StateFlow<Boolean> = vault.loadFailed
    val activeTransfer: StateFlow<TransferProgress?> = transfers.activeTransfer
    val p2pState: StateFlow<P2PSessionState> = p2pManager.state
    val p2pWebView: StateFlow<WebView?> = p2pManager.webViewFlow
    val nearbyDevices: StateFlow<Map<String, LanPeerEndpoint>> = lanDiscovery.nearbyDevices
    val lanTransferState: StateFlow<LanTransferState> = lanDirectTransfer.transferState
    val turnstileRequest: StateFlow<TurnstileRequest?> = app.turnstileManager.activeRequest
    val turnstileManager: TurnstileManager get() = app.turnstileManager

    private val _selectedTab = MutableStateFlow(SealTab.SEND)
    val selectedTab: StateFlow<SealTab> = _selectedTab.asStateFlow()

    private val _showSettings = MutableStateFlow(false)
    val showSettings: StateFlow<Boolean> = _showSettings.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _sendDraftResetToken = MutableStateFlow(0)
    val sendDraftResetToken: StateFlow<Int> = _sendDraftResetToken.asStateFlow()

    // Send state
    private val _sendFiles = MutableStateFlow<List<SelectedFileItem>>(emptyList())
    val sendFiles: StateFlow<List<SelectedFileItem>> = _sendFiles.asStateFlow()
    private val _sendOutcome = MutableStateFlow<SendOutcome?>(null)
    val sendOutcome: StateFlow<SendOutcome?> = _sendOutcome.asStateFlow()
    private val _showSendResultSheet = MutableStateFlow(false)
    val showSendResultSheet: StateFlow<Boolean> = _showSendResultSheet.asStateFlow()
    private val _sendResultFeedback = MutableStateFlow<String?>(null)
    val sendResultFeedback: StateFlow<String?> = _sendResultFeedback.asStateFlow()
    private val _sendHandoff = MutableStateFlow<HandoffOutcome?>(null)
    val sendHandoff: StateFlow<HandoffOutcome?> = _sendHandoff.asStateFlow()
    private val _sendHandoffBusy = MutableStateFlow(false)
    val sendHandoffBusy: StateFlow<Boolean> = _sendHandoffBusy.asStateFlow()
    private val _sendBusy = MutableStateFlow(false)
    val sendBusy: StateFlow<Boolean> = _sendBusy.asStateFlow()

    // Receive state
    private val _receiveBusy = MutableStateFlow(false)
    val receiveBusy: StateFlow<Boolean> = _receiveBusy.asStateFlow()
    private val _downloadingFileId = MutableStateFlow<String?>(null)
    val downloadingFileId: StateFlow<String?> = _downloadingFileId.asStateFlow()
    private val _ownerInbox = MutableStateFlow<OpenOwnerInboxState?>(null)
    val ownerInbox: StateFlow<OpenOwnerInboxState?> = _ownerInbox.asStateFlow()
    private val _externalDrop = MutableStateFlow<ExternalDropUploadState?>(null)
    val externalDrop: StateFlow<ExternalDropUploadState?> = _externalDrop.asStateFlow()
    private val _dropHandoff = MutableStateFlow<Pair<String, HandoffOutcome>?>(null)
    val dropHandoff: StateFlow<Pair<String, HandoffOutcome>?> = _dropHandoff.asStateFlow()
    private val _dropHandoffBusyId = MutableStateFlow<String?>(null)
    val dropHandoffBusyId: StateFlow<String?> = _dropHandoffBusyId.asStateFlow()
    private val _personalInboxState = MutableStateFlow<OpenPersonalInboxState?>(null)
    val personalInboxState: StateFlow<OpenPersonalInboxState?> = _personalInboxState.asStateFlow()
    private val _externalInboxState = MutableStateFlow<ExternalInboxUploadState?>(null)
    val externalInboxState: StateFlow<ExternalInboxUploadState?> = _externalInboxState.asStateFlow()
    private val _unreadInboxCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val unreadInboxCounts: StateFlow<Map<String, Int>> = _unreadInboxCounts.asStateFlow()
    private val _personalInboxFeedback = MutableStateFlow<String?>(null)
    val personalInboxFeedback: StateFlow<String?> = _personalInboxFeedback.asStateFlow()
    private val inboxPollPrefs = application.getSharedPreferences(InboxPollWorker.PREFS_NAME, Context.MODE_PRIVATE)

    // Device mesh state (100% Free tier — zero Plus gating)
    private val _twoWayPairHost = MutableStateFlow<TwoWayPairHostState?>(null)
    val twoWayPairHost: StateFlow<TwoWayPairHostState?> = _twoWayPairHost.asStateFlow()
    private val _inboxSyncShare = MutableStateFlow<InboxSyncShareState?>(null)
    val inboxSyncShare: StateFlow<InboxSyncShareState?> = _inboxSyncShare.asStateFlow()
    private val _inboxSyncBusy = MutableStateFlow(false)
    val inboxSyncBusy: StateFlow<Boolean> = _inboxSyncBusy.asStateFlow()
    private val _inboxSyncError = MutableStateFlow<String?>(null)
    val inboxSyncError: StateFlow<String?> = _inboxSyncError.asStateFlow()
    private val _activeBeam = MutableStateFlow<ActiveBeamState?>(null)
    val activeBeam: StateFlow<ActiveBeamState?> = _activeBeam.asStateFlow()
    private val _incomingKnock = MutableStateFlow<IncomingKnockBanner?>(null)
    private val _incomingBeam = MutableStateFlow<IncomingBeamBanner?>(null)
    val incomingBeam: StateFlow<IncomingBeamBanner?> = _incomingBeam.asStateFlow()

    private val dismissedKnockIds = mutableSetOf<String>()
    private var isForeground: Boolean = false
    private var knockPollJob: Job? = null
    private var knockAutoDismissJob: Job? = null
    private var pairPollJob: Job? = null
    private var pairCompleteJob: Job? = null
    private var pendingPairLink: SealDropLink.PairDevice? = null
    private var knockCountdownJob: Job? = null
    private var fallbackBeamJob: Job? = null
    private var inboxSyncJob: Job? = null
    @Volatile private var autoAcceptP2PRoomId: String? = null
    private var lastDeliveredLanDownload: SavedDownload? = null
    private var lastReportedLanTerminalPhase: LanTransferPhase? = null

    init {
        pollPersonalInboxSummaries()
        viewModelScope.launch {
            combine(lanDirectTransfer.incomingOffer, _incomingKnock) { lanOffer, knock ->
                when {
                    lanOffer != null -> {
                        val inboxName = vaultState.value.personalInboxes
                            .firstOrNull { it.inboxId == lanOffer.inboxId }
                            ?.displayName ?: app.getString(R.string.inbox_section_title)
                        IncomingBeamBanner(
                            isLan = true,
                            title = inboxName,
                            filename = lanOffer.manifest.filename,
                            sizeBytes = lanOffer.manifest.sizeBytes,
                            senderName = lanOffer.manifest.senderName,
                            note = lanOffer.manifest.note,
                            lanOffer = lanOffer,
                        )
                    }
                    knock != null -> IncomingBeamBanner(
                        isLan = false,
                        title = knock.inboxName,
                        filename = knock.payload.filename,
                        sizeBytes = knock.payload.sizeBytes,
                        senderName = knock.payload.senderName,
                        note = knock.payload.note,
                        knock = knock,
                    )
                    else -> null
                }
            }.collect { banner ->
                _incomingBeam.value = banner
            }
        }
        viewModelScope.launch {
            lanDirectTransfer.transferState.collect { st ->
                val phase = st.phase
                when (phase) {
                    is LanTransferPhase.Completed -> {
                        if (!st.isSending && phase.verified && st.savedDownload != null) {
                            if (lastDeliveredLanDownload != st.savedDownload) {
                                lastDeliveredLanDownload = st.savedDownload
                                _lastDownload.value = st.savedDownload
                                _message.value = app.getString(R.string.mesh_lan_received_msg, st.savedDownload.filename)
                            }
                        } else if (!st.isSending && !phase.verified && lastReportedLanTerminalPhase != phase) {
                            lastReportedLanTerminalPhase = phase
                            _message.value = app.getString(R.string.mesh_lan_integrity_failed_msg)
                        }
                    }
                    is LanTransferPhase.Failed -> {
                        if (!st.isSending && lastReportedLanTerminalPhase != phase) {
                            lastReportedLanTerminalPhase = phase
                            _message.value = phase.message.ifBlank { app.getString(R.string.mesh_lan_failed_msg) }
                        }
                    }
                    else -> {
                        lastReportedLanTerminalPhase = null
                    }
                }
            }
        }
        viewModelScope.launch {
            p2pManager.state.collect { st ->
                val targetRoom = autoAcceptP2PRoomId
                if (targetRoom != null && st.phase is P2PPhase.ReadyToAccept && st.roomId == targetRoom) {
                    autoAcceptP2PRoomId = null
                    p2pManager.acceptReceive()
                }
                val beam = _activeBeam.value
                if (beam != null && beam.mode == "knock") {
                    when (val phase = st.phase) {
                        is P2PPhase.Connecting,
                        is P2PPhase.WaitingForAccept,
                        is P2PPhase.Transferring,
                        is P2PPhase.Reconnecting,
                        is P2PPhase.Completed -> {
                            knockCountdownJob?.cancel()
                            knockCountdownJob = null
                            _activeBeam.value = null
                        }
                        is P2PPhase.Failed -> {
                            knockCountdownJob?.cancel()
                            knockCountdownJob = null
                            _activeBeam.value = beam.copy(
                                error = phase.message,
                                statusText = null,
                                canFallback = true,
                            )
                        }
                        else -> Unit
                    }
                }
            }
        }
    }

    // Open state
    private val _openInput = MutableStateFlow("")
    val openInput: StateFlow<String> = _openInput.asStateFlow()
    private val _openBusy = MutableStateFlow(false)
    val openBusy: StateFlow<Boolean> = _openBusy.asStateFlow()
    private val _pendingSecretLink = MutableStateFlow<SealDropLink.Send?>(null)
    val pendingSecretLink: StateFlow<SealDropLink.Send?> = _pendingSecretLink.asStateFlow()
    private val _openPreview = MutableStateFlow<OpenSendPreview?>(null)
    val openPreview: StateFlow<OpenSendPreview?> = _openPreview.asStateFlow()
    private val _lastDownload = MutableStateFlow<SavedDownload?>(null)
    val lastDownload: StateFlow<SavedDownload?> = _lastDownload.asStateFlow()
    private val _deleteState = MutableStateFlow<DeleteLinkState?>(null)
    val deleteState: StateFlow<DeleteLinkState?> = _deleteState.asStateFlow()

    // Settings state
    private val _plusStatus = MutableStateFlow<PlusStatusResponse?>(null)
    val plusStatus: StateFlow<PlusStatusResponse?> = _plusStatus.asStateFlow()
    private val _settingsFeedback = MutableStateFlow<String?>(null)
    val settingsFeedback: StateFlow<String?> = _settingsFeedback.asStateFlow()
    private val _settingsBusy = MutableStateFlow(false)
    val settingsBusy: StateFlow<Boolean> = _settingsBusy.asStateFlow()

    private var openLoadJob: Job? = null
    private var receiveLoadJob: Job? = null

    private fun clientFor(origin: String = vaultState.value.serverUrl): SealDropClient =
        SealDropClient(baseUrl = origin, http = app.httpClient)

    private fun plusTokenFor(origin: String): String? {
        val state = vaultState.value
        val token = state.plusToken?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val allowedOrigin = (state.plusTokenOrigin ?: state.serverUrl).trimEnd('/')
        return if (origin.trimEnd('/').equals(allowedOrigin, ignoreCase = true)) token else null
    }

    private fun friendlyError(err: Throwable, fallback: String): String {
        if (err is SealDropApiException) {
            return when (err.errorCode) {
                "file_too_large_free_tier" -> "File exceeds the free tier limit (2 GB). Use SealDrop Plus for up to 25 GB."
                "file_too_large" -> "File exceeds the maximum upload size."
                "rate_limit_exceeded" -> {
                    val wait = err.retryAfterSeconds
                    if (wait != null && wait > 0L) {
                        "Rate limit reached. Try again in ${wait}s."
                    } else {
                        "Rate limit reached. Please wait and try again."
                    }
                }
                "storage_capacity_reached" -> "Server storage capacity is temporarily full. Try again later."
                "file_not_found" -> "This file does not exist or has expired."
                "drop_not_found", "drop_closed" -> "This receive drop is closed or expired."
                "invalid_upload_grant", "upload_authorization_required" -> "Browser verification expired. Please retry."
                else -> err.message ?: fallback
            }
        }
        return err.message?.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun safeVaultWrite(block: () -> Unit): Boolean =
        runCatching(block).onFailure { err ->
            val msg = err.message ?: "Could not update encrypted vault."
            _message.value = msg
            if (_showSettings.value) _settingsFeedback.value = msg
        }.isSuccess

    private fun ensureVaultWritable(): Boolean {
        if (!vaultLoadFailed.value) return true
        val msg = app.getString(R.string.vault_load_failed_banner)
        _message.value = msg
        if (_showSettings.value) _settingsFeedback.value = msg
        return false
    }

    private fun dismissTransientOverlaysForIntent() {
        _showSettings.value = false
        _showSendResultSheet.value = false
    }

    private fun clearOwnerInboxKeys(inbox: OpenOwnerInboxState?) {
        inbox?.files?.forEach { it.clearKey() }
    }

    fun selectTab(tab: SealTab) {
        _selectedTab.value = tab
    }

    fun openSettings() {
        _settingsFeedback.value = null
        _showSettings.value = true
    }

    fun closeSettings() {
        _showSettings.value = false
    }

    fun consumeMessage() {
        _message.value = null
    }

    fun showMessage(text: String) {
        _message.value = text
    }

    fun showSendResultFeedback(text: String) {
        _sendResultFeedback.value = text
    }

    fun clearSettingsFeedback() {
        _settingsFeedback.value = null
    }

    fun showPersonalInboxFeedback(text: String) {
        _personalInboxFeedback.value = text
    }

    fun clearPersonalInboxFeedback() {
        _personalInboxFeedback.value = null
    }

    fun cancelIncomingLanTransfer() {
        lanDirectTransfer.cancelTransfer()
        lanDirectTransfer.resetState()
    }

    fun cancelTransfer() {
        fallbackBeamJob?.cancel()
        fallbackBeamJob = null
        if (_activeBeam.value?.mode == "fallback") {
            _activeBeam.value = null
        }
        transfers.cancelCurrentTransfer()
        _sendBusy.value = false
        _receiveBusy.value = false
        _downloadingFileId.value = null
        _openBusy.value = false
        _message.value = "Transfer cancelled."
    }

    // --- Send ---

    fun addSendUris(uris: List<Uri>, replace: Boolean = false) {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val (name, size) = transfers.inspectFileName(uri)
                        SelectedFileItem(uri, name, size)
                    }.getOrNull()
                }
            }
            if (items.isEmpty()) {
                _message.value = "Could not access selected file(s)."
                return@launch
            }
            if (replace) {
                val oldSecretUris = _sendFiles.value.map { it.uri }.filterNot { it in uris }
                withContext(Dispatchers.IO) { transfers.cleanupSecretTempUris(oldSecretUris) }
            }
            dismissTransientOverlaysForIntent()
            if (p2pManager.state.value.role == P2PRole.SENDING && !p2pManager.state.value.isActive) {
                p2pManager.reset()
            }
            if (_activeBeam.value?.error != null) {
                _activeBeam.value = null
            }
            _sendFiles.value = if (replace) items else (_sendFiles.value + items).distinctBy { it.uri }
            _sendOutcome.value = null
            _showSendResultSheet.value = false
            _sendResultFeedback.value = null
            _sendHandoff.value = null
            _selectedTab.value = SealTab.SEND
        }
    }

    fun prepareSecretText(filename: String, content: String, onDone: () -> Unit = {}, onError: ((String) -> Unit)? = null) {
        viewModelScope.launch {
            runCatching {
                transfers.createTempSecretTextFile(filename, content)
            }.onSuccess { uri ->
                addSendUris(listOf(uri), replace = true)
                onDone()
            }.onFailure { err ->
                val msg = err.message ?: "Could not prepare secret text."
                if (onError != null) onError(msg) else _message.value = msg
            }
        }
    }

    fun clearSendFiles() {
        val uris = _sendFiles.value.map { it.uri }
        if (uris.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) { transfers.cleanupSecretTempUris(uris) }
        }
        _sendFiles.value = emptyList()
        _sendOutcome.value = null
        _showSendResultSheet.value = false
        _sendResultFeedback.value = null
        _sendHandoff.value = null
        _sendDraftResetToken.value += 1
    }

    fun dismissSendResult(resetForAnother: Boolean = true) {
        _showSendResultSheet.value = false
        _sendResultFeedback.value = null
        if (resetForAnother) {
            _sendFiles.value = emptyList()
            _sendOutcome.value = null
            _sendHandoff.value = null
            _sendDraftResetToken.value += 1
        }
    }

    fun removeRecentSend(fileId: String) {
        if (safeVaultWrite { vault.removeSend(fileId) }) {
            _message.value = "Removed from recent sends."
        }
    }

    fun startSend(
        expiryPreset: String,
        paddingLevel: PaddingLevel,
        protectionMode: ProtectionMode,
        passphrase: String,
        preGeneratedAccessCode: String?,
        note: String,
        wantDeleteLink: Boolean,
    ) {
        if (_sendBusy.value || activeTransfer.value != null) {
            _message.value = "Another transfer is already in progress."
            return
        }
        val uris = _sendFiles.value.map { it.uri }
        if (uris.isEmpty()) {
            _message.value = "Choose a file to send first."
            return
        }
        val state = vaultState.value
        val scopedPlus = plusTokenFor(state.serverUrl)
        _sendBusy.value = true
        _sendOutcome.value = null
        _sendResultFeedback.value = null
        _sendHandoff.value = null
        viewModelScope.launch {
            runCatching {
                transfers.sendFiles(
                    client = clientFor(state.serverUrl),
                    origin = state.serverUrl,
                    uris = uris,
                    expiryPreset = expiryPreset,
                    paddingLevel = paddingLevel,
                    protectionMode = protectionMode,
                    passphrase = passphrase,
                    preGeneratedAccessCode = preGeneratedAccessCode,
                    note = note,
                    wantDeleteLink = wantDeleteLink,
                    plusToken = scopedPlus,
                )
            }.onSuccess { outcome ->
                _sendOutcome.value = outcome
                _showSendResultSheet.value = true
                if (vaultState.value.rememberRecentSends && !vaultLoadFailed.value) {
                    safeVaultWrite {
                        vault.addSend(
                            VaultSendRecord(
                                fileId = outcome.fileId,
                                filename = outcome.filename,
                                sizeBytes = outcome.sizeBytes,
                                expiresAt = outcome.expiresAt,
                                shareUrl = outcome.shareUrl,
                                deleteUrl = outcome.deleteUrl,
                                isProtected = outcome.protectionMode != ProtectionMode.LINK_ONLY,
                                hasNote = outcome.hasNote,
                                createdAtEpochMs = System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _message.value = friendlyError(err, "Send failed.")
                }
            }
            _sendBusy.value = false
        }
    }

    fun createSendHandoff() {
        if (_sendHandoffBusy.value) return
        val url = _sendOutcome.value?.shareUrl ?: return
        _sendHandoffBusy.value = true
        _sendResultFeedback.value = null
        viewModelScope.launch {
            runCatching {
                transfers.createHandoffCode(clientFor(), url)
            }.onSuccess { handoff ->
                _sendHandoff.value = handoff
            }.onFailure { err ->
                _sendResultFeedback.value = friendlyError(err, "Could not create handoff code.")
            }
            _sendHandoffBusy.value = false
        }
    }

    // --- Receive Drops ---

    fun createReceiveDrop(label: String, expiryPreset: String, onSuccess: (() -> Unit)? = null) {
        if (!ensureVaultWritable()) return
        if (_receiveBusy.value || activeTransfer.value != null) {
            _message.value = "Another transfer is already in progress."
            return
        }
        val state = vaultState.value
        val scopedPlus = plusTokenFor(state.serverUrl)
        _receiveBusy.value = true
        viewModelScope.launch {
            runCatching {
                transfers.createReceiveDrop(
                    client = clientFor(state.serverUrl),
                    origin = state.serverUrl,
                    label = label,
                    expiryPreset = expiryPreset,
                    plusToken = scopedPlus,
                )
            }.onSuccess { entry ->
                val saved = safeVaultWrite { vault.addDrop(entry) }
                if (saved) {
                    _message.value = "Drop created and saved in Keystore Vault."
                    onSuccess?.invoke()
                }
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _message.value = friendlyError(err, "Could not create receive drop.")
                }
            }
            _receiveBusy.value = false
        }
    }

    fun renameDrop(dropId: String, newLabel: String) {
        if (safeVaultWrite { vault.renameDrop(dropId, newLabel) }) {
            _ownerInbox.value = _ownerInbox.value?.let {
                if (it.dropId == dropId) it.copy(label = newLabel.trim().ifEmpty { "Drop ${dropId.take(6)}" }) else it
            }
            _message.value = "Drop renamed."
        }
    }

    fun createDropHandoff(drop: VaultDropEntry) {
        if (_dropHandoffBusyId.value == drop.dropId) return
        _dropHandoffBusyId.value = drop.dropId
        viewModelScope.launch {
            runCatching {
                transfers.createHandoffCode(clientFor(drop.origin), drop.dropUrl)
            }.onSuccess { handoff ->
                _dropHandoff.value = drop.dropId to handoff
            }.onFailure { err ->
                _message.value = friendlyError(err, "Could not create handoff code.")
            }
            if (_dropHandoffBusyId.value == drop.dropId) {
                _dropHandoffBusyId.value = null
            }
        }
    }

    fun removeDropFromVault(dropId: String) {
        if (safeVaultWrite { vault.removeDrop(dropId) }) {
            if (_ownerInbox.value?.dropId == dropId) {
                clearOwnerInboxKeys(_ownerInbox.value)
                _ownerInbox.value = null
            }
            _message.value = "Drop removed from vault."
        }
    }

    fun openVaultDropInbox(drop: VaultDropEntry) {
        openOwnerInbox(
            origin = drop.origin,
            dropId = drop.dropId,
            label = drop.label,
            privateKeyFragment = drop.privateKeyFragment,
            savedToVault = true,
        )
    }

    fun refreshOwnerInbox() {
        val current = _ownerInbox.value ?: return
        openOwnerInbox(
            origin = current.origin,
            dropId = current.dropId,
            label = current.label,
            privateKeyFragment = current.privateKeyFragment,
            savedToVault = current.savedToVault,
        )
    }

    private fun openOwnerInbox(
        origin: String,
        dropId: String,
        label: String,
        privateKeyFragment: String,
        savedToVault: Boolean,
    ) {
        receiveLoadJob?.cancel()
        _externalDrop.value = null
        _externalInboxState.value = null
        clearPersonalInboxKeys(_personalInboxState.value)
        _personalInboxState.value = null
        clearOwnerInboxKeys(_ownerInbox.value)
        val keyExchange = if (privateKeyFragment.startsWith("xwing-v1.")) "xwing-v1" else "p256-v1"
        _ownerInbox.value = OpenOwnerInboxState(
            origin = origin,
            dropId = dropId,
            label = label,
            privateKeyFragment = privateKeyFragment,
            keyExchange = keyExchange,
            isLoading = true,
            savedToVault = savedToVault,
        )
        _selectedTab.value = SealTab.RECEIVE
        var job: Job? = null
        job = viewModelScope.launch {
            runCatching {
                transfers.loadOwnerInbox(clientFor(origin), dropId, privateKeyFragment)
            }.onSuccess { result ->
                val cur = _ownerInbox.value
                if (cur != null && cur.dropId == dropId && cur.origin == origin && receiveLoadJob === job) {
                    _ownerInbox.value = cur.copy(
                        files = result.files,
                        failedCount = result.failedCount,
                        isLoading = false,
                        error = null,
                    )
                } else {
                    result.files.forEach { it.clearKey() }
                }
            }.onFailure { err ->
                val cur = _ownerInbox.value
                if (cur != null && cur.dropId == dropId && cur.origin == origin && receiveLoadJob === job) {
                    _ownerInbox.value = cur.copy(
                        isLoading = false,
                        error = if (err is CancellationException) null else friendlyError(err, "Could not load received files."),
                    )
                }
            }
        }
        receiveLoadJob = job
    }

    fun saveCurrentOwnerInboxToVault() {
        val inbox = _ownerInbox.value ?: return
        val entry = VaultDropEntry(
            dropId = inbox.dropId,
            label = inbox.label,
            origin = inbox.origin,
            keyExchange = inbox.keyExchange,
            privateKeyFragment = inbox.privateKeyFragment,
            dropUrl = SealDropLinks.buildDropLink(inbox.dropId, inbox.origin),
            ownerUrl = SealDropLinks.buildOwnerLink(inbox.dropId, inbox.privateKeyFragment, inbox.origin),
            expiryPreset = "external",
            createdAtEpochMs = System.currentTimeMillis(),
        )
        if (safeVaultWrite { vault.addDrop(entry) }) {
            _ownerInbox.value = inbox.copy(savedToVault = true)
            _message.value = "Owner key saved to Keystore Vault."
        }
    }

    fun closeOwnerInbox() {
        receiveLoadJob?.cancel()
        receiveLoadJob = null
        clearOwnerInboxKeys(_ownerInbox.value)
        _ownerInbox.value = null
    }

    fun downloadOwnerFile(file: DecryptedOwnerFile) {
        if (_receiveBusy.value || activeTransfer.value != null) {
            _message.value = "Another transfer is already in progress."
            return
        }
        val inbox = _ownerInbox.value ?: return
        _receiveBusy.value = true
        _downloadingFileId.value = file.entry.receivedFileId
        viewModelScope.launch {
            runCatching {
                transfers.downloadOwnerFile(clientFor(inbox.origin), inbox.dropId, file)
            }.onSuccess { saved ->
                _lastDownload.value = saved
                _message.value = "Saved verified file: ${saved.filename}"
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _message.value = friendlyError(err, "Download failed.")
                }
            }
            _downloadingFileId.value = null
            _receiveBusy.value = false
        }
    }

    fun openExternalDrop(origin: String, dropId: String) {
        receiveLoadJob?.cancel()
        _externalInboxState.value = null
        clearPersonalInboxKeys(_personalInboxState.value)
        _personalInboxState.value = null
        clearOwnerInboxKeys(_ownerInbox.value)
        _ownerInbox.value = null
        _externalDrop.value = ExternalDropUploadState(origin = origin, dropId = dropId, isLoading = true)
        _selectedTab.value = SealTab.RECEIVE
        var job: Job? = null
        job = viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { clientFor(origin).getReceiveSession(dropId) }
            }.onSuccess { session ->
                val cur = _externalDrop.value
                if (cur != null && cur.dropId == dropId && cur.origin == origin && receiveLoadJob === job) {
                    _externalDrop.value = cur.copy(session = session, isLoading = false, error = null)
                }
            }.onFailure { err ->
                val cur = _externalDrop.value
                if (cur != null && cur.dropId == dropId && cur.origin == origin && receiveLoadJob === job) {
                    _externalDrop.value = cur.copy(
                        isLoading = false,
                        error = if (err is CancellationException) null else friendlyError(err, "Could not load drop."),
                    )
                }
            }
        }
        receiveLoadJob = job
    }

    fun setExternalDropFiles(uris: List<Uri>) {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val (name, size) = transfers.inspectFileName(uri)
                        SelectedFileItem(uri, name, size)
                    }.getOrNull()
                }
            }
            if (items.isEmpty()) {
                _message.value = "Could not access selected file(s)."
                return@launch
            }
            _externalDrop.value = _externalDrop.value?.copy(files = items, uploadedFilename = null, error = null)
        }
    }

    fun updateExternalDropNote(note: String) {
        _externalDrop.value = _externalDrop.value?.copy(note = note)
    }

    fun uploadExternalDrop() {
        if (_receiveBusy.value || activeTransfer.value != null) {
            _message.value = "Another transfer is already in progress."
            return
        }
        val current = _externalDrop.value ?: return
        if (current.files.isEmpty()) {
            _message.value = "Choose a file to upload into this drop."
            return
        }
        val scopedPlus = plusTokenFor(current.origin)
        _receiveBusy.value = true
        viewModelScope.launch {
            runCatching {
                transfers.uploadToReceiveDrop(
                    client = clientFor(current.origin),
                    dropId = current.dropId,
                    uris = current.files.map { it.uri },
                    note = current.note,
                    plusToken = scopedPlus,
                )
            }.onSuccess { filename ->
                _externalDrop.value = _externalDrop.value?.copy(
                    uploadedFilename = filename,
                    files = emptyList(),
                    note = "",
                    error = null,
                )
                _message.value = "Uploaded encrypted file to drop."
                runCatching {
                    withContext(Dispatchers.IO) { clientFor(current.origin).getReceiveSession(current.dropId) }
                }.onSuccess { refreshed ->
                    _externalDrop.value = _externalDrop.value?.copy(session = refreshed)
                }
            }.onFailure { err ->
                if (err !is CancellationException) {
                    val msg = friendlyError(err, "Upload failed.")
                    _externalDrop.value = _externalDrop.value?.copy(error = msg)
                    _message.value = msg
                }
            }
            _receiveBusy.value = false
        }
    }

    fun closeExternalDrop() {
        receiveLoadJob?.cancel()
        receiveLoadJob = null
        _externalDrop.value = null
    }

    // --- Open / Decrypt / Delete ---

    fun updateOpenInput(text: String) {
        _openInput.value = text
    }

    fun resetOpenState() {
        openLoadJob?.cancel()
        openLoadJob = null
        _openBusy.value = false
        _pendingSecretLink.value = null
        _openPreview.value?.clearKey()
        _openPreview.value = null
        _deleteState.value = null
    }

    fun handleIncomingUrlOrCode(raw: String, allowHandoff: Boolean = true) {
        val input = raw.trim()
        if (input.isEmpty()) return
        dismissTransientOverlaysForIntent()
        _openInput.value = input
        resetOpenState()

        val syncCode = if (allowHandoff) SealDropLinks.extractSyncCode(input) else null
        if (syncCode != null) {
            handleIncomingUrlOrCode(syncCode, allowHandoff = true)
            return
        }

        val handoff = if (allowHandoff) HandoffCrypto.parseHandoffCode(input) else null
        if (handoff != null) {
            _selectedTab.value = SealTab.OPEN
            _openBusy.value = true
            var job: Job? = null
            job = viewModelScope.launch {
                var resolved: String? = null
                try {
                    resolved = transfers.resolveHandoffCode(clientFor(), input)
                } catch (err: CancellationException) {
                    throw err
                } catch (err: Throwable) {
                    _message.value = friendlyError(err, "Invalid or expired handoff code.")
                } finally {
                    if (openLoadJob === job) {
                        _openBusy.value = false
                        openLoadJob = null
                    }
                }
                if (resolved != null) {
                    handleIncomingUrlOrCode(resolved, allowHandoff = false)
                }
            }
            openLoadJob = job
            return
        }

        val parsed = SealDropLinks.parse(input)
        if (parsed == null) {
            _selectedTab.value = SealTab.OPEN
            _message.value = "Unrecognized SealDrop link or handoff code."
            return
        }

        when (parsed) {
            is SealDropLink.Send -> {
                _selectedTab.value = SealTab.OPEN
                val rawKey = parsed.rawKey
                if (rawKey != null) {
                    loadSendPreview(parsed, rawKey)
                } else {
                    _pendingSecretLink.value = parsed
                }
            }
            is SealDropLink.Delete -> {
                _selectedTab.value = SealTab.OPEN
                loadDeleteStatus(parsed)
            }
            is SealDropLink.ReceiveDrop -> {
                openExternalDrop(parsed.origin, parsed.dropId)
            }
            is SealDropLink.Owner -> {
                val existing = vaultState.value.drops.firstOrNull { it.dropId == parsed.dropId }
                openOwnerInbox(
                    origin = parsed.origin,
                    dropId = parsed.dropId,
                    label = existing?.label ?: "Drop ${parsed.dropId.take(6)}",
                    privateKeyFragment = parsed.privateKeyFragment,
                    savedToVault = existing != null,
                )
            }
            is SealDropLink.InboxUpload -> {
                openExternalInbox(parsed.origin, parsed.inboxId, parsed.fingerprint)
            }
            is SealDropLink.InboxDomain -> {
                openDomainInbox(parsed.origin, parsed.domain)
            }
            is SealDropLink.InboxOwner -> {
                importPersonalInboxOwnerLink(parsed)
            }
            is SealDropLink.DirectP2P -> {
                startP2PReceive(parsed.origin, parsed.roomId, parsed.masterKey)
            }
            is SealDropLink.PairDevice -> {
                completeTwoWayPairing(parsed)
            }
        }
    }

    // --- Direct P2P ---

    fun startP2PSend(note: String) {
        if (_sendBusy.value || activeTransfer.value != null || p2pState.value.isActive) {
            _message.value = "Another transfer is already in progress."
            return
        }
        val uris = _sendFiles.value.map { it.uri }
        if (uris.isEmpty()) {
            _message.value = "Choose a file to send first."
            return
        }
        val state = vaultState.value
        val scopedPlus = plusTokenFor(state.serverUrl)
        _sendBusy.value = true
        viewModelScope.launch {
            runCatching {
                val prepared = transfers.prepareInput(uris, "Direct P2P", System.currentTimeMillis())
                val stagedFile = prepared.tempZipFile ?: withContext(Dispatchers.IO) {
                    val copy = File(app.cacheDir, "p2p_send_${UUID.randomUUID()}.tmp")
                    try {
                        val src = transfers.openUriStream(requireNotNull(prepared.singleUri))
                            ?: throw IllegalStateException("Unable to read selected file.")
                        src.use { input ->
                            FileOutputStream(copy).use { out -> input.copyTo(out) }
                        }
                        copy
                    } catch (err: Throwable) {
                        copy.delete()
                        throw err
                    }
                }
                p2pManager.startSend(
                    origin = state.serverUrl,
                    stagedFile = stagedFile,
                    displayName = prepared.displayName,
                    mimeType = prepared.mimeType,
                    note = note,
                    plusToken = scopedPlus,
                    ownsFile = true,
                )
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _message.value = err.message?.takeIf { it.isNotBlank() }
                        ?: app.getString(R.string.p2p_error_staging)
                }
            }
            _sendBusy.value = false
        }
    }

    fun startP2PReceive(origin: String, roomId: String, masterKey: ByteArray) {
        _selectedTab.value = SealTab.OPEN
        p2pManager.startReceive(origin = origin, roomId = roomId, masterKey = masterKey)
    }

    fun acceptP2PReceive() {
        p2pManager.acceptReceive()
    }

    fun cancelP2P() {
        p2pManager.cancel()
    }

    fun resetP2P(clearSendFiles: Boolean = false) {
        p2pManager.reset()
        if (clearSendFiles) {
            clearSendFiles()
        }
    }

    fun openSavedPersonalInboxById(inboxId: String) {
        dismissTransientOverlaysForIntent()
        val entry = vaultState.value.personalInboxes.firstOrNull { it.inboxId == inboxId }
        if (entry != null) {
            openSavedPersonalInbox(entry)
        } else {
            _selectedTab.value = SealTab.RECEIVE
        }
    }

    fun unlockPendingSend(secret: String, onSuccess: (() -> Unit)? = null) {
        val link = _pendingSecretLink.value ?: return
        val wrapped = link.wrappedKey ?: return
        val salt = link.salt ?: return
        val iv = link.iv ?: return
        _openBusy.value = true
        viewModelScope.launch {
            val keyResult = withContext(Dispatchers.Default) {
                runCatching {
                    if (link.isAccessCode) {
                        PassphraseCrypto.unwrapKeyWithAccessCode(wrapped, secret, salt, iv)
                    } else {
                        PassphraseCrypto.unwrapKeyWithPassphrase(wrapped, secret, salt, iv)
                    }
                }
            }
            keyResult.onSuccess { key ->
                onSuccess?.invoke()
                loadSendPreview(link, key)
            }.onFailure {
                _openBusy.value = false
                _message.value = if (link.isAccessCode) "Wrong access code." else "Wrong passphrase."
            }
        }
    }

    private fun loadSendPreview(link: SealDropLink.Send, fileKey: ByteArray) {
        openLoadJob?.cancel()
        _openBusy.value = true
        var job: Job? = null
        job = viewModelScope.launch {
            try {
                val metaResp = withContext(Dispatchers.IO) {
                    clientFor(link.origin).getSendMetadata(link.fileId)
                }
                val decryptedMeta = withContext(Dispatchers.Default) {
                    CryptoEngine.decryptMetadata(
                        Base64Url.decode(metaResp.encryptedMetadata),
                        fileKey,
                        Base64Url.decode(metaResp.metadataIv),
                    )
                }
                val preview = OpenSendPreview(
                    link = link,
                    metadata = decryptedMeta,
                    fileKey = fileKey,
                    fileIv = metaResp.fileIv,
                    expiresAt = metaResp.expiresAt,
                    remainingDownloads = metaResp.remainingDownloads,
                )
                if (openLoadJob === job) {
                    _pendingSecretLink.value = null
                    _openPreview.value?.clearKey()
                    _openPreview.value = preview
                } else {
                    preview.clearKey()
                }
            } catch (err: CancellationException) {
                fileKey.fill(0)
                throw err
            } catch (err: Throwable) {
                fileKey.fill(0)
                if (openLoadJob === job) {
                    _message.value = friendlyError(err, "Could not load file metadata.")
                }
            } finally {
                if (openLoadJob === job) {
                    _openBusy.value = false
                    openLoadJob = null
                }
            }
        }
        openLoadJob = job
    }

    fun downloadPreviewFile() {
        if (_openBusy.value || activeTransfer.value != null) {
            _message.value = "Another transfer is already in progress."
            return
        }
        val preview = _openPreview.value ?: return
        _openBusy.value = true
        viewModelScope.launch {
            runCatching {
                transfers.downloadSendFile(
                    client = clientFor(preview.link.origin),
                    link = preview.link,
                    fileKey = preview.fileKey,
                    metadata = preview.metadata,
                    fileIvB64 = preview.fileIv,
                )
            }.onSuccess { saved ->
                _lastDownload.value = saved
                _message.value = "Saved verified file: ${saved.filename}"
                if (preview.remainingDownloads <= 1) {
                    preview.clearKey()
                    _openPreview.value = null
                } else {
                    _openPreview.value = preview.copy(remainingDownloads = preview.remainingDownloads - 1)
                }
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _message.value = friendlyError(err, "Download failed.")
                }
            }
            _openBusy.value = false
        }
    }

    fun dismissLastDownload() {
        _lastDownload.value = null
    }

    private fun loadDeleteStatus(link: SealDropLink.Delete) {
        openLoadJob?.cancel()
        _deleteState.value = DeleteLinkState(link = link, isLoading = true)
        var job: Job? = null
        job = viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    clientFor(link.origin).getSendStatus(link.fileId, link.deleteToken)
                }
            }.onSuccess { status ->
                if (openLoadJob === job) {
                    _deleteState.value = DeleteLinkState(link = link, status = status)
                }
            }.onFailure { err ->
                if (openLoadJob === job) {
                    _deleteState.value = DeleteLinkState(
                        link = link,
                        error = if (err is CancellationException) null else friendlyError(err, "Could not check status."),
                    )
                }
            }
        }
        openLoadJob = job
    }

    fun revokeDeleteLink() {
        val current = _deleteState.value ?: return
        _deleteState.value = current.copy(isLoading = true, error = null)
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    clientFor(current.link.origin).deleteSend(current.link.fileId, current.link.deleteToken)
                }
            }.onSuccess {
                _deleteState.value = current.copy(isLoading = false, deleted = true)
                if (!vaultLoadFailed.value) {
                    runCatching { vault.removeSend(current.link.fileId) }.getOrNull()
                }
                _message.value = "File deleted and link revoked."
            }.onFailure { err ->
                _deleteState.value = current.copy(
                    isLoading = false,
                    error = friendlyError(err, "Delete failed."),
                )
            }
        }
    }

    // --- Settings ---

    fun saveServerUrl(raw: String) {
        ServerUrlValidator.normalize(raw)
            .onSuccess { normalized ->
                if (safeVaultWrite { vault.updateServerUrl(normalized) }) {
                    _plusStatus.value = null
                    _settingsFeedback.value = "Server updated to $normalized."
                }
            }
            .onFailure { err ->
                _settingsFeedback.value = err.message ?: "Invalid server URL."
            }
    }

    fun verifyAndSavePlusToken(rawToken: String, onSuccess: (() -> Unit)? = null) {
        val token = rawToken.trim()
        if (token.isEmpty()) {
            _settingsFeedback.value = "Paste your sdp_v1 Plus token first."
            return
        }
        val origin = vaultState.value.serverUrl
        _settingsBusy.value = true
        _settingsFeedback.value = null
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { clientFor(origin).getPlusStatus(token) }
            }.onSuccess { status ->
                _plusStatus.value = status
                if (status.active) {
                    if (safeVaultWrite { vault.updatePlusToken(token, origin) }) {
                        _settingsFeedback.value = "SealDrop Plus verified and stored in Keystore."
                        onSuccess?.invoke()
                    }
                } else {
                    val reasonSuffix = status.reason?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                    _settingsFeedback.value = "Token is not active$reasonSuffix."
                }
            }.onFailure { err ->
                _settingsFeedback.value = friendlyError(err, "Could not verify Plus token.")
            }
            _settingsBusy.value = false
        }
    }

    fun clearPlusToken() {
        if (safeVaultWrite { vault.updatePlusToken(null) }) {
            _plusStatus.value = null
            _settingsFeedback.value = "Plus token removed."
        }
    }

    fun setFlagSecure(enabled: Boolean) {
        safeVaultWrite { vault.updateFlagSecure(enabled) }
    }

    fun setRememberRecentSends(enabled: Boolean) {
        safeVaultWrite { vault.updateRememberRecentSends(enabled) }
    }

    fun setLanDiscoveryEnabled(enabled: Boolean) {
        if (safeVaultWrite { vault.setLanDiscoveryEnabled(enabled) }) {
            syncLanRuntime()
        }
    }

    fun onAppForeground() {
        isForeground = true
        syncLanRuntime()
        pollPersonalInboxSummaries()
        startKnockPollingLoop()
    }

    fun onAppBackground() {
        isForeground = false
        knockPollJob?.cancel()
        knockPollJob = null
        dismissIncomingKnockLocally()
        lanDiscovery.stop()
        if (!lanDirectTransfer.transferState.value.isActive) {
            lanDirectTransfer.stopServer()
        }
    }

    private fun dismissIncomingKnockLocally() {
        knockAutoDismissJob?.cancel()
        knockAutoDismissJob = null
        _incomingKnock.value = null
    }

    private fun syncLanRuntime() {
        val state = vaultState.value
        if (isForeground && state.lanDiscoveryEnabled) {
            val port = lanDirectTransfer.startServer { vaultState.value.personalInboxes }
            lanDiscovery.updateState(
                enabled = true,
                ownInbox = state.personalInboxes.firstOrNull(),
                listenPort = port,
                pairedTargets = state.pairedTargets,
            )
        } else {
            lanDiscovery.stop()
            if (!lanDirectTransfer.transferState.value.isActive) {
                lanDirectTransfer.stopServer()
            }
        }
    }

    private fun startKnockPollingLoop() {
        if (knockPollJob?.isActive == true) return
        if (!isForeground || vaultState.value.personalInboxes.isEmpty()) return
        knockPollJob = viewModelScope.launch {
            while (isActive && isForeground) {
                val inboxes = vaultState.value.personalInboxes
                if (inboxes.isEmpty()) break
                pollIncomingKnocksOnce(inboxes)
                delay(KNOCK_POLL_INTERVAL_MS)
            }
        }
    }

    private suspend fun pollIncomingKnocksOnce(inboxes: List<VaultInboxEntry>) {
        if (p2pManager.state.value.isActive || lanDirectTransfer.transferState.value.isActive) {
            return
        }
        val currentKnock = _incomingKnock.value
        if (currentKnock != null) {
            val expired = currentKnock.expiresAtMs?.let { System.currentTimeMillis() >= it } == true
            if (expired) {
                dismissedKnockIds.add(currentKnock.knockId)
                dismissIncomingKnockLocally()
            } else {
                val ownerInbox = inboxes.firstOrNull { it.inboxId == currentKnock.inboxId }
                if (ownerInbox == null) {
                    dismissIncomingKnockLocally()
                } else {
                    val resp = runCatching {
                        withContext(Dispatchers.IO) {
                            clientFor(ownerInbox.origin).getInboxOwnerKnocks(ownerInbox.inboxId, ownerInbox.ownerToken)
                        }
                    }.getOrNull()
                    if (resp != null && resp.knocks.none { it.knockId == currentKnock.knockId }) {
                        dismissIncomingKnockLocally()
                    }
                }
            }
            if (_incomingKnock.value != null) return
        }
        for (entry in inboxes) {
            val resp = runCatching {
                withContext(Dispatchers.IO) {
                    clientFor(entry.origin).getInboxOwnerKnocks(entry.inboxId, entry.ownerToken)
                }
            }.getOrNull() ?: continue
            val nowMs = System.currentTimeMillis()
            for (knock in resp.knocks) {
                if (knock.knockId in dismissedKnockIds) continue
                val expiresAtMs = runCatching { Instant.parse(knock.expiresAt).toEpochMilli() }.getOrNull()
                if (expiresAtMs != null && expiresAtMs <= nowMs) {
                    dismissedKnockIds.add(knock.knockId)
                    continue
                }
                val decrypted = runCatching {
                    P2PKnockCrypto.decrypt(
                        knock = EncryptedP2PKnock(
                            keyExchange = knock.keyExchange,
                            kemCiphertext = knock.kemCiphertext,
                            wrappedKey = knock.wrappedKey,
                            wrappedKeyIv = knock.wrappedKeyIv,
                            encryptedPayload = knock.encryptedPayload,
                            payloadIv = knock.payloadIv,
                        ),
                        inboxId = entry.inboxId,
                        ownerPrivateKeyFragment = entry.secretKeyFragment,
                    )
                }.getOrNull() ?: continue
                if (p2pManager.state.value.isActive || lanDirectTransfer.transferState.value.isActive || !isForeground) {
                    return
                }
                _incomingKnock.value = IncomingKnockBanner(
                    knockId = knock.knockId,
                    inboxId = entry.inboxId,
                    inboxName = entry.displayName,
                    origin = entry.origin,
                    ownerToken = entry.ownerToken,
                    payload = decrypted,
                    expiresAtMs = expiresAtMs,
                )
                knockAutoDismissJob?.cancel()
                knockAutoDismissJob = if (expiresAtMs != null) {
                    val delayMs = (expiresAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
                    val knockId = knock.knockId
                    viewModelScope.launch {
                        delay(delayMs)
                        if (_incomingKnock.value?.knockId == knockId) {
                            dismissedKnockIds.add(knockId)
                            _incomingKnock.value = null
                        }
                    }
                } else {
                    null
                }
                return
            }
        }
    }

    fun acceptIncomingBeam() {
        val banner = _incomingBeam.value ?: return
        if (banner.isLan) {
            lanDirectTransfer.acceptIncoming()
            return
        }
        val knock = banner.knock ?: return
        dismissedKnockIds.add(knock.knockId)
        dismissIncomingKnockLocally()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { clientFor(knock.origin).deleteInboxKnock(knock.inboxId, knock.knockId, knock.ownerToken) }
        }
        val masterKey = runCatching { Base64Url.decode(knock.payload.masterKey) }.getOrNull()
        if (masterKey == null || masterKey.size != 32) {
            _message.value = app.getString(R.string.mesh_knock_invalid_msg)
            return
        }
        autoAcceptP2PRoomId = knock.payload.roomId
        startP2PReceive(knock.origin, knock.payload.roomId, masterKey)
    }

    fun declineIncomingBeam() {
        val banner = _incomingBeam.value ?: return
        if (banner.isLan) {
            lanDirectTransfer.declineIncoming()
            return
        }
        val knock = banner.knock ?: return
        dismissedKnockIds.add(knock.knockId)
        dismissIncomingKnockLocally()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { clientFor(knock.origin).deleteInboxKnock(knock.inboxId, knock.knockId, knock.ownerToken) }
        }
    }

    // ─── Two-Way Pairing & Same-Inbox Sync (100% Free Tier) ──────────────────

    fun startTwoWayPairing(sourceInbox: VaultInboxEntry? = null) {
        if (!ensureVaultWritable()) return
        val inbox = sourceInbox ?: vaultState.value.personalInboxes.firstOrNull()
        if (inbox == null) {
            _message.value = app.getString(R.string.mesh_pair_need_inbox)
            return
        }
        pairPollJob?.cancel()
        _twoWayPairHost.value = TwoWayPairHostState(
            sourceInboxName = inbox.displayName,
            isLoading = true,
        )
        pairPollJob = viewModelScope.launch {
            val pairKey = PairCrypto.generatePairKey()
            try {
                val infoA = PairDeviceInfo(
                    inboxId = inbox.inboxId,
                    displayName = inbox.displayName,
                    publicKey = inbox.publicKey,
                    fingerprint = inbox.fingerprint,
                    origin = inbox.origin,
                    requiresPin = inbox.requiresPin,
                )
                val offer = PairCrypto.encryptOffer(infoA, pairKey)
                val client = clientFor(inbox.origin)
                val created = withContext(Dispatchers.IO) {
                    client.createPairSession(
                        PairCreateRequest(
                            encryptedOffer = offer.ciphertext,
                            offerIv = offer.iv,
                        ),
                    )
                }
                val shareUrl = SealDropLinks.buildPairLink(created.pairId, pairKey, inbox.origin)
                _twoWayPairHost.value = TwoWayPairHostState(
                    pairId = created.pairId,
                    hostToken = created.hostToken,
                    shareUrl = shareUrl,
                    expiresAt = created.expiresAt,
                    sourceInboxName = inbox.displayName,
                )
                while (isActive) {
                    delay(PAIR_POLL_INTERVAL_MS)
                    val status = runCatching {
                        withContext(Dispatchers.IO) {
                            client.getPairSessionStatus(created.pairId, created.hostToken)
                        }
                    }.getOrElse { err ->
                        if (err is SealDropApiException && (err.statusCode == 404 || err.statusCode == 410)) {
                            _twoWayPairHost.value = _twoWayPairHost.value?.copy(
                                error = app.getString(R.string.mesh_pair_expired),
                            )
                            return@launch
                        }
                        continue
                    }
                    if (!status.completed) continue
                    val encReply = status.encryptedReply
                    val replyIv = status.replyIv
                    if (encReply.isNullOrBlank() || replyIv.isNullOrBlank()) {
                        _twoWayPairHost.value = _twoWayPairHost.value?.copy(
                            error = app.getString(R.string.mesh_pair_failed),
                        )
                        return@launch
                    }
                    val peerInfo = runCatching { PairCrypto.decryptReply(encReply, replyIv, pairKey) }
                        .getOrElse {
                            _twoWayPairHost.value = _twoWayPairHost.value?.copy(
                                error = app.getString(R.string.mesh_pair_failed),
                            )
                            return@launch
                        }
                    if (!PairCrypto.verifyDeviceInfo(peerInfo)) {
                        _twoWayPairHost.value = _twoWayPairHost.value?.copy(
                            error = app.getString(R.string.mesh_pair_fp_mismatch),
                        )
                        return@launch
                    }
                    val target = VaultPairedTarget(
                        inboxId = peerInfo.inboxId.lowercase(),
                        displayName = peerInfo.displayName,
                        origin = peerInfo.origin.trimEnd('/'),
                        publicKey = peerInfo.publicKey,
                        fingerprint = peerInfo.fingerprint,
                        publicUrl = SealDropLinks.buildInboxLink(
                            peerInfo.inboxId.lowercase(),
                            peerInfo.fingerprint,
                            peerInfo.origin.trimEnd('/'),
                        ),
                        requiresPin = peerInfo.requiresPin,
                        pairedAtEpochMs = System.currentTimeMillis(),
                    )
                    if (!safeVaultWrite { vault.addOrUpdatePairedTarget(target) }) {
                        _twoWayPairHost.value = _twoWayPairHost.value?.copy(
                            error = app.getString(R.string.vault_load_failed_banner),
                        )
                        return@launch
                    }
                    syncLanRuntime()
                    _twoWayPairHost.value = _twoWayPairHost.value?.copy(
                        completed = true,
                        pairedDeviceName = peerInfo.displayName,
                        error = null,
                    )
                    _message.value = app.getString(R.string.mesh_pair_success, peerInfo.displayName)
                    return@launch
                }
            } catch (err: CancellationException) {
                throw err
            } catch (err: Throwable) {
                _twoWayPairHost.value = TwoWayPairHostState(
                    sourceInboxName = inbox.displayName,
                    error = friendlyError(err, app.getString(R.string.mesh_pair_failed)),
                )
            } finally {
                pairKey.fill(0)
            }
        }
    }

    fun cancelTwoWayPairing() {
        pairPollJob?.cancel()
        pairPollJob = null
        _twoWayPairHost.value = null
    }

    fun completeTwoWayPairing(link: SealDropLink.PairDevice) {
        if (!ensureVaultWritable()) return
        if (pairCompleteJob?.isActive == true) return
        val ownInbox = vaultState.value.personalInboxes.firstOrNull()
        if (ownInbox == null) {
            pendingPairLink?.pairKey?.fill(0)
            pendingPairLink = link.copy(pairKey = link.pairKey.copyOf())
            _openInput.value = ""
            _selectedTab.value = SealTab.RECEIVE
            _message.value = app.getString(R.string.mesh_pair_pending_after_inbox)
            return
        }
        _openInput.value = ""
        _receiveBusy.value = true
        _openBusy.value = true
        val pairKey = link.pairKey.copyOf()
        var job: Job? = null
        job = viewModelScope.launch {
            try {
                val client = clientFor(link.origin)
                val session = withContext(Dispatchers.IO) { client.getPairSession(link.pairId) }
                val offerInfo = PairCrypto.decryptOffer(session.encryptedOffer, session.offerIv, pairKey)
                if (!PairCrypto.verifyDeviceInfo(offerInfo)) {
                    _message.value = app.getString(R.string.mesh_pair_fp_mismatch)
                    return@launch
                }
                if (offerInfo.inboxId.equals(ownInbox.inboxId, ignoreCase = true)) {
                    _message.value = app.getString(R.string.mesh_pair_self_rejected)
                    return@launch
                }
                val ownInfo = PairDeviceInfo(
                    inboxId = ownInbox.inboxId,
                    displayName = ownInbox.displayName,
                    publicKey = ownInbox.publicKey,
                    fingerprint = ownInbox.fingerprint,
                    origin = ownInbox.origin,
                    requiresPin = ownInbox.requiresPin,
                )
                val reply = PairCrypto.encryptReply(ownInfo, pairKey)
                withContext(Dispatchers.IO) {
                    client.completePairSession(
                        link.pairId,
                        PairCompleteRequest(
                            encryptedReply = reply.ciphertext,
                            replyIv = reply.iv,
                        ),
                    )
                }
                val target = VaultPairedTarget(
                    inboxId = offerInfo.inboxId.lowercase(),
                    displayName = offerInfo.displayName,
                    origin = offerInfo.origin.trimEnd('/'),
                    publicKey = offerInfo.publicKey,
                    fingerprint = offerInfo.fingerprint,
                    publicUrl = SealDropLinks.buildInboxLink(
                        offerInfo.inboxId.lowercase(),
                        offerInfo.fingerprint,
                        offerInfo.origin.trimEnd('/'),
                    ),
                    requiresPin = offerInfo.requiresPin,
                    pairedAtEpochMs = System.currentTimeMillis(),
                )
                if (!safeVaultWrite { vault.addOrUpdatePairedTarget(target) }) return@launch
                syncLanRuntime()
                _message.value = app.getString(R.string.mesh_pair_success, offerInfo.displayName)
            } catch (err: CancellationException) {
                throw err
            } catch (err: Throwable) {
                _message.value = friendlyError(err, app.getString(R.string.mesh_pair_failed))
            } finally {
                pairKey.fill(0)
                if (pairCompleteJob === job) {
                    _receiveBusy.value = false
                    _openBusy.value = false
                    pairCompleteJob = null
                }
            }
        }
        pairCompleteJob = job
    }

    private fun maybeCompletePendingPair() {
        val pending = pendingPairLink ?: return
        pendingPairLink = null
        try {
            completeTwoWayPairing(pending)
        } finally {
            pending.pairKey.fill(0)
        }
    }

    fun startInboxOwnerSyncCode(sourceInbox: VaultInboxEntry? = null) {
        val inbox = sourceInbox ?: vaultState.value.personalInboxes.firstOrNull()
        if (inbox == null) {
            val msg = app.getString(R.string.mesh_pair_need_inbox)
            _inboxSyncError.value = msg
            _message.value = msg
            return
        }
        if (_inboxSyncBusy.value) return
        inboxSyncJob?.cancel()
        _inboxSyncBusy.value = true
        _inboxSyncError.value = null
        _inboxSyncShare.value = null
        var job: Job? = null
        job = viewModelScope.launch {
            try {
                val outcome = transfers.createHandoffCode(clientFor(inbox.origin), inbox.ownerUrl)
                _inboxSyncShare.value = InboxSyncShareState(
                    inboxName = inbox.displayName,
                    code = outcome.code,
                    deepLink = SealDropLinks.buildSyncLink(outcome.code),
                    expiresAt = outcome.expiresAt,
                )
            } catch (err: CancellationException) {
                throw err
            } catch (err: Throwable) {
                _inboxSyncError.value = friendlyError(err, app.getString(R.string.mesh_sync_failed))
            } finally {
                if (inboxSyncJob === job) {
                    _inboxSyncBusy.value = false
                    inboxSyncJob = null
                }
            }
        }
        inboxSyncJob = job
    }

    fun clearInboxSyncShare() {
        inboxSyncJob?.cancel()
        inboxSyncJob = null
        _inboxSyncBusy.value = false
        _inboxSyncError.value = null
        _inboxSyncShare.value = null
    }

    // ─── Beam to Paired Target (Direct LAN or P2P Knock + Inbox Fallback) ────

    fun startBeamToPairedTarget(
        target: VaultPairedTarget,
        senderName: String = "",
        note: String = "",
        uploadPin: String = "",
    ) {
        if (_sendBusy.value || activeTransfer.value != null || p2pState.value.isActive || lanDirectTransfer.transferState.value.isActive) {
            _message.value = "Another transfer is already in progress."
            return
        }
        val uris = _sendFiles.value.map { it.uri }
        if (uris.isEmpty()) {
            _message.value = "Choose a file to send first."
            return
        }
        val nearby = nearbyDevices.value[target.inboxId]
        val state = vaultState.value
        val scopedPlus = plusTokenFor(target.origin)
        _selectedTab.value = SealTab.SEND
        _sendBusy.value = true

        viewModelScope.launch {
            try {
                val prepared = transfers.prepareInput(uris, target.displayName, System.currentTimeMillis())
                val stagedFile = prepared.tempZipFile ?: withContext(Dispatchers.IO) {
                    val copy = File(app.cacheDir, "beam_send_${UUID.randomUUID()}.tmp")
                    try {
                        val src = transfers.openUriStream(requireNotNull(prepared.singleUri))
                            ?: throw IllegalStateException("Unable to read selected file.")
                        src.use { input ->
                            FileOutputStream(copy).use { out -> input.copyTo(out) }
                        }
                        copy
                    } catch (err: Throwable) {
                        copy.delete()
                        throw err
                    }
                }

                if (nearby != null) {
                    _activeBeam.value = ActiveBeamState(
                        target = target,
                        mode = "lan",
                        filename = prepared.displayName,
                        sizeBytes = prepared.sizeBytes,
                        senderName = senderName,
                        note = note,
                        uploadPin = uploadPin,
                        canFallback = true,
                        statusText = app.getString(R.string.mesh_lan_sending_status, target.displayName),
                    )
                    lanDirectTransfer.sendFile(
                        host = nearby.host,
                        port = nearby.port,
                        targetInboxId = target.inboxId,
                        targetPublicKey = target.publicKey,
                        stagedFile = stagedFile,
                        displayName = prepared.displayName,
                        mimeType = prepared.mimeType,
                        senderName = senderName,
                        note = note,
                        ownsFile = true,
                    ) { ok ->
                        if (ok) {
                            _activeBeam.value = null
                            clearSendFiles()
                            _message.value = app.getString(R.string.mesh_lan_sent_msg, target.displayName)
                        } else if (_activeBeam.value?.mode == "lan") {
                            val errMsg = (lanDirectTransfer.transferState.value.phase as? LanTransferPhase.Failed)?.message
                                ?: app.getString(R.string.mesh_lan_failed_msg)
                            _activeBeam.value = _activeBeam.value?.copy(error = errMsg, statusText = null)
                        }
                    }
                } else {
                    _activeBeam.value = ActiveBeamState(
                        target = target,
                        mode = "knock",
                        countdownSeconds = KNOCK_TIMEOUT_SECONDS,
                        filename = prepared.displayName,
                        sizeBytes = prepared.sizeBytes,
                        senderName = senderName,
                        note = note,
                        uploadPin = uploadPin,
                        canFallback = true,
                        statusText = app.getString(R.string.mesh_knocking_status, target.displayName),
                    )
                    p2pManager.startSend(
                        origin = target.origin,
                        stagedFile = stagedFile,
                        displayName = prepared.displayName,
                        mimeType = prepared.mimeType,
                        note = note,
                        plusToken = scopedPlus,
                        ownsFile = true,
                        onRoomCreated = { roomId, masterKeyB64 ->
                            val payload = P2PKnockPayload(
                                roomId = roomId,
                                masterKey = masterKeyB64,
                                filename = prepared.displayName,
                                mimeType = prepared.mimeType,
                                sizeBytes = prepared.sizeBytes,
                                senderName = senderName.trim().takeIf { it.isNotEmpty() }?.take(80),
                                note = note.trim().takeIf { it.isNotEmpty() }?.take(1000),
                            )
                            val encrypted = P2PKnockCrypto.encrypt(payload, target.inboxId, target.publicKey)
                            val targetClient = clientFor(target.origin)
                            val (turnstileToken, grant) = transfers.resolveP2PUploadAuth(
                                client = targetClient,
                                origin = target.origin,
                                plusToken = scopedPlus,
                            )
                            try {
                                withContext(Dispatchers.IO) {
                                    targetClient.sendInboxKnock(
                                        inboxId = target.inboxId,
                                        body = InboxKnockRequest(
                                            keyExchange = encrypted.keyExchange,
                                            kemCiphertext = encrypted.kemCiphertext,
                                            wrappedKey = encrypted.wrappedKey,
                                            wrappedKeyIv = encrypted.wrappedKeyIv,
                                            encryptedPayload = encrypted.encryptedPayload,
                                            payloadIv = encrypted.payloadIv,
                                            turnstileToken = turnstileToken,
                                        ),
                                        pin = uploadPin.trim().takeIf { it.isNotEmpty() },
                                        authGrant = grant,
                                        plusToken = scopedPlus,
                                    )
                                }
                            } catch (err: Throwable) {
                                val msg = friendlyError(err, app.getString(R.string.mesh_knock_failed_msg))
                                _activeBeam.value = _activeBeam.value?.copy(error = msg, statusText = null)
                                throw err
                            }
                            startKnockCountdown()
                        },
                    )
                }
            } catch (err: CancellationException) {
                throw err
            } catch (err: Throwable) {
                val msg = friendlyError(err, app.getString(R.string.mesh_beam_failed_msg))
                _activeBeam.value = _activeBeam.value?.copy(error = msg, statusText = null)
                _message.value = msg
            } finally {
                _sendBusy.value = false
            }
        }
    }

    private fun startKnockCountdown() {
        knockCountdownJob?.cancel()
        knockCountdownJob = viewModelScope.launch {
            var remaining = KNOCK_TIMEOUT_SECONDS
            while (isActive && remaining > 0) {
                val beam = _activeBeam.value ?: return@launch
                if (beam.mode != "knock") return@launch
                _activeBeam.value = beam.copy(countdownSeconds = remaining)
                delay(1_000L)
                remaining -= 1
                val phase = p2pManager.state.value.phase
                if (phase !is P2PPhase.CreatingRoom && phase !is P2PPhase.WaitingForPeer) {
                    return@launch
                }
            }
            if (_activeBeam.value?.mode == "knock") {
                fallbackBeamToInbox()
            }
        }
    }

    fun fallbackBeamToInbox() {
        val beam = _activeBeam.value ?: return
        val uris = _sendFiles.value.map { it.uri }
        if (uris.isEmpty()) {
            cancelActiveBeam()
            return
        }
        knockCountdownJob?.cancel()
        knockCountdownJob = null
        fallbackBeamJob?.cancel()
        fallbackBeamJob = null
        if (p2pManager.state.value.isActive) p2pManager.reset()
        if (lanDirectTransfer.transferState.value.isActive) lanDirectTransfer.cancelTransfer()
        lanDirectTransfer.resetState()

        _activeBeam.value = beam.copy(
            mode = "fallback",
            canFallback = false,
            error = null,
            statusText = app.getString(R.string.mesh_sending_inbox_fallback),
        )
        _sendBusy.value = true
        var job: Job? = null
        job = viewModelScope.launch {
            try {
                runCatching {
                    val client = clientFor(beam.target.origin)
                    val info = transfers.loadPersonalInboxPublicInfo(client, beam.target.inboxId)
                    transfers.uploadToPersonalInbox(
                        client = client,
                        origin = beam.target.origin,
                        inboxId = beam.target.inboxId,
                        info = info,
                        pinnedFingerprint = beam.target.fingerprint,
                        uris = uris,
                        senderName = beam.senderName,
                        note = beam.note,
                        uploadPin = beam.uploadPin,
                        plusToken = plusTokenFor(beam.target.origin),
                    )
                }.onSuccess {
                    _activeBeam.value = null
                    clearSendFiles()
                    _message.value = app.getString(R.string.mesh_fallback_delivered_msg, beam.target.displayName)
                }.onFailure { err ->
                    if (err is CancellationException) {
                        _activeBeam.value = null
                    } else {
                        val msg = friendlyError(err, app.getString(R.string.mesh_beam_failed_msg))
                        _activeBeam.value = _activeBeam.value?.copy(error = msg, statusText = null)
                        _message.value = msg
                    }
                }
            } finally {
                if (fallbackBeamJob === job) {
                    _sendBusy.value = false
                    fallbackBeamJob = null
                }
            }
        }
        fallbackBeamJob = job
    }

    fun sendStagedFilesToInbox(target: VaultPairedTarget, senderName: String = "", note: String = "", uploadPin: String = "") {
        val uris = _sendFiles.value.map { it.uri }
        if (uris.isEmpty()) {
            openPairedTarget(target)
            return
        }
        _activeBeam.value = ActiveBeamState(
            target = target,
            mode = "fallback",
            senderName = senderName,
            note = note,
            uploadPin = uploadPin,
            canFallback = false,
        )
        fallbackBeamToInbox()
    }

    fun cancelActiveBeam() {
        val beamMode = _activeBeam.value?.mode
        knockCountdownJob?.cancel()
        knockCountdownJob = null
        fallbackBeamJob?.cancel()
        fallbackBeamJob = null
        if (beamMode == "fallback" || beamMode == "knock") {
            transfers.cancelCurrentTransfer()
        }
        if (beamMode == "knock" || p2pManager.state.value.isActive) {
            p2pManager.reset()
        }
        if (beamMode == "lan" || lanDirectTransfer.transferState.value.isActive) {
            lanDirectTransfer.cancelTransfer()
            lanDirectTransfer.resetState()
        }
        _sendBusy.value = false
        _activeBeam.value = null
    }

    fun wipeVault() {
        val secretUris = _sendFiles.value.map { it.uri }
        if (secretUris.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) { transfers.cleanupSecretTempUris(secretUris) }
        }
        clearOwnerInboxKeys(_ownerInbox.value)
        clearPersonalInboxKeys(_personalInboxState.value)
        _openPreview.value?.clearKey()
        openLoadJob?.cancel()
        openLoadJob = null
        receiveLoadJob?.cancel()
        receiveLoadJob = null
        pairPollJob?.cancel()
        pairCompleteJob?.cancel()
        pairCompleteJob = null
        pendingPairLink?.pairKey?.fill(0)
        pendingPairLink = null
        inboxSyncJob?.cancel()
        inboxSyncJob = null
        fallbackBeamJob?.cancel()
        fallbackBeamJob = null
        knockPollJob?.cancel()
        knockAutoDismissJob?.cancel()
        knockAutoDismissJob = null
        knockCountdownJob?.cancel()
        lanDiscovery.stop()
        lanDirectTransfer.stopAll()
        vault.wipeAll()
        _plusStatus.value = null
        _ownerInbox.value = null
        _personalInboxState.value = null
        _personalInboxFeedback.value = null
        _externalInboxState.value = null
        _twoWayPairHost.value = null
        _inboxSyncShare.value = null
        _inboxSyncBusy.value = false
        _inboxSyncError.value = null
        _activeBeam.value = null
        _incomingKnock.value = null
        dismissedKnockIds.clear()
        _unreadInboxCounts.value = emptyMap()
        inboxPollPrefs.edit().clear().apply()
        InboxPollScheduler.syncSchedule(app, hasInboxes = false)
        p2pManager.reset()
        _openPreview.value = null
        _settingsFeedback.value = "Encrypted vault wiped."
        _message.value = "Encrypted vault wiped."
    }

    // ─── Personal Sealed Inbox Actions ───────────────────────────────────────

    private fun clearPersonalInboxKeys(state: OpenPersonalInboxState?) {
        state?.files?.forEach { it.clearKey() }
    }

    fun createPersonalInbox(displayName: String, uploadPin: String, onSuccess: () -> Unit = {}) {
        if (!ensureVaultWritable()) return
        if (_receiveBusy.value || activeTransfer.value != null) {
            _message.value = "Another transfer is already in progress."
            return
        }
        val origin = vaultState.value.serverUrl
        val isPlus = plusTokenFor(origin) != null
        val maxInboxes = if (isPlus) 5 else 1
        if (vaultState.value.personalInboxes.size >= maxInboxes) {
            _message.value = if (isPlus) {
                "Maximum of 5 Personal Sealed Inboxes reached."
            } else {
                "Free tier includes 1 Personal Sealed Inbox. Add a SealDrop Plus token for up to 5."
            }
            return
        }
        _receiveBusy.value = true
        viewModelScope.launch {
            var created = false
            try {
                runCatching {
                    transfers.createPersonalInbox(
                        client = clientFor(origin),
                        origin = origin,
                        displayName = displayName,
                        uploadPin = uploadPin,
                        plusToken = plusTokenFor(origin),
                    )
                }.onSuccess { entry ->
                    if (!safeVaultWrite { vault.addOrUpdateInbox(entry) }) return@onSuccess
                    InboxPollScheduler.syncSchedule(app, vaultState.value.personalInboxes.isNotEmpty())
                    syncLanRuntime()
                    startKnockPollingLoop()
                    openSavedPersonalInbox(entry)
                    _message.value = "Personal Sealed Inbox created."
                    onSuccess()
                    created = true
                }.onFailure { err ->
                    if (err !is CancellationException) {
                        _message.value = friendlyError(err, "Could not create personal inbox.")
                    }
                }
            } finally {
                _receiveBusy.value = false
            }
            if (created) maybeCompletePendingPair()
        }
    }

    fun importPersonalInboxOwnerLink(link: SealDropLink.InboxOwner, onSuccess: () -> Unit = {}) {
        if (!ensureVaultWritable()) return
        _selectedTab.value = SealTab.RECEIVE
        _receiveBusy.value = true
        viewModelScope.launch {
            var imported = false
            try {
                runCatching {
                    transfers.importPersonalInboxOwnerLink(clientFor(link.origin), link)
                }.onSuccess { entry ->
                    if (!safeVaultWrite { vault.addOrUpdateInbox(entry) }) return@onSuccess
                    InboxPollScheduler.syncSchedule(app, vaultState.value.personalInboxes.isNotEmpty())
                    syncLanRuntime()
                    startKnockPollingLoop()
                    openSavedPersonalInbox(entry)
                    _message.value = "Personal Sealed Inbox loaded."
                    onSuccess()
                    imported = true
                }.onFailure { err ->
                    if (err !is CancellationException) {
                        _message.value = friendlyError(err, "Could not open personal inbox.")
                    }
                }
            } finally {
                _receiveBusy.value = false
            }
            if (imported) maybeCompletePendingPair()
        }
    }

    fun importPersonalInboxOwnerLinkFromText(raw: String, onSuccess: () -> Unit = {}) {
        val parsed = SealDropLinks.parse(raw)
        if (parsed is SealDropLink.InboxOwner) {
            importPersonalInboxOwnerLink(parsed, onSuccess)
        } else {
            _message.value = "Paste a complete owner link (/to/.../owner#sk=...&ot=...)."
        }
    }

    fun openSavedPersonalInbox(entry: VaultInboxEntry) {
        receiveLoadJob?.cancel()
        _selectedTab.value = SealTab.RECEIVE
        _externalDrop.value = null
        _externalInboxState.value = null
        clearOwnerInboxKeys(_ownerInbox.value)
        _ownerInbox.value = null
        clearPersonalInboxKeys(_personalInboxState.value)
        _personalInboxFeedback.value = null
        _personalInboxState.value = OpenPersonalInboxState(
            origin = entry.origin,
            inboxId = entry.inboxId,
            secretKeyFragment = entry.secretKeyFragment,
            ownerToken = entry.ownerToken,
            publicUrl = entry.publicUrl,
            ownerUrl = entry.ownerUrl,
            fingerprint = entry.fingerprint,
            isLoading = true,
        )
        refreshOpenPersonalInbox()
    }

    fun refreshOpenPersonalInbox() {
        val current = _personalInboxState.value ?: return
        receiveLoadJob?.cancel()
        _personalInboxState.value = current.copy(isLoading = true, error = null)
        var job: Job? = null
        job = viewModelScope.launch {
            runCatching {
                transfers.fetchPersonalInboxFiles(
                    client = clientFor(current.origin),
                    inboxId = current.inboxId,
                    secretKeyFragment = current.secretKeyFragment,
                    ownerToken = current.ownerToken,
                )
            }.onSuccess { res ->
                val active = _personalInboxState.value
                if (active != null && active.inboxId == current.inboxId && active.origin == current.origin && receiveLoadJob === job) {
                    clearPersonalInboxKeys(active)
                    _personalInboxState.value = active.copy(
                        status = res.status,
                        files = res.files,
                        failedCount = res.failedCount,
                        isLoading = false,
                        error = null,
                    )
                    if (!vaultLoadFailed.value) {
                        safeVaultWrite {
                            vault.updateInboxMeta(
                                inboxId = current.inboxId,
                                displayName = res.status.displayName,
                                isPaused = res.status.isPaused,
                                requiresPin = res.status.requiresPin,
                                pendingFileCount = res.status.fileCount,
                            )
                        }
                    }
                    inboxPollPrefs.edit().putInt(InboxPollWorker.countPrefKey(current.inboxId), res.status.fileCount).apply()
                    _unreadInboxCounts.value = _unreadInboxCounts.value - current.inboxId
                } else {
                    res.files.forEach { it.clearKey() }
                }
            }.onFailure { err ->
                val active = _personalInboxState.value
                if (active != null && active.inboxId == current.inboxId && active.origin == current.origin && receiveLoadJob === job) {
                    _personalInboxState.value = active.copy(
                        isLoading = false,
                        error = if (err is CancellationException) null else friendlyError(err, "Could not load personal inbox."),
                    )
                }
            }
        }
        receiveLoadJob = job
    }

    fun downloadPersonalInboxFile(file: DecryptedInboxFile) {
        val current = _personalInboxState.value ?: return
        if (_downloadingFileId.value != null || _receiveBusy.value || activeTransfer.value != null) {
            if (activeTransfer.value != null) {
                _message.value = "Another transfer is already in progress."
            }
            return
        }
        _receiveBusy.value = true
        _downloadingFileId.value = file.entry.fileId
        viewModelScope.launch {
            runCatching {
                transfers.downloadPersonalInboxFile(clientFor(current.origin), current.inboxId, current.ownerToken, file)
            }.onSuccess { saved ->
                _lastDownload.value = saved
                _message.value = "Saved ${saved.filename}"
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _message.value = friendlyError(err, "Download failed.")
                }
            }
            _downloadingFileId.value = null
            _receiveBusy.value = false
        }
    }

    fun deletePersonalInboxFile(file: DecryptedInboxFile) {
        val current = _personalInboxState.value ?: return
        viewModelScope.launch {
            runCatching {
                transfers.deletePersonalInboxFile(clientFor(current.origin), current.inboxId, current.ownerToken, file.entry.fileId)
            }.onSuccess {
                file.clearKey()
                val remaining = _personalInboxState.value?.files?.filterNot { it.entry.fileId == file.entry.fileId }.orEmpty()
                val nextStatus = _personalInboxState.value?.status?.let {
                    it.copy(fileCount = (it.fileCount - 1).coerceAtLeast(0), storageUsedBytes = (it.storageUsedBytes - file.entry.sizeBytes).coerceAtLeast(0L))
                }
                _personalInboxState.value = _personalInboxState.value?.copy(files = remaining, status = nextStatus)
                if (nextStatus != null) {
                    inboxPollPrefs.edit().putInt(InboxPollWorker.countPrefKey(current.inboxId), nextStatus.fileCount).apply()
                    if (!vaultLoadFailed.value) {
                        safeVaultWrite { vault.updateInboxMeta(current.inboxId, pendingFileCount = nextStatus.fileCount) }
                    }
                }
                _message.value = "File deleted."
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _message.value = friendlyError(err, "Could not delete file.")
                }
            }
        }
    }

    fun togglePausePersonalInbox() {
        val current = _personalInboxState.value ?: return
        val status = current.status ?: return
        viewModelScope.launch {
            runCatching {
                transfers.patchPersonalInbox(
                    client = clientFor(current.origin),
                    inboxId = current.inboxId,
                    ownerToken = current.ownerToken,
                    isPaused = !status.isPaused,
                )
            }.onSuccess { updated ->
                _personalInboxState.value = _personalInboxState.value?.copy(status = updated)
                if (!vaultLoadFailed.value) {
                    safeVaultWrite { vault.updateInboxMeta(current.inboxId, isPaused = updated.isPaused) }
                }
                _personalInboxFeedback.value = if (updated.isPaused) "Inbox paused." else "Inbox resumed."
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _personalInboxFeedback.value = friendlyError(err, "Could not update inbox.")
                }
            }
        }
    }

    fun renamePersonalInbox(newName: String) {
        val current = _personalInboxState.value ?: return
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                transfers.patchPersonalInbox(
                    client = clientFor(current.origin),
                    inboxId = current.inboxId,
                    ownerToken = current.ownerToken,
                    displayName = cleaned,
                )
            }.onSuccess { updated ->
                _personalInboxState.value = _personalInboxState.value?.copy(status = updated)
                if (!vaultLoadFailed.value) {
                    safeVaultWrite { vault.updateInboxMeta(current.inboxId, displayName = updated.displayName) }
                }
                _personalInboxFeedback.value = "Inbox renamed."
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _personalInboxFeedback.value = friendlyError(err, "Could not rename inbox.")
                }
            }
        }
    }

    fun updatePinPersonalInbox(clearPin: Boolean, newPin: String?) {
        val current = _personalInboxState.value ?: return
        viewModelScope.launch {
            runCatching {
                transfers.patchPersonalInbox(
                    client = clientFor(current.origin),
                    inboxId = current.inboxId,
                    ownerToken = current.ownerToken,
                    clearPin = clearPin,
                    newPin = if (clearPin) null else newPin?.trim(),
                )
            }.onSuccess { updated ->
                _personalInboxState.value = _personalInboxState.value?.copy(status = updated)
                if (!vaultLoadFailed.value) {
                    safeVaultWrite { vault.updateInboxMeta(current.inboxId, requiresPin = updated.requiresPin) }
                }
                _personalInboxFeedback.value = if (clearPin) "Upload PIN removed." else "Upload PIN updated."
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _personalInboxFeedback.value = friendlyError(err, "Could not update PIN.")
                }
            }
        }
    }

    fun burnPersonalInbox() {
        if (!ensureVaultWritable()) return
        val current = _personalInboxState.value ?: return
        viewModelScope.launch {
            runCatching {
                transfers.burnPersonalInbox(clientFor(current.origin), current.inboxId, current.ownerToken)
            }.onSuccess {
                receiveLoadJob?.cancel()
                receiveLoadJob = null
                clearPersonalInboxKeys(_personalInboxState.value)
                _personalInboxState.value = null
                _personalInboxFeedback.value = null
                _unreadInboxCounts.value = _unreadInboxCounts.value - current.inboxId
                inboxPollPrefs.edit().remove(InboxPollWorker.countPrefKey(current.inboxId)).apply()
                if (safeVaultWrite { vault.removeInbox(current.inboxId) }) {
                    InboxPollScheduler.syncSchedule(app, vaultState.value.personalInboxes.isNotEmpty())
                    syncLanRuntime()
                    _message.value = "Personal Sealed Inbox permanently burned."
                }
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _message.value = friendlyError(err, "Could not burn inbox.")
                }
            }
        }
    }

    fun closePersonalInbox() {
        receiveLoadJob?.cancel()
        receiveLoadJob = null
        clearPersonalInboxKeys(_personalInboxState.value)
        _personalInboxState.value = null
        _personalInboxFeedback.value = null
    }

    fun pollPersonalInboxSummaries() {
        val inboxes = vaultState.value.personalInboxes
        if (inboxes.isEmpty()) return
        viewModelScope.launch {
            val nextUnread = _unreadInboxCounts.value.toMutableMap()
            for (entry in inboxes) {
                val summary = runCatching {
                    transfers.getPersonalInboxSummary(clientFor(entry.origin), entry.inboxId, entry.ownerToken)
                }.getOrNull() ?: continue
                val count = summary.fileCount.coerceAtLeast(0)
                val key = InboxPollWorker.countPrefKey(entry.inboxId)
                val lastKnown = inboxPollPrefs.getInt(key, entry.pendingFileCount)
                if (count > lastKnown) {
                    val delta = count - lastKnown
                    val updatedUnread = (nextUnread[entry.inboxId] ?: 0) + delta
                    nextUnread[entry.inboxId] = updatedUnread
                    inboxPollPrefs.edit().putInt(key, count).apply()
                    notifyInboxFilesArrived(entry.inboxId, entry.displayName, delta)
                } else if (count < lastKnown) {
                    inboxPollPrefs.edit().putInt(key, count).apply()
                    nextUnread[entry.inboxId] = (nextUnread[entry.inboxId] ?: 0).coerceAtMost(count)
                    if (nextUnread[entry.inboxId] == 0) nextUnread.remove(entry.inboxId)
                }
                if (count != entry.pendingFileCount && !vaultLoadFailed.value) {
                    safeVaultWrite { vault.updateInboxMeta(entry.inboxId, pendingFileCount = count) }
                }
            }
            _unreadInboxCounts.value = nextUnread
        }
    }

    private fun notifyInboxFilesArrived(inboxId: String, inboxName: String, delta: Int) {
        InboxPollWorker.postInboxArrivedNotification(app, inboxId, inboxName, delta)
    }

    fun openDomainInbox(origin: String, domain: String) {
        receiveLoadJob?.cancel()
        _selectedTab.value = SealTab.RECEIVE
        clearOwnerInboxKeys(_ownerInbox.value)
        _ownerInbox.value = null
        clearPersonalInboxKeys(_personalInboxState.value)
        _personalInboxState.value = null
        _externalDrop.value = null
        _externalInboxState.value = ExternalInboxUploadState(
            origin = origin,
            inboxId = "",
            verifiedDomain = domain,
            isLoading = true,
        )
        var job: Job? = null
        job = viewModelScope.launch {
            runCatching {
                transfers.resolveDomainInbox(clientFor(origin), domain)
            }.onSuccess { resolved ->
                val active = _externalInboxState.value
                if (active != null && active.verifiedDomain == domain && active.origin == origin && receiveLoadJob === job) {
                    val computedFp = SealDropLinks.computePublicKeyFingerprint(resolved.publicKey)
                    val mismatch = computedFp != resolved.fingerprint
                    val unavailable = when {
                        mismatch -> "Security warning: DNS TXT fingerprint does not match the server public key. Upload is blocked."
                        !resolved.isAccepting -> when (resolved.unavailableReason) {
                            "paused" -> "This Personal Sealed Inbox is paused by its owner."
                            "inactive" -> "This inbox was automatically paused due to owner inactivity."
                            "full" -> "This inbox is temporarily full."
                            else -> "This inbox is not accepting files right now."
                        }
                        else -> null
                    }
                    _externalInboxState.value = active.copy(
                        inboxId = resolved.inboxId,
                        pinnedFingerprint = resolved.fingerprint,
                        verifiedDomain = resolved.domain,
                        info = resolved.asPublicInfo(),
                        computedFingerprint = computedFp,
                        fingerprintMismatch = mismatch,
                        unavailableMessage = unavailable,
                        isLoading = false,
                    )
                }
            }.onFailure { err ->
                val active = _externalInboxState.value
                if (active != null && active.verifiedDomain == domain && active.origin == origin && receiveLoadJob === job) {
                    if (err is CancellationException) {
                        _externalInboxState.value = active.copy(isLoading = false)
                    } else {
                        val msg = when ((err as? SealDropApiException)?.errorCode) {
                            "fingerprint_mismatch" -> "Security warning: DNS TXT fingerprint does not match the server public key. Upload is blocked."
                            "dns_record_not_found" -> "No _sealdrop.$domain DNS TXT record was found."
                            else -> friendlyError(err, "Could not resolve _sealdrop.$domain.")
                        }
                        _externalInboxState.value = active.copy(
                            isLoading = false,
                            fingerprintMismatch = (err as? SealDropApiException)?.errorCode == "fingerprint_mismatch",
                            error = msg,
                        )
                    }
                }
            }
        }
        receiveLoadJob = job
    }

    fun openExternalInbox(origin: String, inboxId: String, pinnedFingerprint: String?) {
        receiveLoadJob?.cancel()
        _selectedTab.value = SealTab.RECEIVE
        clearOwnerInboxKeys(_ownerInbox.value)
        _ownerInbox.value = null
        clearPersonalInboxKeys(_personalInboxState.value)
        _personalInboxState.value = null
        _externalDrop.value = null
        _externalInboxState.value = ExternalInboxUploadState(
            origin = origin,
            inboxId = inboxId,
            pinnedFingerprint = pinnedFingerprint,
            isLoading = true,
        )
        var job: Job? = null
        job = viewModelScope.launch {
            runCatching {
                transfers.loadPersonalInboxPublicInfo(clientFor(origin), inboxId)
            }.onSuccess { info ->
                val active = _externalInboxState.value
                if (active != null && active.inboxId == inboxId && active.origin == origin && receiveLoadJob === job) {
                    val computedFp = SealDropLinks.computePublicKeyFingerprint(info.publicKey)
                    val mismatch = !pinnedFingerprint.isNullOrBlank() && pinnedFingerprint != computedFp
                    val unavailable = when {
                        mismatch -> "Security warning: server public key does not match the pinned fingerprint (#fp=). Upload is blocked."
                        !info.isAccepting -> when (info.unavailableReason) {
                            "paused" -> "This Personal Sealed Inbox is paused by its owner."
                            "inactive" -> "This inbox was automatically paused due to owner inactivity."
                            "full" -> "This inbox is temporarily full."
                            else -> "This inbox is not accepting files right now."
                        }
                        else -> null
                    }
                    _externalInboxState.value = active.copy(
                        info = info,
                        computedFingerprint = computedFp,
                        fingerprintMismatch = mismatch,
                        unavailableMessage = unavailable,
                        isLoading = false,
                    )
                }
            }.onFailure { err ->
                val active = _externalInboxState.value
                if (active != null && active.inboxId == inboxId && active.origin == origin && receiveLoadJob === job) {
                    _externalInboxState.value = active.copy(
                        isLoading = false,
                        error = if (err is CancellationException) null else friendlyError(err, "Could not load Personal Sealed Inbox."),
                    )
                }
            }
        }
        receiveLoadJob = job
    }

    fun openPairedTarget(target: VaultPairedTarget) {
        openExternalInbox(target.origin, target.inboxId, target.fingerprint)
    }

    fun removePairedTarget(inboxId: String) {
        if (safeVaultWrite { vault.removePairedTarget(inboxId) }) {
            syncLanRuntime()
            val msg = app.getString(R.string.settings_paired_removed)
            if (_showSettings.value) {
                _settingsFeedback.value = msg
            } else {
                _message.value = msg
            }
        }
    }

    fun togglePairExternalInbox() {
        val current = _externalInboxState.value ?: return
        val info = current.info ?: return
        val fp = current.computedFingerprint ?: return
        if (current.fingerprintMismatch) return
        val exists = vaultState.value.pairedTargets.any { it.inboxId == current.inboxId }
        if (exists) {
            if (safeVaultWrite { vault.removePairedTarget(current.inboxId) }) {
                syncLanRuntime()
                _message.value = "Device unpaired."
            }
        } else {
            val target = VaultPairedTarget(
                inboxId = current.inboxId,
                displayName = info.displayName,
                origin = current.origin,
                publicKey = info.publicKey,
                fingerprint = fp,
                publicUrl = SealDropLinks.buildInboxLink(current.inboxId, fp, current.origin),
                requiresPin = info.requiresPin,
                pairedAtEpochMs = System.currentTimeMillis(),
            )
            if (safeVaultWrite { vault.addOrUpdatePairedTarget(target) }) {
                syncLanRuntime()
                _message.value = "Paired ${info.displayName} for 1-tap sending."
            }
        }
    }

    fun setExternalInboxFiles(uris: List<Uri>) {
        val current = _externalInboxState.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val items = uris.map { uri ->
                val (name, size) = transfers.inspectFileName(uri)
                SelectedFileItem(uri, name, size)
            }
            withContext(Dispatchers.Main) {
                _externalInboxState.value = _externalInboxState.value?.copy(files = items, uploadedFilename = null, error = null)
            }
        }
    }

    fun updateExternalInboxFields(senderName: String? = null, note: String? = null, pin: String? = null) {
        val current = _externalInboxState.value ?: return
        _externalInboxState.value = current.copy(
            senderName = senderName ?: current.senderName,
            note = note ?: current.note,
            uploadPin = pin ?: current.uploadPin,
        )
    }

    fun uploadExternalInbox() {
        val current = _externalInboxState.value ?: return
        val info = current.info ?: return
        if (current.files.isEmpty() || _receiveBusy.value || activeTransfer.value != null || current.fingerprintMismatch) return
        _receiveBusy.value = true
        viewModelScope.launch {
            runCatching {
                transfers.uploadToPersonalInbox(
                    client = clientFor(current.origin),
                    origin = current.origin,
                    inboxId = current.inboxId,
                    info = info,
                    pinnedFingerprint = current.pinnedFingerprint,
                    uris = current.files.map { it.uri },
                    senderName = current.senderName,
                    note = current.note,
                    uploadPin = current.uploadPin,
                    plusToken = plusTokenFor(current.origin),
                )
            }.onSuccess { filename ->
                _externalInboxState.value = _externalInboxState.value?.copy(
                    files = emptyList(),
                    note = "",
                    uploadedFilename = filename,
                    error = null,
                )
                _message.value = "Delivered to ${info.displayName}"
            }.onFailure { err ->
                if (err !is CancellationException) {
                    val msg = when ((err as? SealDropApiException)?.errorCode) {
                        "pin_required" -> "This inbox requires an upload PIN."
                        "invalid_pin" -> "Incorrect upload PIN."
                        "too_many_pin_attempts" -> "Too many incorrect PIN attempts. Please wait 15 minutes."
                        "inbox_paused" -> "This inbox is paused by its owner."
                        "inbox_inactive" -> "This inbox was paused due to inactivity."
                        "inbox_full" -> "This inbox is temporarily full."
                        else -> friendlyError(err, "Upload failed.")
                    }
                    _externalInboxState.value = _externalInboxState.value?.copy(error = msg)
                }
            }
            _receiveBusy.value = false
        }
    }

    fun closeExternalInbox() {
        receiveLoadJob?.cancel()
        receiveLoadJob = null
        _externalInboxState.value = null
    }

    override fun onCleared() {
        openLoadJob?.cancel()
        receiveLoadJob?.cancel()
        pairPollJob?.cancel()
        pairCompleteJob?.cancel()
        pendingPairLink?.pairKey?.fill(0)
        pendingPairLink = null
        inboxSyncJob?.cancel()
        fallbackBeamJob?.cancel()
        knockPollJob?.cancel()
        knockAutoDismissJob?.cancel()
        knockCountdownJob?.cancel()
        lanDiscovery.stop()
        lanDirectTransfer.stopAll()
        p2pManager.dispose()
        clearOwnerInboxKeys(_ownerInbox.value)
        clearPersonalInboxKeys(_personalInboxState.value)
        _openPreview.value?.clearKey()
        super.onCleared()
    }

    companion object {
        private const val KNOCK_POLL_INTERVAL_MS = 4_000L
        private const val PAIR_POLL_INTERVAL_MS = 2_000L
        private const val KNOCK_TIMEOUT_SECONDS = 15
    }
}
