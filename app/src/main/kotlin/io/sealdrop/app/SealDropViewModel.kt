package io.sealdrop.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.sealdrop.app.auth.TurnstileManager
import io.sealdrop.app.auth.TurnstileRequest
import io.sealdrop.app.security.ServerUrlValidator
import io.sealdrop.app.security.VaultDropEntry
import io.sealdrop.app.security.VaultSendRecord
import io.sealdrop.app.security.VaultState
import io.sealdrop.app.transfer.DecryptedOwnerFile
import io.sealdrop.app.transfer.HandoffOutcome
import io.sealdrop.app.transfer.ProtectionMode
import io.sealdrop.app.transfer.SavedDownload
import io.sealdrop.app.transfer.SendOutcome
import io.sealdrop.app.transfer.TransferProgress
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
                    runCatching { vault.removeSend(current.link.fileId) }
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
        _openPreview.value?.clearKey()
        vault.wipeAll()
        _plusStatus.value = null
        _ownerInbox.value = null
        _openPreview.value = null
        _settingsFeedback.value = "Encrypted vault wiped."
        _message.value = "Encrypted vault wiped."
    }

    override fun onCleared() {
        loadJob?.cancel()
        clearOwnerInboxKeys(_ownerInbox.value)
        _openPreview.value?.clearKey()
        super.onCleared()
    }
}
