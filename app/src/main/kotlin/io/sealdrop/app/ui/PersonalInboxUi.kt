package io.sealdrop.app.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.sealdrop.app.ExternalInboxUploadState
import io.sealdrop.app.OpenPersonalInboxState
import io.sealdrop.app.R
import io.sealdrop.app.SealDropViewModel
import io.sealdrop.app.qr.QrCodeGenerator
import io.sealdrop.app.security.VaultInboxEntry
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlassIconBadge
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.MorphingCopyButton
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SealStatusBanner
import io.sealdrop.app.theme.SecureClipboard
import io.sealdrop.app.theme.SubtleDivider

@Composable
fun CreatePersonalInboxDialog(
    initialMode: String = "create",
    isPlus: Boolean = false,
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreate: (displayName: String, pin: String) -> Unit,
    onImport: (ownerLink: String) -> Unit,
) {
    val defaultName = stringResource(R.string.inbox_default_name)
    var mode by remember(initialMode) { mutableStateOf(initialMode) }
    var displayName by remember { mutableStateOf(defaultName) }
    var requirePin by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var ownerLink by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SealColors.BgSurface,
        title = { Text(stringResource(R.string.inbox_section_title), color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SealSegmentedControl(
                    options = listOf(
                        "create" to stringResource(R.string.inbox_create_tab),
                        "import" to stringResource(R.string.inbox_restore_tab),
                    ),
                    selected = mode,
                    onSelect = { mode = it },
                )
                if (mode == "create") {
                    Text(
                        stringResource(if (isPlus) R.string.inbox_limits_plus else R.string.inbox_limits_free),
                        color = SealColors.TextTertiary,
                        fontSize = 11.5.sp,
                    )
                    SealGlassTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        placeholder = stringResource(R.string.inbox_name_placeholder),
                        tint = SealColors.Cyan,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            stringResource(R.string.inbox_require_pin_toggle),
                            color = SealColors.TextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Switch(
                            checked = requirePin,
                            onCheckedChange = { requirePin = it },
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = SealColors.Cyan,
                                checkedThumbColor = Color.White,
                            ),
                        )
                    }
                    if (requirePin) {
                        SealGlassTextField(
                            value = pin,
                            onValueChange = { pin = it },
                            placeholder = stringResource(R.string.inbox_pin_placeholder),
                            tint = SealColors.Cyan,
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.inbox_restore_hint),
                        color = SealColors.TextTertiary,
                        fontSize = 11.5.sp,
                    )
                    SealGlassTextField(
                        value = ownerLink,
                        onValueChange = { ownerLink = it },
                        placeholder = stringResource(R.string.inbox_restore_placeholder),
                        tint = SealColors.Cyan,
                    )
                }
            }
        },
        confirmButton = {
            val valid = if (mode == "create") {
                displayName.isNotBlank() && (!requirePin || pin.trim().length in 4..32)
            } else {
                ownerLink.isNotBlank()
            }
            TextButton(
                enabled = !busy && valid,
                onClick = {
                    if (mode == "create") onCreate(displayName, if (requirePin) pin else "") else onImport(ownerLink)
                },
            ) {
                Text(
                    stringResource(if (mode == "create") R.string.inbox_create_btn else R.string.inbox_restore_btn),
                    color = SealColors.Cyan,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = SealColors.TextSecondary)
            }
        },
    )
}

