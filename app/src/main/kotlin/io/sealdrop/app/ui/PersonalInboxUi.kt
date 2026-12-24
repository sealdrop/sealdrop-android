package io.sealdrop.app.ui

import android.content.Context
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealChip
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SealStatusBanner
import io.sealdrop.app.theme.SecureClipboard

@Composable
fun CreatePersonalInboxDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreate: (displayName: String, pin: String) -> Unit,
    onImport: (ownerLink: String) -> Unit,
) {
    var mode by remember { mutableStateOf("create") }
    var displayName by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var ownerLink by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SealColors.BgSurface,
        title = { Text("Personal Sealed Inbox", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SealSegmentedControl(
                    options = listOf("create" to "Create", "import" to "Restore"),
                    selected = mode,
                    onSelect = { mode = it },
                )
                if (mode == "create") {
                    Text(
                        "Free: 1 inbox · 50 files · 5 GiB · 2 GiB/file · 14d retention · 90d auto-pause.",
                        color = SealColors.TextTertiary,
                        fontSize = 11.5.sp,
                    )
                    SealGlassTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        placeholder = "Display name (e.g. Alex's Phone)",
                        tint = SealColors.Cyan,
                    )
                    SealGlassTextField(
                        value = pin,
                        onValueChange = { pin = it },
                        placeholder = "Optional upload PIN (4–32 chars)",
                        tint = SealColors.Cyan,
                    )
                } else {
                    Text(
                        "Paste your saved owner link (/to/.../owner#sk=...&ot=...) to manage your inbox here.",
                        color = SealColors.TextTertiary,
                        fontSize = 11.5.sp,
                    )
                    SealGlassTextField(
                        value = ownerLink,
                        onValueChange = { ownerLink = it },
                        placeholder = "https://sealdrop.io/to/…/owner#sk=…&ot=…",
                        tint = SealColors.Cyan,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && (if (mode == "create") displayName.isNotBlank() else ownerLink.isNotBlank()),
                onClick = {
                    if (mode == "create") onCreate(displayName, pin) else onImport(ownerLink)
                },
            ) {
                Text(if (mode == "create") "Create" else "Restore", color = SealColors.Cyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = SealColors.TextSecondary)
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
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = SealColors.TextPrimary, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(state.info?.displayName ?: "Personal Inbox", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                state.computedFingerprint?.let { fp ->
                    val verified = !state.pinnedFingerprint.isNullOrBlank() && !state.fingerprintMismatch
                    val labelText = when {
                        state.verifiedDomain != null && !state.fingerprintMismatch ->
                            "${stringResource(R.string.inbox_dns_verified, state.verifiedDomain)} · ${fp.take(8)}…${fp.takeLast(6)}"
                        verified -> "Verified · ${fp.take(8)}…${fp.takeLast(6)}"
                        else -> "Key · ${fp.take(8)}…${fp.takeLast(6)}"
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
                state.unavailableMessage ?: "Public key fingerprint mismatch. Upload blocked.",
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
                    SealStatusBanner(Icons.Rounded.CloudUpload, "Sealed & delivered: $name", SealColors.Success)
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
                        if (state.files.isEmpty()) "Choose file(s) to send" else "${state.files.size} file(s) selected",
                        color = SealColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 7.dp),
                    )
                }
                SealGlassTextField(
                    value = state.senderName,
                    onValueChange = { viewModel.updateExternalInboxFields(senderName = it) },
                    placeholder = "Your name (optional, encrypted)",
                    tint = SealColors.Cyan,
                )
                SealGlassTextField(
                    value = state.note,
                    onValueChange = { viewModel.updateExternalInboxFields(note = it) },
                    placeholder = "Note (optional, encrypted)",
                    tint = SealColors.Cyan,
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                if (info.requiresPin) {
                    SealGlassTextField(
                        value = state.uploadPin,
                        onValueChange = { viewModel.updateExternalInboxFields(pin = it) },
                        placeholder = "Upload PIN",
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

@Composable
fun PersonalInboxOwnerCard(
    state: OpenPersonalInboxState,
    downloadingFileId: String?,
    context: Context,
    viewModel: SealDropViewModel,
    onShowQr: (title: String, link: String) -> Unit,
    onRequestNotifications: () -> Unit,
) {
    var renameDraft by remember(state.status?.displayName) { mutableStateOf(state.status?.displayName ?: "") }
    var pinDraft by remember { mutableStateOf("") }
    var showDnsTxt by remember { mutableStateOf(false) }
    var confirmBurn by remember { mutableStateOf(false) }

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
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = SealColors.TextPrimary, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(state.status?.displayName ?: "Personal Inbox", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                state.status?.let { s ->
                    Text(
                        "${if (s.isPaused) "Paused" else "Accepting"} · ${s.fileCount}/${s.maxFiles} files · ${Formatters.formatBytes(s.storageUsedBytes)}",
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
        }

        state.status?.let { s ->
            val pct = (s.storageUsedBytes.toFloat() / s.maxStorageBytes.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { pct },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                color = SealColors.Cyan,
                trackColor = Color.White.copy(alpha = 0.1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    SecureClipboard.copy(context, "SealDrop Inbox Link", state.publicUrl, sensitive = false)
                    viewModel.showMessage("Public inbox link copied.")
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Public Link", color = SealColors.Cyan, fontSize = 12.sp)
                }
                TextButton(onClick = { onShowQr(s.displayName, state.publicUrl) }) {
                    Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("QR", color = SealColors.Cyan, fontSize = 12.sp)
                }
                TextButton(onClick = viewModel::togglePausePersonalInbox) {
                    Icon(if (s.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, contentDescription = null, tint = SealColors.TextPrimary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(if (s.isPaused) "Resume" else "Pause", color = SealColors.TextPrimary, fontSize = 12.sp)
                }
            }
        }

        state.error?.let { SealStatusBanner(Icons.Rounded.Inbox, it, SealColors.ErrorRed) }

        if (state.isLoading && state.files.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = SealColors.Cyan)
            }
        } else if (state.files.isEmpty()) {
            Text("No pending files yet. Share your public link or QR code.", color = SealColors.TextTertiary, fontSize = 12.5.sp)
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
                        file.metadata.senderName?.let { Text("From: $it", color = SealColors.TextSecondary, fontSize = 11.5.sp) }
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
                        contentDescription = "Delete",
                        tint = SealColors.ErrorRed,
                        modifier = Modifier.size(20.dp).clickable { viewModel.deletePersonalInboxFile(file) },
                    )
                }
            }
        }

        state.status?.let { s ->
            SealSectionLabel("Controls", Icons.Rounded.Key, tint = SealColors.Accent)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    SealGlassTextField(value = renameDraft, onValueChange = { renameDraft = it }, placeholder = "Display name", tint = SealColors.Cyan)
                }
                TextButton(onClick = { viewModel.renamePersonalInbox(renameDraft) }) { Text("Save", color = SealColors.Cyan) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    SealGlassTextField(
                        value = pinDraft,
                        onValueChange = { pinDraft = it },
                        placeholder = if (s.requiresPin) "New PIN (replaces)" else "Set PIN (4–32)",
                        tint = SealColors.Cyan,
                    )
                }
                TextButton(enabled = pinDraft.trim().length in 4..32, onClick = {
                    val p = pinDraft
                    pinDraft = ""
                    viewModel.updatePinPersonalInbox(clearPin = false, newPin = p)
                }) { Text("Set", color = SealColors.Cyan) }
                if (s.requiresPin) {
                    TextButton(onClick = { viewModel.updatePinPersonalInbox(clearPin = true, newPin = null) }) {
                        Text("Clear", color = SealColors.WarningAmber)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = {
                    SecureClipboard.copy(context, "SealDrop Recovery Link", state.ownerUrl, sensitive = true)
                    viewModel.showMessage("Private recovery link copied — store safely!")
                }) {
                    Icon(Icons.Rounded.Link, contentDescription = null, tint = SealColors.WarningAmber, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Recovery Link", color = SealColors.WarningAmber, fontSize = 12.sp)
                }
                TextButton(onClick = { confirmBurn = true }) {
                    Text("Burn Inbox", color = SealColors.ErrorRed, fontSize = 12.sp)
                }
            }

            if (state.fingerprint.isNotBlank()) {
                val dnsTxtValue = "v=sealdrop1; inbox=${state.inboxId}; fp=${state.fingerprint}"
                TextButton(onClick = { showDnsTxt = !showDnsTxt }) {
                    Text(
                        stringResource(R.string.inbox_dns_heading),
                        color = SealColors.TextSecondary,
                        fontSize = 12.sp,
                    )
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
                        val dnsCopiedMsg = stringResource(R.string.inbox_dns_copied)
                        TextButton(onClick = {
                            SecureClipboard.copy(context, "SealDrop DNS TXT", dnsTxtValue, sensitive = false)
                            viewModel.showMessage(dnsCopiedMsg)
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
    }

    if (confirmBurn) {
        AlertDialog(
            onDismissRequest = { confirmBurn = false },
            containerColor = SealColors.BgSurface,
            title = { Text("Burn inbox permanently?", color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text("All pending encrypted files will be deleted and the public link will stop working immediately.", color = SealColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmBurn = false
                    viewModel.burnPersonalInbox()
                }) { Text("Burn Inbox", color = SealColors.ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmBurn = false }) { Text("Cancel", color = SealColors.TextSecondary) }
            },
        )
    }
}
