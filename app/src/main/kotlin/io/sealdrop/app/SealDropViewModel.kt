package io.sealdrop.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.sealdrop.app.auth.TurnstileManager
import io.sealdrop.app.auth.TurnstileRequest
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
import io.sealdrop.core.api.InboxOwnerStatus
import io.sealdrop.core.api.InboxPublicInfoResponse
import io.sealdrop.core.api.PlusStatusResponse
import io.sealdrop.core.api.ReceiveSessionResponse
import io.sealdrop.core.api.SealDropApiException
import io.sealdrop.core.api.SealDropClient
import io.sealdrop.core.api.SendStatusResponse
import io.sealdrop.core.crypto.Base64Url
import io.sealdrop.core.crypto.CryptoEngine
import io.sealdrop.core.crypto.FileMetadata
import io.sealdrop.core.crypto.HandoffCrypto
import io.sealdrop.core.crypto.PaddingLevel
import io.sealdrop.core.crypto.PassphraseCrypto
import io.sealdrop.core.crypto.SealDropLink
import io.sealdrop.core.crypto.SealDropLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

class SealDropViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SealDropApp
    private val vault = app.vault
    private val transfers = app.transferManager

    val vaultState: StateFlow<VaultState> = vault.state
    val vaultLoadFailed: StateFlow<Boolean> = vault.loadFailed
    val activeTransfer: StateFlow<TransferProgress?> = transfers.activeTransfer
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
    private val inboxPollPrefs = application.getSharedPreferences("sealdrop_inbox_poll", Context.MODE_PRIVATE)

    init {
        pollPersonalInboxSummaries()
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

    private var loadJob: Job? = null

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

    fun cancelTransfer() {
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
        loadJob?.cancel()
        _externalDrop.value = null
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
        loadJob = viewModelScope.launch {
            runCatching {
                transfers.loadOwnerInbox(clientFor(origin), dropId, privateKeyFragment)
            }.onSuccess { result ->
                val cur = _ownerInbox.value
                if (cur != null && cur.dropId == dropId && cur.origin == origin) {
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
                if (err is CancellationException) return@onFailure
                val cur = _ownerInbox.value
                if (cur != null && cur.dropId == dropId && cur.origin == origin) {
                    _ownerInbox.value = cur.copy(
                        isLoading = false,
                        error = friendlyError(err, "Could not load received files."),
                    )
                }
            }
        }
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
        loadJob?.cancel()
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
        loadJob?.cancel()
        clearOwnerInboxKeys(_ownerInbox.value)
        _ownerInbox.value = null
        _externalDrop.value = ExternalDropUploadState(origin = origin, dropId = dropId, isLoading = true)
        _selectedTab.value = SealTab.RECEIVE
        loadJob = viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { clientFor(origin).getReceiveSession(dropId) }
            }.onSuccess { session ->
                val cur = _externalDrop.value
                if (cur != null && cur.dropId == dropId && cur.origin == origin) {
                    _externalDrop.value = cur.copy(session = session, isLoading = false, error = null)
                }
            }.onFailure { err ->
                if (err is CancellationException) return@onFailure
                val cur = _externalDrop.value
                if (cur != null && cur.dropId == dropId && cur.origin == origin) {
                    _externalDrop.value = cur.copy(
                        isLoading = false,
                        error = friendlyError(err, "Could not load drop."),
                    )
                }
            }
        }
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
        loadJob?.cancel()
        _externalDrop.value = null
    }

    // --- Open / Decrypt / Delete ---

    fun updateOpenInput(text: String) {
        _openInput.value = text
    }

    fun resetOpenState() {
        loadJob?.cancel()
        _pendingSecretLink.value = null
        _openPreview.value?.clearKey()
        _openPreview.value = null
        _deleteState.value = null
    }

    fun handleIncomingUrlOrCode(raw: String, allowHandoff: Boolean = true) {
        val input = raw.trim()
        if (input.isEmpty()) return
        _openInput.value = input
        resetOpenState()

        val handoff = if (allowHandoff) HandoffCrypto.parseHandoffCode(input) else null
        if (handoff != null) {
            _selectedTab.value = SealTab.OPEN
            _openBusy.value = true
            loadJob = viewModelScope.launch {
                runCatching {
                    transfers.resolveHandoffCode(clientFor(), input)
                }.onSuccess { resolvedUrl ->
                    _openBusy.value = false
                    handleIncomingUrlOrCode(resolvedUrl, allowHandoff = false)
                }.onFailure { err ->
                    if (err is CancellationException) return@onFailure
                    _openBusy.value = false
                    _message.value = friendlyError(err, "Invalid or expired handoff code.")
                }
            }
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
        loadJob?.cancel()
        _openBusy.value = true
        loadJob = viewModelScope.launch {
            runCatching {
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
                OpenSendPreview(
                    link = link,
                    metadata = decryptedMeta,
                    fileKey = fileKey,
                    fileIv = metaResp.fileIv,
                    expiresAt = metaResp.expiresAt,
                    remainingDownloads = metaResp.remainingDownloads,
                )
            }.onSuccess { preview ->
                _pendingSecretLink.value = null
                _openPreview.value?.clearKey()
                _openPreview.value = preview
            }.onFailure { err ->
                fileKey.fill(0)
                if (err !is CancellationException) {
                    _message.value = friendlyError(err, "Could not load file metadata.")
                }
            }
            _openBusy.value = false
        }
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
        loadJob?.cancel()
        _deleteState.value = DeleteLinkState(link = link, isLoading = true)
        loadJob = viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    clientFor(link.origin).getSendStatus(link.fileId, link.deleteToken)
                }
            }.onSuccess { status ->
                _deleteState.value = DeleteLinkState(link = link, status = status)
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _deleteState.value = DeleteLinkState(
                        link = link,
                        error = friendlyError(err, "Could not check status."),
                    )
                }
            }
        }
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

    fun wipeVault() {
        val secretUris = _sendFiles.value.map { it.uri }
        if (secretUris.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) { transfers.cleanupSecretTempUris(secretUris) }
        }
        clearOwnerInboxKeys(_ownerInbox.value)
        clearPersonalInboxKeys(_personalInboxState.value)
        _openPreview.value?.clearKey()
        vault.wipeAll()
        _plusStatus.value = null
        _ownerInbox.value = null
        _personalInboxState.value = null
        _externalInboxState.value = null
        _unreadInboxCounts.value = emptyMap()
        inboxPollPrefs.edit().clear().apply()
        _openPreview.value = null
        _settingsFeedback.value = "Encrypted vault wiped."
        _message.value = "Encrypted vault wiped."
    }

    // ─── Personal Sealed Inbox Actions ───────────────────────────────────────

    private fun clearPersonalInboxKeys(state: OpenPersonalInboxState?) {
        state?.files?.forEach { it.clearKey() }
    }

    fun createPersonalInbox(displayName: String, uploadPin: String, onSuccess: () -> Unit = {}) {
        if (_receiveBusy.value) return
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
            runCatching {
                transfers.createPersonalInbox(
                    client = clientFor(origin),
                    origin = origin,
                    displayName = displayName,
                    uploadPin = uploadPin,
                    plusToken = plusTokenFor(origin),
                )
            }.onSuccess { entry ->
                safeVaultWrite { vault.addOrUpdateInbox(entry) }
                openSavedPersonalInbox(entry)
                _message.value = "Personal Sealed Inbox created."
                onSuccess()
            }.onFailure { err ->
                _message.value = friendlyError(err, "Could not create personal inbox.")
            }
            _receiveBusy.value = false
        }
    }

    fun importPersonalInboxOwnerLink(link: SealDropLink.InboxOwner, onSuccess: () -> Unit = {}) {
        _selectedTab.value = SealTab.RECEIVE
        _receiveBusy.value = true
        viewModelScope.launch {
            runCatching {
                transfers.importPersonalInboxOwnerLink(clientFor(link.origin), link)
            }.onSuccess { entry ->
                safeVaultWrite { vault.addOrUpdateInbox(entry) }
                openSavedPersonalInbox(entry)
                _message.value = "Personal Sealed Inbox loaded."
                onSuccess()
            }.onFailure { err ->
                _message.value = friendlyError(err, "Could not open personal inbox.")
            }
            _receiveBusy.value = false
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
        _selectedTab.value = SealTab.RECEIVE
        _externalDrop.value = null
        _externalInboxState.value = null
        clearPersonalInboxKeys(_personalInboxState.value)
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
        _personalInboxState.value = current.copy(isLoading = true, error = null)
        viewModelScope.launch {
            runCatching {
                transfers.fetchPersonalInboxFiles(
                    client = clientFor(current.origin),
                    inboxId = current.inboxId,
                    secretKeyFragment = current.secretKeyFragment,
                    ownerToken = current.ownerToken,
                )
            }.onSuccess { res ->
                clearPersonalInboxKeys(_personalInboxState.value)
                _personalInboxState.value = _personalInboxState.value?.copy(
                    status = res.status,
                    files = res.files,
                    failedCount = res.failedCount,
                    isLoading = false,
                    error = null,
                )
                safeVaultWrite {
                    vault.updateInboxMeta(
                        inboxId = current.inboxId,
                        displayName = res.status.displayName,
                        isPaused = res.status.isPaused,
                        requiresPin = res.status.requiresPin,
                        pendingFileCount = res.status.fileCount,
                    )
                }
                inboxPollPrefs.edit().putInt("count_${current.inboxId}", res.status.fileCount).apply()
                _unreadInboxCounts.value = _unreadInboxCounts.value - current.inboxId
            }.onFailure { err ->
                _personalInboxState.value = _personalInboxState.value?.copy(
                    isLoading = false,
                    error = friendlyError(err, "Could not load personal inbox."),
                )
            }
        }
    }

    fun downloadPersonalInboxFile(file: DecryptedInboxFile) {
        val current = _personalInboxState.value ?: return
        if (_downloadingFileId.value != null) return
        _downloadingFileId.value = file.entry.fileId
        viewModelScope.launch {
            runCatching {
                transfers.downloadPersonalInboxFile(clientFor(current.origin), current.inboxId, current.ownerToken, file)
            }.onSuccess { saved ->
                _lastDownload.value = saved
                _message.value = "Saved ${saved.filename}"
            }.onFailure { err ->
                _message.value = friendlyError(err, "Download failed.")
            }
            _downloadingFileId.value = null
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
                    safeVaultWrite { vault.updateInboxMeta(current.inboxId, pendingFileCount = nextStatus.fileCount) }
                }
                _message.value = "File deleted."
            }.onFailure { err ->
                _message.value = friendlyError(err, "Could not delete file.")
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
                safeVaultWrite { vault.updateInboxMeta(current.inboxId, isPaused = updated.isPaused) }
                _message.value = if (updated.isPaused) "Inbox paused." else "Inbox resumed."
            }.onFailure { err ->
                _message.value = friendlyError(err, "Could not update inbox.")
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
                safeVaultWrite { vault.updateInboxMeta(current.inboxId, displayName = updated.displayName) }
                _message.value = "Inbox renamed."
            }.onFailure { err ->
                _message.value = friendlyError(err, "Could not rename inbox.")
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
                safeVaultWrite { vault.updateInboxMeta(current.inboxId, requiresPin = updated.requiresPin) }
                _message.value = if (clearPin) "Upload PIN removed." else "Upload PIN updated."
            }.onFailure { err ->
                _message.value = friendlyError(err, "Could not update PIN.")
            }
        }
    }

    fun burnPersonalInbox() {
        val current = _personalInboxState.value ?: return
        viewModelScope.launch {
            runCatching {
                transfers.burnPersonalInbox(clientFor(current.origin), current.inboxId, current.ownerToken)
            }.onSuccess {
                clearPersonalInboxKeys(_personalInboxState.value)
                _personalInboxState.value = null
                _unreadInboxCounts.value = _unreadInboxCounts.value - current.inboxId
                inboxPollPrefs.edit().remove("count_${current.inboxId}").apply()
                safeVaultWrite { vault.removeInbox(current.inboxId) }
                _message.value = "Personal Sealed Inbox permanently burned."
            }.onFailure { err ->
                _message.value = friendlyError(err, "Could not burn inbox.")
            }
        }
    }

    fun closePersonalInbox() {
        clearPersonalInboxKeys(_personalInboxState.value)
        _personalInboxState.value = null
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
                val key = "count_${entry.inboxId}"
                val lastKnown = inboxPollPrefs.getInt(key, entry.pendingFileCount)
                if (summary.fileCount > lastKnown) {
                    val delta = summary.fileCount - lastKnown
                    val updatedUnread = (nextUnread[entry.inboxId] ?: 0) + delta
                    nextUnread[entry.inboxId] = updatedUnread
                    inboxPollPrefs.edit().putInt(key, summary.fileCount).apply()
                    notifyInboxFilesArrived(entry.displayName, delta, entry.inboxId.hashCode())
                } else if (summary.fileCount < lastKnown) {
                    inboxPollPrefs.edit().putInt(key, summary.fileCount.coerceAtLeast(0)).apply()
                    nextUnread[entry.inboxId] = (nextUnread[entry.inboxId] ?: 0).coerceAtMost(summary.fileCount.coerceAtLeast(0))
                    if (nextUnread[entry.inboxId] == 0) nextUnread.remove(entry.inboxId)
                }
            }
            _unreadInboxCounts.value = nextUnread
        }
    }

    private fun notifyInboxFilesArrived(inboxName: String, delta: Int, notificationId: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val label = if (delta == 1) "1 new encrypted file" else "$delta new encrypted files"
            val notif = NotificationCompat.Builder(app, SealDropApp.TRANSFER_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(inboxName)
                .setContentText(label)
                .setAutoCancel(true)
                .build()
            nm.notify(notificationId, notif)
        }.getOrNull()
    }

    fun openDomainInbox(origin: String, domain: String) {
        _selectedTab.value = SealTab.RECEIVE
        _ownerInbox.value = null
        _personalInboxState.value = null
        _externalDrop.value = null
        _externalInboxState.value = ExternalInboxUploadState(
            origin = origin,
            inboxId = "",
            verifiedDomain = domain,
            isLoading = true,
        )
        viewModelScope.launch {
            runCatching {
                transfers.resolveDomainInbox(clientFor(origin), domain)
            }.onSuccess { resolved ->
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
                _externalInboxState.value = _externalInboxState.value?.copy(
                    inboxId = resolved.inboxId,
                    pinnedFingerprint = resolved.fingerprint,
                    verifiedDomain = resolved.domain,
                    info = resolved.asPublicInfo(),
                    computedFingerprint = computedFp,
                    fingerprintMismatch = mismatch,
                    unavailableMessage = unavailable,
                    isLoading = false,
                )
            }.onFailure { err ->
                val msg = when ((err as? SealDropApiException)?.errorCode) {
                    "fingerprint_mismatch" -> "Security warning: DNS TXT fingerprint does not match the server public key. Upload is blocked."
                    "dns_record_not_found" -> "No _sealdrop.$domain DNS TXT record was found."
                    else -> friendlyError(err, "Could not resolve _sealdrop.$domain.")
                }
                _externalInboxState.value = _externalInboxState.value?.copy(
                    isLoading = false,
                    fingerprintMismatch = (err as? SealDropApiException)?.errorCode == "fingerprint_mismatch",
                    error = msg,
                )
            }
        }
    }

    fun openExternalInbox(origin: String, inboxId: String, pinnedFingerprint: String?) {
        _selectedTab.value = SealTab.RECEIVE
        _ownerInbox.value = null
        _personalInboxState.value = null
        _externalDrop.value = null
        _externalInboxState.value = ExternalInboxUploadState(
            origin = origin,
            inboxId = inboxId,
            pinnedFingerprint = pinnedFingerprint,
            isLoading = true,
        )
        viewModelScope.launch {
            runCatching {
                transfers.loadPersonalInboxPublicInfo(clientFor(origin), inboxId)
            }.onSuccess { info ->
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
                _externalInboxState.value = _externalInboxState.value?.copy(
                    info = info,
                    computedFingerprint = computedFp,
                    fingerprintMismatch = mismatch,
                    unavailableMessage = unavailable,
                    isLoading = false,
                )
            }.onFailure { err ->
                _externalInboxState.value = _externalInboxState.value?.copy(
                    isLoading = false,
                    error = friendlyError(err, "Could not load Personal Sealed Inbox."),
                )
            }
        }
    }

    fun openPairedTarget(target: VaultPairedTarget) {
        openExternalInbox(target.origin, target.inboxId, target.fingerprint)
    }

    fun togglePairExternalInbox() {
        val current = _externalInboxState.value ?: return
        val info = current.info ?: return
        val fp = current.computedFingerprint ?: return
        if (current.fingerprintMismatch) return
        val exists = vaultState.value.pairedTargets.any { it.inboxId == current.inboxId }
        if (exists) {
            safeVaultWrite { vault.removePairedTarget(current.inboxId) }
            _message.value = "Device unpaired."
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
            safeVaultWrite { vault.addOrUpdatePairedTarget(target) }
            _message.value = "Paired ${info.displayName} for 1-tap sending."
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
        if (current.files.isEmpty() || _receiveBusy.value || current.fingerprintMismatch) return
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
            _receiveBusy.value = false
        }
    }

    fun closeExternalInbox() {
        _externalInboxState.value = null
    }

    override fun onCleared() {
        loadJob?.cancel()
        clearOwnerInboxKeys(_ownerInbox.value)
        clearPersonalInboxKeys(_personalInboxState.value)
        _openPreview.value?.clearKey()
        super.onCleared()
    }
}