@Composable
fun ExternalInboxUploadCard(
    state: ExternalInboxUploadState,
    isPaired: Boolean,
    busy: Boolean,
    viewModel: SealDropViewModel,
    onRequestNotifications: () -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.setExternalInboxFiles(uris)
    }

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
                    .clickable(onClick = viewModel::closeExternalInbox),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_close), tint = SealColors.TextPrimary, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(state.info?.displayName ?: stringResource(R.string.inbox_section_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                state.computedFingerprint?.let { fp ->
                    val shortFp = "${fp.take(8)}…${fp.takeLast(6)}"
                    val verified = !state.pinnedFingerprint.isNullOrBlank() && !state.fingerprintMismatch
                    val labelText = when {
                        state.verifiedDomain != null && !state.fingerprintMismatch ->
                            "${stringResource(R.string.inbox_dns_verified, state.verifiedDomain)} · $shortFp"
                        verified -> stringResource(R.string.inbox_upload_verified, shortFp)
                        else -> stringResource(R.string.inbox_upload_key, shortFp)
                    }
                    Text(
                        labelText,
                        color = if (verified || (state.verifiedDomain != null && !state.fingerprintMismatch)) SealColors.Success else SealColors.TextTertiary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            if (state.info != null && !state.fingerprintMismatch) {
                TextButton(onClick = viewModel::togglePairExternalInbox) {
                    Text(
                        if (isPaired) stringResource(R.string.inbox_paired) else "+ ${stringResource(R.string.inbox_pair)}",
                        color = if (isPaired) SealColors.Success else SealColors.Cyan,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        when {
            state.isLoading -> Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = SealColors.Cyan)
            }
            state.fingerprintMismatch -> SealStatusBanner(
                Icons.Rounded.Inbox,
                state.unavailableMessage ?: stringResource(R.string.inbox_upload_fp_mismatch),
                SealColors.ErrorRed,
            )
            state.unavailableMessage != null -> SealStatusBanner(
                Icons.Rounded.Inbox,
                state.unavailableMessage,
                SealColors.WarningAmber,
            )
            state.info != null -> {
                val info = state.info
                state.error?.let { SealStatusBanner(Icons.Rounded.Inbox, it, SealColors.ErrorRed) }
                state.uploadedFilename?.let { name ->
                    SealStatusBanner(Icons.Rounded.CloudUpload, stringResource(R.string.inbox_upload_delivered, name), SealColors.Success)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(15.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, SealColors.Cyan.copy(alpha = 0.30f), RoundedCornerShape(15.dp))
                        .clickable(enabled = !busy) {
                            runCatching { picker.launch(arrayOf("*/*")) }
                                .onFailure { viewModel.showMessage("No file picker available.") }
                        }
                        .padding(vertical = 13.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(18.dp))
                    Text(
                        if (state.files.isEmpty()) stringResource(R.string.inbox_upload_choose_files) else stringResource(R.string.inbox_upload_selected_count, state.files.size),
                        color = SealColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 7.dp),
                    )
                }
                SealGlassTextField(
                    value = state.senderName,
                    onValueChange = { viewModel.updateExternalInboxFields(senderName = it) },
                    placeholder = stringResource(R.string.inbox_upload_sender_placeholder),
                    tint = SealColors.Cyan,
                )
                SealGlassTextField(
                    value = state.note,
                    onValueChange = { viewModel.updateExternalInboxFields(note = it) },
                    placeholder = stringResource(R.string.inbox_upload_note_placeholder),
                    tint = SealColors.Cyan,
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                if (info.requiresPin) {
                    SealGlassTextField(
                        value = state.uploadPin,
                        onValueChange = { viewModel.updateExternalInboxFields(pin = it) },
                        placeholder = stringResource(R.string.inbox_upload_pin_placeholder),
                        tint = SealColors.Cyan,
                    )
                }
                GlowPrimaryButton(
                    text = stringResource(R.string.inbox_send_btn),
                    icon = Icons.Rounded.CloudUpload,
                    enabled = state.files.isNotEmpty() && (!info.requiresPin || state.uploadPin.isNotBlank()),
                    loading = busy,
                    onClick = {
                        onRequestNotifications()
                        viewModel.uploadExternalInbox()
                    },
                )
            }
            state.error != null -> SealStatusBanner(Icons.Rounded.Inbox, state.error, SealColors.ErrorRed)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalInboxOwnerCard(
    state: OpenPersonalInboxState,
    downloadingFileId: String?,
    context: Context,
    viewModel: SealDropViewModel,
    onShowQr: (title: String, link: String) -> Unit,
    onLinkDevice: () -> Unit,
    onRequestNotifications: () -> Unit,
) {
    var renameDraft by remember(state.status?.displayName) { mutableStateOf(state.status?.displayName ?: "") }
    var pinDraft by remember { mutableStateOf("") }
    var showDnsTxt by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var confirmBurn by remember { mutableStateOf(false) }
    val inboxFeedback by viewModel.personalInboxFeedback.collectAsState()

    LaunchedEffect(showSettingsSheet) {
        viewModel.clearPersonalInboxFeedback()
    }

    val recoveryCopiedMsg = stringResource(R.string.inbox_recovery_copied)
    val dnsCopiedMsg = stringResource(R.string.inbox_dns_copied)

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
                    .clickable(onClick = viewModel::closePersonalInbox),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_close), tint = SealColors.TextPrimary, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(state.status?.displayName ?: stringResource(R.string.inbox_section_title), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.status?.let { s ->
                    val statusText = stringResource(if (s.isPaused) R.string.inbox_status_paused else R.string.inbox_status_active)
                    val countsText = stringResource(R.string.inbox_files_count, s.fileCount, s.maxFiles, Formatters.formatBytes(s.storageUsedBytes))
                    Text(
                        "$statusText · $countsText",
                        color = if (s.isPaused) SealColors.WarningAmber else SealColors.TextSecondary,
                        fontSize = 11.5.sp,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.07f))
                    .clickable(onClick = viewModel::refreshOpenPersonalInbox),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = SealColors.Cyan, modifier = Modifier.size(18.dp))
            }
            if (state.status != null) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.07f))
                        .clickable { showSettingsSheet = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.inbox_settings_title), tint = SealColors.TextPrimary, modifier = Modifier.size(18.dp))
                }
            }
        }

        state.status?.let { s ->
            val pct = (s.storageUsedBytes.toFloat() / s.maxStorageBytes.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { pct },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                color = SealColors.Cyan,
                trackColor = Color.White.copy(alpha = 0.1f),
            )
            if (s.isPaused) {
                SealStatusBanner(
                    Icons.Rounded.Pause,
                    stringResource(R.string.inbox_status_paused),
                    SealColors.WarningAmber,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SealColors.Cyan.copy(alpha = 0.12f))
                        .border(1.dp, SealColors.Cyan.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                        .clickable { sharePlainText(context, s.displayName, state.publicUrl) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(15.dp))
                    Text(stringResource(R.string.inbox_share_public_link), color = SealColors.Cyan, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, SealColors.Border, RoundedCornerShape(12.dp))
                        .clickable { onShowQr(s.displayName, state.publicUrl) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = SealColors.TextPrimary, modifier = Modifier.size(15.dp))
                    Text(stringResource(R.string.inbox_qr_pair), color = SealColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SealColors.Success.copy(alpha = 0.12f))
                    .border(1.dp, SealColors.Success.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
                    .clickable(onClick = onLinkDevice),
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

        state.error?.let { SealStatusBanner(Icons.Rounded.Inbox, it, SealColors.ErrorRed) }

        if (state.failedCount > 0) {
            SealStatusBanner(
                Icons.Rounded.Warning,
                stringResource(R.string.inbox_unreadable_files_skipped, state.failedCount),
                SealColors.WarningAmber,
            )
        }

        if (state.isLoading && state.files.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = SealColors.Cyan)
            }
        } else if (state.files.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .padding(horizontal = 16.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GlassIconBadge(Icons.Rounded.Inbox, tint = SealColors.Cyan, size = 40.dp)
                Text(stringResource(R.string.inbox_waiting_title), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(stringResource(R.string.inbox_waiting_subtitle), color = SealColors.TextTertiary, fontSize = 12.sp)
            }
        } else {
            state.files.forEach { file ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(file.metadata.filename, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Formatters.formatBytes(file.metadata.sizeBytes), color = SealColors.TextTertiary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        file.metadata.senderName?.let { Text(stringResource(R.string.inbox_from_sender, it), color = SealColors.TextSecondary, fontSize = 11.5.sp) }
                        file.metadata.note?.let { Text(it, color = SealColors.TextTertiary, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                    if (downloadingFileId == file.entry.fileId) {
                        CircularProgressIndicator(color = SealColors.Cyan, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = "Download",
                            tint = SealColors.Cyan,
                            modifier = Modifier.size(22.dp).clickable {
                                onRequestNotifications()
                                viewModel.downloadPersonalInboxFile(file)
                            },
                        )
                    }
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = SealColors.ErrorRed,
                        modifier = Modifier.size(20.dp).clickable { viewModel.deletePersonalInboxFile(file) },
                    )
                }
            }
        }
    }

    if (showSettingsSheet) {
        val status = state.status
        if (status != null) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showSettingsSheet = false },
                sheetState = sheetState,
                containerColor = SealColors.BgDeep,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp)
                        .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.inbox_settings_title), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showSettingsSheet = false }) {
                            Text(stringResource(R.string.action_close), color = SealColors.Cyan, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    inboxFeedback?.let { msg ->
                        SealStatusBanner(
                            icon = Icons.Rounded.Inbox,
                            text = msg,
                            tint = SealColors.Cyan,
                        )
                    }

                    SealCard(contentPadding = 14.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .clickable(onClick = viewModel::togglePausePersonalInbox)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(if (status.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(18.dp))
                            Text(
                                stringResource(if (status.isPaused) R.string.inbox_resume else R.string.inbox_pause),
                                color = SealColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        SubtleDivider()

                        SealSectionLabel(stringResource(R.string.inbox_rename_label), Icons.Rounded.Key, tint = SealColors.Accent)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(modifier = Modifier.weight(1f)) {
                                SealGlassTextField(value = renameDraft, onValueChange = { renameDraft = it }, placeholder = stringResource(R.string.inbox_rename_label), tint = SealColors.Cyan)
                            }
                            TextButton(enabled = renameDraft.isNotBlank(), onClick = { viewModel.renamePersonalInbox(renameDraft) }) {
                                Text(stringResource(R.string.inbox_save), color = SealColors.Cyan)
                            }
                        }

                        SubtleDivider()

                        SealSectionLabel(stringResource(R.string.inbox_pin_label), Icons.Rounded.Key, tint = SealColors.Accent)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(modifier = Modifier.weight(1f)) {
                                SealGlassTextField(
                                    value = pinDraft,
                                    onValueChange = { pinDraft = it },
                                    placeholder = stringResource(if (status.requiresPin) R.string.inbox_pin_new_placeholder else R.string.inbox_pin_set_placeholder),
                                    tint = SealColors.Cyan,
                                )
                            }
                            TextButton(enabled = pinDraft.trim().length in 4..32, onClick = {
                                val p = pinDraft
                                pinDraft = ""
                                viewModel.updatePinPersonalInbox(clearPin = false, newPin = p)
                            }) { Text(stringResource(R.string.inbox_pin_set), color = SealColors.Cyan) }
                            if (status.requiresPin) {
                                TextButton(onClick = { viewModel.updatePinPersonalInbox(clearPin = true, newPin = null) }) {
                                    Text(stringResource(R.string.inbox_pin_clear), color = SealColors.WarningAmber)
                                }
                            }
                        }

                        if (state.fingerprint.isNotBlank()) {
                            SubtleDivider()
                            val dnsTxtValue = "v=sealdrop1; inbox=${state.inboxId}; fp=${state.fingerprint}"
                            TextButton(onClick = { showDnsTxt = !showDnsTxt }) {
                                Text(stringResource(R.string.inbox_dns_heading), color = SealColors.TextSecondary, fontSize = 12.5.sp)
                            }
                            if (showDnsTxt) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(alpha = 0.04f))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(stringResource(R.string.inbox_dns_hint), color = SealColors.TextSecondary, fontSize = 11.sp)
                                    Text(dnsTxtValue, color = Color.White, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                                    TextButton(onClick = {
                                        SecureClipboard.copy(context, "SealDrop DNS TXT", dnsTxtValue, sensitive = false)
                                        viewModel.showPersonalInboxFeedback(dnsCopiedMsg)
                                    }) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text(stringResource(R.string.inbox_dns_copy), color = SealColors.Cyan, fontSize = 12.sp)
                                    }
                                    Text(stringResource(R.string.inbox_dns_share, state.origin), color = SealColors.TextTertiary, fontSize = 10.5.sp)
                                }
                            }
                        }
                    }

                    SealCard(tint = SealColors.WarningAmber, borderColor = SealColors.WarningAmber.copy(alpha = 0.35f), contentPadding = 14.dp) {
                        SealSectionLabel(stringResource(R.string.inbox_recovery_title), Icons.Rounded.Warning, tint = SealColors.WarningAmber)
                        Text(stringResource(R.string.inbox_recovery_warning), color = SealColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(SealColors.WarningAmber.copy(alpha = 0.14f))
                                .border(1.dp, SealColors.WarningAmber.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                .clickable {
                                    SecureClipboard.copy(context, "SealDrop Recovery Link", state.ownerUrl, sensitive = true)
                                    viewModel.showPersonalInboxFeedback(recoveryCopiedMsg)
                                }
                                .padding(vertical = 11.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Link, contentDescription = null, tint = SealColors.WarningAmber, modifier = Modifier.size(15.dp))
                            Text(stringResource(R.string.inbox_recovery_copy), color = SealColors.WarningAmber, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SealColors.ErrorRed.copy(alpha = 0.10f))
                            .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                            .clickable {
                                showSettingsSheet = false
                                confirmBurn = true
                            }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.inbox_burn_btn), color = SealColors.ErrorRed, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
            }
        }
    }

    if (confirmBurn) {
        AlertDialog(
            onDismissRequest = { confirmBurn = false },
            containerColor = SealColors.BgSurface,
            title = { Text(stringResource(R.string.inbox_burn_confirm_title), color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.inbox_burn_confirm_body), color = SealColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmBurn = false
                    viewModel.burnPersonalInbox()
                }) { Text(stringResource(R.string.inbox_burn_confirm_action), color = SealColors.ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmBurn = false }) { Text(stringResource(R.string.action_cancel), color = SealColors.TextSecondary) }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceLinkModalSheet(
    sourceInbox: VaultInboxEntry?,
    viewModel: SealDropViewModel,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val copiedMsg = stringResource(R.string.copied_to_clipboard)
    val pairHost by viewModel.twoWayPairHost.collectAsState()
    val syncShare by viewModel.inboxSyncShare.collectAsState()
    val syncBusy by viewModel.inboxSyncBusy.collectAsState()
    val syncError by viewModel.inboxSyncError.collectAsState()

    var tab by remember { mutableStateOf("pair") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(tab, sourceInbox?.inboxId) {
        if (tab == "pair" && pairHost == null) {
            viewModel.startTwoWayPairing(sourceInbox)
        } else if (tab == "sync" && syncShare == null && syncError == null && !syncBusy) {
            viewModel.startInboxOwnerSyncCode(sourceInbox)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.cancelTwoWayPairing()
            viewModel.clearInboxSyncShare()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SealColors.BgDeep,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.mesh_link_sheet_title),
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_close), color = SealColors.Cyan, fontWeight = FontWeight.SemiBold)
                }
            }

            SealSegmentedControl(
                options = listOf(
                    "pair" to stringResource(R.string.mesh_link_tab_pair),
                    "sync" to stringResource(R.string.mesh_link_tab_sync),
                ),
                selected = tab,
                onSelect = { tab = it },
            )

            if (tab == "pair") {
                val host = pairHost
                when {
                    host == null || host.isLoading -> Box(
                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator(color = SealColors.Cyan) }
                    host.completed -> SealCard(tint = SealColors.Success, contentPadding = 16.dp) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SealColors.Success, modifier = Modifier.size(48.dp))
                            Text(
                                text = stringResource(R.string.mesh_pair_done, host.pairedDeviceName ?: ""),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                            )
                            GlowPrimaryButton(
                                text = stringResource(R.string.p2p_done_btn),
                                icon = Icons.Rounded.CheckCircle,
                                brush = SealColors.SuccessButtonBrush,
                                onClick = onDismiss,
                            )
                        }
                    }
                    host.error != null -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SealStatusBanner(Icons.Rounded.Warning, host.error, SealColors.ErrorRed)
                        GlowPrimaryButton(
                            text = stringResource(R.string.mesh_pair_retry),
                            icon = Icons.Rounded.Refresh,
                            onClick = { viewModel.startTwoWayPairing(sourceInbox) },
                        )
                    }
                    else -> {
                        val qrBitmap = remember(host.shareUrl) {
                            QrCodeGenerator.generateBitmap(host.shareUrl, 512)?.asImageBitmap()
                        }
                        SealCard(tint = SealColors.Cyan, contentPadding = 16.dp) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.mesh_pair_qr_hint),
                                    color = SealColors.TextSecondary,
                                    fontSize = 12.5.sp,
                                )
                                if (qrBitmap != null) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(Color.White)
                                            .padding(14.dp),
                                    ) {
                                        Image(
                                            bitmap = qrBitmap,
                                            contentDescription = stringResource(R.string.mesh_link_tab_pair),
                                            filterQuality = FilterQuality.None,
                                            modifier = Modifier.size(210.dp),
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CircularProgressIndicator(
                                        color = SealColors.Cyan,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.mesh_pair_waiting),
                                        color = SealColors.Cyan,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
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
                                            .background(Color.White.copy(alpha = 0.06f))
                                            .border(1.dp, SealColors.Border, RoundedCornerShape(12.dp))
                                            .clickable { sharePlainText(context, host.sourceInboxName, host.shareUrl) },
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Rounded.Share, contentDescription = null, tint = SealColors.TextPrimary, modifier = Modifier.size(16.dp))
                                        Text(
                                            text = stringResource(R.string.action_share),
                                            color = SealColors.TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(start = 6.dp),
                                        )
                                    }
                                    MorphingCopyButton(
                                        textToCopy = host.shareUrl,
                                        label = host.sourceInboxName,
                                        tint = SealColors.Cyan,
                                        context = context,
                                        onCopied = { viewModel.showMessage(copiedMsg) },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val sync = syncShare
                when {
                    syncError != null -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SealStatusBanner(Icons.Rounded.Warning, syncError!!, SealColors.ErrorRed)
                        GlowPrimaryButton(
                            text = stringResource(R.string.mesh_sync_retry),
                            icon = Icons.Rounded.Refresh,
                            onClick = { viewModel.startInboxOwnerSyncCode(sourceInbox) },
                        )
                    }
                    syncBusy || sync == null -> Box(
                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(color = SealColors.WarningAmber)
                            Text(stringResource(R.string.mesh_sync_generating), color = SealColors.TextSecondary, fontSize = 12.5.sp)
                        }
                    }
                    else -> {
                        val qrBitmap = remember(sync.deepLink) {
                            QrCodeGenerator.generateBitmap(sync.deepLink, 512)?.asImageBitmap()
                        }
                        SealCard(tint = SealColors.WarningAmber, borderColor = SealColors.WarningAmber.copy(alpha = 0.35f), contentPadding = 16.dp) {
                            SealStatusBanner(Icons.Rounded.Warning, stringResource(R.string.mesh_sync_warning), SealColors.WarningAmber)
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.mesh_sync_qr_hint),
                                    color = SealColors.TextSecondary,
                                    fontSize = 12.5.sp,
                                )
                                if (qrBitmap != null) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(Color.White)
                                            .padding(14.dp),
                                    ) {
                                        Image(
                                            bitmap = qrBitmap,
                                            contentDescription = stringResource(R.string.mesh_link_tab_sync),
                                            filterQuality = FilterQuality.None,
                                            modifier = Modifier.size(200.dp),
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(SealColors.FieldFill)
                                        .border(1.dp, SealColors.Border, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = sync.code,
                                        color = Color.White,
                                        fontSize = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    MorphingCopyButton(
                                        textToCopy = sync.code,
                                        label = sync.inboxName,
                                        tint = SealColors.WarningAmber,
                                        context = context,
                                        onCopied = { viewModel.showMessage(copiedMsg) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
