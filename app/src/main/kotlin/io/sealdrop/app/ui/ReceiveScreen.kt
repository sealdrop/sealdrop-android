package io.sealdrop.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.sealdrop.app.R
import io.sealdrop.app.SealDropViewModel
import io.sealdrop.app.security.VaultDropEntry
import io.sealdrop.app.security.VaultInboxEntry
import io.sealdrop.app.theme.FileTypeBadge
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlassIconBadge
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.LinkCard
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealChip
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealScreenHeader
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SealStatusBanner

private val RECEIVE_EXPIRY_OPTIONS = listOf(
    "one-file" to "1 file",
    "1h" to "1h",
    "today" to "Today",
    "3-files" to "3 files",
    "7d" to "7d",
)

private fun receiveExpiryDescription(preset: String): String = when (preset) {
    "one-file" -> "Closes automatically after 1 file is uploaded."
    "1h" -> "Accepts uploads for the next hour."
    "today" -> "Accepts uploads until the end of today."
    "3-files" -> "Closes automatically after 3 files are uploaded."
    "7d" -> "Accepts uploads for the next 7 days."
    else -> "How long should uploaders be able to send files?"
}

@Composable
fun ReceiveScreen(
    viewModel: SealDropViewModel,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.copied_to_clipboard)
    val vaultState by viewModel.vaultState.collectAsState()
    val plusStatus by viewModel.plusStatus.collectAsState()
    val busy by viewModel.receiveBusy.collectAsState()
    val downloadingFileId by viewModel.downloadingFileId.collectAsState()
    val ownerInbox by viewModel.ownerInbox.collectAsState()
    val externalDrop by viewModel.externalDrop.collectAsState()
    val personalInbox by viewModel.personalInboxState.collectAsState()
    val externalInbox by viewModel.externalInboxState.collectAsState()
    val unreadInboxCounts by viewModel.unreadInboxCounts.collectAsState()
    val dropHandoff by viewModel.dropHandoff.collectAsState()
    val dropHandoffBusyId by viewModel.dropHandoffBusyId.collectAsState()
    val lastDownload by viewModel.lastDownload.collectAsState()

    var label by remember { mutableStateOf("") }
    var expiryPreset by remember { mutableStateOf("one-file") }
    var qrContent by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingDeleteDropId by remember { mutableStateOf<String?>(null) }
    var renamingDrop by remember { mutableStateOf<VaultDropEntry?>(null) }
    var renameText by remember { mutableStateOf("") }
    var showCreateInbox by remember { mutableStateOf(false) }
    var createInboxMode by remember { mutableStateOf("create") }
    var showLinkDevice by remember { mutableStateOf(false) }
    var linkDeviceInbox by remember { mutableStateOf<VaultInboxEntry?>(null) }

    val externalPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.setExternalDropFiles(uris)
    }

    val hasOriginMatchedPlusToken = !vaultState.plusToken.isNullOrBlank() &&
        (vaultState.plusTokenOrigin ?: vaultState.serverUrl).trimEnd('/')
            .equals(vaultState.serverUrl.trimEnd('/'), ignoreCase = true)
    val isPlus = plusStatus?.active == true || hasOriginMatchedPlusToken

    BackHandler(
        enabled = externalInbox != null || personalInbox != null || externalDrop != null || ownerInbox != null,
    ) {
        when {
            externalInbox != null -> viewModel.closeExternalInbox()
            personalInbox != null -> viewModel.closePersonalInbox()
            externalDrop != null -> viewModel.closeExternalDrop()
            ownerInbox != null -> viewModel.closeOwnerInbox()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SealScreenHeader(
            title = stringResource(R.string.tab_receive),
            subtitle = stringResource(R.string.receive_subtitle),
            onSettingsClick = viewModel::openSettings,
        )

        lastDownload?.let { dl ->
            SavedDownloadCard(
                download = dl,
                context = context,
                onDismiss = viewModel::dismissLastDownload,
                onMessage = viewModel::showMessage,
            )
        }

        // Mode 0: Personal Sealed Inbox upload (/to/<inboxId>) or owner management (/to/<inboxId>/owner)
        externalInbox?.let { ext ->
            val isPaired = vaultState.pairedTargets.any { it.inboxId == ext.inboxId }
            ExternalInboxUploadCard(
                state = ext,
                isPaired = isPaired,
                busy = busy,
                viewModel = viewModel,
                onRequestNotifications = onRequestNotifications,
            )
            Spacer(Modifier.height(16.dp))
            return@Column
        }

        personalInbox?.let { owner ->
            PersonalInboxOwnerCard(
                state = owner,
                downloadingFileId = downloadingFileId,
                context = context,
                viewModel = viewModel,
                onShowQr = { title, link -> qrContent = title to link },
                onLinkDevice = {
                    linkDeviceInbox = vaultState.personalInboxes.firstOrNull { it.inboxId == owner.inboxId }
                    showLinkDevice = true
                },
                onRequestNotifications = onRequestNotifications,
            )
            Spacer(Modifier.height(16.dp))
            return@Column
        }

        // Mode 1: Uploading into an external /r/<dropId> drop
        externalDrop?.let { drop ->
            SealCard(tint = SealColors.Cyan, borderColor = SealColors.Cyan.copy(alpha = 0.38f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.07f))
                            .clickable(onClick = viewModel::closeExternalDrop),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = SealColors.TextPrimary, modifier = Modifier.size(18.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Upload to drop", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Drop ${Formatters.shortId(drop.dropId)}", color = SealColors.TextSecondary, fontSize = 12.sp)
                    }
                    drop.session?.let { s -> SealChip(s.keyExchange, tint = SealColors.Cyan) }
                }
                when {
                    drop.isLoading -> Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = SealColors.Cyan)
                    }
                    drop.error != null -> SealStatusBanner(Icons.Rounded.Inbox, drop.error, SealColors.ErrorRed)
                    drop.session != null -> {
                        val s = drop.session
                        SealStatusBanner(
                            icon = Icons.Rounded.Inbox,
                            text = if (s.isOpen) {
                                "Open · ${s.receivedFileCount} / ${s.maxFiles} files received"
                            } else {
                                "This drop is closed or expired."
                            },
                            tint = if (s.isOpen) SealColors.Success else SealColors.WarningAmber,
                        )
                        drop.uploadedFilename?.let { uploaded ->
                            SealStatusBanner(Icons.Rounded.CloudUpload, "Uploaded encrypted file: $uploaded", SealColors.Success)
                        }
                        if (s.isOpen) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .border(1.dp, SealColors.Cyan.copy(alpha = 0.30f), RoundedCornerShape(15.dp))
                                    .clickable(enabled = !busy) {
                                        runCatching { externalPicker.launch(arrayOf("*/*")) }
                                            .onFailure { viewModel.showMessage("No file picker available on this device.") }
                                    }
                                    .padding(vertical = 13.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(18.dp))
                                Text(
                                    text = if (drop.files.isEmpty()) "Choose files to drop" else "${drop.files.size} file(s) selected",
                                    color = SealColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 7.dp),
                                )
                            }
                            SealGlassTextField(
                                value = drop.note,
                                onValueChange = viewModel::updateExternalDropNote,
                                placeholder = "Optional encrypted note",
                                tint = SealColors.Cyan,
                                singleLine = false,
                                minLines = 2,
                                maxLines = 4,
                            )
                            GlowPrimaryButton(
                                text = "Encrypt & drop",
                                icon = Icons.Rounded.CloudUpload,
                                enabled = drop.files.isNotEmpty(),
                                loading = busy,
                                onClick = {
                                    onRequestNotifications()
                                    viewModel.uploadExternalDrop()
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            return@Column
        }

        // Mode 2: Owner Inbox viewer
        ownerInbox?.let { inbox ->
            SealCard(tint = SealColors.Indigo, borderColor = SealColors.Indigo.copy(alpha = 0.42f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.07f))
                            .clickable(onClick = viewModel::closeOwnerInbox),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = SealColors.TextPrimary, modifier = Modifier.size(18.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(inbox.label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Owner inbox · ${Formatters.shortId(inbox.dropId)}", color = SealColors.TextSecondary, fontSize = 12.sp)
                    }
                    SealChip(inbox.keyExchange, tint = SealColors.Cyan)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.07f))
                            .clickable(enabled = !inbox.isLoading, onClick = viewModel::refreshOwnerInbox),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = SealColors.TextPrimary, modifier = Modifier.size(17.dp))
                    }
                }
                if (!inbox.savedToVault) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SealColors.Indigo.copy(alpha = 0.14f))
                            .border(1.dp, SealColors.Indigo.copy(alpha = 0.30f), RoundedCornerShape(14.dp))
                            .clickable(onClick = viewModel::saveCurrentOwnerInboxToVault)
                            .padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Key, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(16.dp))
                        Text("Save owner key to Keystore Vault", color = SealColors.Cyan, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 7.dp))
                    }
                }
                when {
                    inbox.isLoading -> Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = SealColors.Cyan)
                    }
                    inbox.error != null -> SealStatusBanner(Icons.Rounded.Inbox, inbox.error, SealColors.ErrorRed)
                    inbox.files.isEmpty() -> Text(
                        "No files received yet. Share the drop link so others can upload encrypted files.",
                        color = SealColors.TextSecondary,
                        fontSize = 13.sp,
                    )
                    else -> {
                        if (inbox.failedCount > 0) {
                            SealStatusBanner(
                                Icons.Rounded.Inbox,
                                "${inbox.failedCount} unreadable file(s) skipped.",
                                SealColors.WarningAmber,
                            )
                        }
                        inbox.files.forEach { file ->
                            key(file.entry.receivedFileId) {
                                SealCard(contentPadding = 14.dp, borderColor = SealColors.BorderSubtle) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        FileTypeBadge(filename = file.metadata.filename, size = 42.dp)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                file.metadata.filename,
                                                color = SealColors.TextPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                Formatters.formatBytes(file.metadata.sizeBytes),
                                                color = SealColors.TextSecondary,
                                                fontSize = 12.sp,
                                            )
                                        }
                                    }
                                    file.metadata.note?.let { n ->
                                        Text(n, color = SealColors.Cyan, fontSize = 13.sp)
                                    }
                                    GlowPrimaryButton(
                                        text = "Decrypt & save",
                                        icon = Icons.Rounded.Download,
                                        enabled = !busy,
                                        loading = downloadingFileId == file.entry.receivedFileId,
                                        onClick = {
                                            onRequestNotifications()
                                            viewModel.downloadOwnerFile(file)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            return@Column
        }

        // Personal Sealed Inbox section
        SealCard(tint = SealColors.Cyan) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SealSectionLabel(stringResource(R.string.inbox_section_title), Icons.Rounded.Inbox, tint = SealColors.Cyan)
                if (vaultState.personalInboxes.isNotEmpty()) {
                    TextButton(onClick = {
                        createInboxMode = "create"
                        showCreateInbox = true
                    }) {
                        Text(stringResource(R.string.inbox_new_btn), color = SealColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                    }
                }
            }
            Text(
                stringResource(R.string.inbox_section_subtitle),
                color = SealColors.TextTertiary,
                fontSize = 12.sp,
            )
            if (vaultState.personalInboxes.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.04f))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.inbox_onboarding_headline),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                    Text(stringResource(R.string.inbox_step_keys), color = SealColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                    Text(stringResource(R.string.inbox_step_share), color = SealColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                    Text(stringResource(R.string.inbox_step_expiry), color = SealColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                }
                GlowPrimaryButton(
                    text = stringResource(R.string.inbox_setup_btn),
                    icon = Icons.Rounded.Inbox,
                    onClick = {
                        createInboxMode = "create"
                        showCreateInbox = true
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    TextButton(onClick = {
                        createInboxMode = "import"
                        showCreateInbox = true
                    }) {
                        Text(stringResource(R.string.inbox_import_link_btn), color = SealColors.Cyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                vaultState.personalInboxes.forEach { inbox ->
                    val unread = unreadInboxCounts[inbox.inboxId] ?: 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.05f))
                            .clickable { viewModel.openSavedPersonalInbox(inbox) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(inbox.displayName, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${if (inbox.isPaused) stringResource(R.string.inbox_status_paused) else stringResource(R.string.inbox_status_active)} · ${inbox.fingerprint.take(8)}…",
                                color = if (inbox.isPaused) SealColors.WarningAmber else SealColors.TextTertiary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        if (unread > 0) {
                            SealChip(stringResource(R.string.inbox_new_files_badge, unread), tint = SealColors.Success)
                        } else if (inbox.pendingFileCount > 0) {
                            SealChip("${inbox.pendingFileCount}", tint = SealColors.Cyan)
                        }
                        Icon(
                            Icons.Rounded.QrCode2,
                            contentDescription = "QR",
                            tint = SealColors.Cyan,
                            modifier = Modifier.size(20.dp).clickable { qrContent = inbox.displayName to inbox.publicUrl },
                        )
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = SealColors.TextTertiary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SealColors.Success.copy(alpha = 0.12f))
                        .border(1.dp, SealColors.Success.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
                        .clickable {
                            linkDeviceInbox = vaultState.personalInboxes.firstOrNull()
                            showLinkDevice = true
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Devices, contentDescription = null, tint = SealColors.Success, modifier = Modifier.size(16.dp))
                    Text(
                        stringResource(R.string.mesh_link_device_btn),
                        color = SealColors.Success,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }

        if (showCreateInbox) {
            CreatePersonalInboxDialog(
                initialMode = createInboxMode,
                isPlus = isPlus,
                busy = busy,
                onDismiss = { showCreateInbox = false },
                onCreate = { name, pin ->
                    showCreateInbox = false
                    onRequestNotifications()
                    viewModel.createPersonalInbox(name, pin)
                },
                onImport = { link ->
                    showCreateInbox = false
                    onRequestNotifications()
                    viewModel.importPersonalInboxOwnerLinkFromText(link)
                },
            )
        }

        // Default Mode: One-time disposable drop link card
        SealCard(tint = SealColors.Cyan, contentPadding = 14.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SealSectionLabel(stringResource(R.string.inbox_temp_drop_title), Icons.Rounded.Schedule, tint = SealColors.Cyan)
                SealChip("X-Wing PQ", tint = SealColors.Cyan)
            }
            Text(
                text = stringResource(R.string.inbox_temp_drop_subtitle),
                color = SealColors.TextTertiary,
                fontSize = 12.sp,
            )
            Text(
                text = receiveExpiryDescription(expiryPreset),
                color = SealColors.TextSecondary,
                fontSize = 12.5.sp,
            )
            SealSegmentedControl(
                options = RECEIVE_EXPIRY_OPTIONS,
                selected = expiryPreset,
                onSelect = { expiryPreset = it },
            )
            SealGlassTextField(
                value = label,
                onValueChange = { label = it },
                placeholder = "Label (optional, stays on this device)",
                tint = SealColors.Cyan,
            )
        }

        GlowPrimaryButton(
            text = "Create drop link",
            icon = Icons.Rounded.AddCircle,
            loading = busy,
            onClick = {
                onRequestNotifications()
                viewModel.createReceiveDrop(label, expiryPreset) {
                    label = ""
                }
            },
        )

        if (vaultState.drops.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, start = 4.dp, end = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SealSectionLabel("Active drops", Icons.Rounded.Key, tint = SealColors.Cyan)
                Text(
                    text = "${vaultState.drops.size}",
                    color = SealColors.TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }

            vaultState.drops.forEach { drop ->
                key(drop.dropId) {
                var menuOpen by remember(drop.dropId) { mutableStateOf(false) }
                SealCard(tint = SealColors.Cyan, contentPadding = 15.dp) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassIconBadge(Icons.Rounded.Inbox, tint = SealColors.Cyan, size = 40.dp)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = drop.label,
                                color = SealColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SealChip(drop.expiryPreset, icon = Icons.Rounded.Schedule, tint = SealColors.TextSecondary)
                                SealChip(drop.keyExchange, tint = SealColors.Cyan)
                            }
                        }
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable { menuOpen = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "More actions", tint = SealColors.TextTertiary, modifier = Modifier.size(19.dp))
                            }
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false },
                                containerColor = SealColors.BgRaised,
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Rename drop", color = SealColors.TextPrimary) },
                                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, tint = SealColors.TextSecondary) },
                                    onClick = {
                                        menuOpen = false
                                        renameText = drop.label
                                        renamingDrop = drop
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Remove drop", color = SealColors.ErrorRed) },
                                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = SealColors.ErrorRed) },
                                    onClick = {
                                        menuOpen = false
                                        pendingDeleteDropId = drop.dropId
                                    },
                                )
                            }
                        }
                    }

                    val activeHandoff = dropHandoff?.takeIf { it.first == drop.dropId }?.second
                    if (activeHandoff != null) {
                        LinkCard(
                            title = "10-min handoff code",
                            link = activeHandoff.code,
                            icon = Icons.Rounded.Smartphone,
                            tint = SealColors.Cyan,
                            context = context,
                            onCopied = { viewModel.showMessage(copiedMessage) },
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(SealColors.Cyan.copy(alpha = 0.12f))
                                .border(1.dp, SealColors.Cyan.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                                .clickable { viewModel.openVaultDropInbox(drop) },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Inbox, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(16.dp))
                            Text("Open files", color = SealColors.Cyan, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, modifier = Modifier.padding(start = 6.dp))
                        }
                        SquareDropAction(
                            icon = Icons.Rounded.QrCode2,
                            tint = SealColors.Cyan,
                            contentDescription = "Show drop QR",
                            onClick = { qrContent = drop.label to drop.dropUrl },
                        )
                        SquareDropAction(
                            icon = Icons.Rounded.Share,
                            tint = SealColors.TextSecondary,
                            contentDescription = "Share drop link",
                            onClick = { sharePlainText(context, drop.label, drop.dropUrl) },
                        )
                        SquareDropAction(
                            icon = Icons.Rounded.Smartphone,
                            tint = SealColors.Indigo,
                            contentDescription = "Create handoff code",
                            onClick = {
                                if (dropHandoffBusyId != drop.dropId) {
                                    viewModel.createDropHandoff(drop)
                                }
                            },
                        )
                    }
                }
                }
            }
        } else {
            SealCard(contentPadding = 14.dp) {
                Text(
                    "Owner private keys stay encrypted with AES-256-GCM inside Android Keystore and never leave this device.",
                    color = SealColors.TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
            }
        }

        Spacer(Modifier.height(18.dp))
    }

    qrContent?.let { (title, url) ->
        QrCodeDialog(
            title = title,
            subtitle = "Scan to upload files directly into this drop",
            content = url,
            onDismiss = { qrContent = null },
        )
    }

    if (showLinkDevice) {
        DeviceLinkModalSheet(
            sourceInbox = linkDeviceInbox,
            viewModel = viewModel,
            onDismiss = { showLinkDevice = false },
        )
    }

    renamingDrop?.let { drop ->
        AlertDialog(
            onDismissRequest = { renamingDrop = null },
            containerColor = SealColors.BgRaised,
            title = { Text("Rename drop", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Stored only on this device.", color = SealColors.TextSecondary, fontSize = 12.5.sp)
                    SealGlassTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        placeholder = "Drop label",
                        tint = SealColors.Cyan,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameDrop(drop.dropId, renameText)
                    renamingDrop = null
                }) { Text("Save", color = SealColors.Cyan, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { renamingDrop = null }) { Text("Cancel", color = SealColors.TextSecondary) }
            },
        )
    }

    pendingDeleteDropId?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDeleteDropId = null },
            containerColor = SealColors.BgRaised,
            title = { Text("Remove drop from vault?", color = Color.White) },
            text = {
                Text(
                    "Without the owner key you will not be able to decrypt future files uploaded to this drop.",
                    color = SealColors.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeDropFromVault(id)
                    pendingDeleteDropId = null
                }) { Text("Remove", color = SealColors.ErrorRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDropId = null }) { Text("Cancel", color = SealColors.TextSecondary) }
            },
        )
    }
}

@Composable
private fun SquareDropAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(shape)
            .background(tint.copy(alpha = 0.11f))
            .border(1.dp, tint.copy(alpha = 0.24f), shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(18.dp))
    }
}
