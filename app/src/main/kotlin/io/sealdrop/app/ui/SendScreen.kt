package io.sealdrop.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.sealdrop.app.R
import io.sealdrop.app.SealDropViewModel
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.LinkCopyBox
import io.sealdrop.app.theme.SealBadge
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealScreenHeader
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SecureClipboard
import io.sealdrop.app.transfer.ProtectionMode
import io.sealdrop.core.crypto.PaddingLevel

private val SEND_EXPIRIES = listOf(
    "open-once" to "Open once",
    "1h" to "1h",
    "today" to "Today",
    "3d" to "3 days",
    "7d" to "7 days",
)

@Composable
fun SendScreen(
    viewModel: SealDropViewModel,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.copied_to_clipboard)
    val selectedFiles by viewModel.sendFiles.collectAsState()
    val outcome by viewModel.sendOutcome.collectAsState()
    val handoff by viewModel.sendHandoff.collectAsState()
    val busy by viewModel.sendBusy.collectAsState()
    val activeTransfer by viewModel.activeTransfer.collectAsState()

    var expiryPreset by remember { mutableStateOf("open-once") }
    var paddingLevel by remember { mutableStateOf(PaddingLevel.STANDARD) }
    var protectionMode by remember { mutableStateOf(ProtectionMode.LINK_ONLY) }
    var passphrase by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var wantDeleteLink by remember { mutableStateOf(true) }
    var showQrDialog by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.addSendUris(uris, replace = false)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SealScreenHeader(
            title = stringResource(R.string.tab_send),
            subtitle = stringResource(R.string.send_subtitle),
        )

        if (activeTransfer != null && busy) {
            ActiveTransferCard(progress = activeTransfer!!, onCancel = viewModel::cancelTransfer)
        }

        SealCard {
            SealSectionLabel("Files", Icons.Filled.AttachFile)
            if (selectedFiles.isEmpty()) {
                Text(
                    text = "Pick one or more files, or share directly from any app via Android Share Sheet. Multiple files are bundled into a single encrypted ZIP.",
                    color = SealColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                selectedFiles.forEach { file ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.name,
                                color = SealColors.TextPrimary,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                            Text(
                                text = if (file.sizeBytes > 0) Formatters.formatBytes(file.sizeBytes) else "Unknown size",
                                color = SealColors.TextSecondary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                ) {
                    Icon(Icons.Filled.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        if (selectedFiles.isEmpty()) "Choose Files" else "Add More",
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                if (selectedFiles.isNotEmpty() && !busy) {
                    IconButton(onClick = viewModel::clearSendFiles) {
                        Icon(Icons.Filled.Clear, contentDescription = "Clear files", tint = SealColors.TextSecondary)
                    }
                }
            }
        }

        SealCard {
            SealSectionLabel("Expiry & Padding", Icons.Filled.Security)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SEND_EXPIRIES.forEach { (preset, label) ->
                    FilterChip(
                        selected = expiryPreset == preset,
                        onClick = { expiryPreset = preset },
                        label = { Text(label) },
                    )
                }
            }
            Text("Size padding", color = SealColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PaddingLevel.entries.forEach { level ->
                    FilterChip(
                        selected = paddingLevel == level,
                        onClick = { paddingLevel = level },
                        label = { Text(level.id.replaceFirstChar(Char::uppercase)) },
                    )
                }
            }
        }

        SealCard {
            SealSectionLabel("Protection", Icons.Filled.Lock)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = protectionMode == ProtectionMode.LINK_ONLY,
                    onClick = { protectionMode = ProtectionMode.LINK_ONLY },
                    label = { Text("Link only") },
                )
                FilterChip(
                    selected = protectionMode == ProtectionMode.PASSPHRASE,
                    onClick = { protectionMode = ProtectionMode.PASSPHRASE },
                    label = { Text("Passphrase") },
                )
                FilterChip(
                    selected = protectionMode == ProtectionMode.ACCESS_CODE,
                    onClick = { protectionMode = ProtectionMode.ACCESS_CODE },
                    label = { Text("Access code") },
                )
            }
            if (protectionMode == ProtectionMode.PASSPHRASE) {
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Passphrase (min 8 chars)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Optional encrypted note") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Include revoke/delete link", color = SealColors.TextPrimary)
                Switch(checked = wantDeleteLink, onCheckedChange = { wantDeleteLink = it })
            }
        }

        GlowPrimaryButton(
            text = "Encrypt & Send",
            icon = Icons.Filled.CloudUpload,
            enabled = selectedFiles.isNotEmpty(),
            loading = busy,
            onClick = {
                onRequestNotifications()
                viewModel.startSend(
                    expiryPreset = expiryPreset,
                    paddingLevel = paddingLevel,
                    protectionMode = protectionMode,
                    passphrase = passphrase,
                    note = note,
                    wantDeleteLink = wantDeleteLink,
                )
            },
        )

        outcome?.let { result ->
            SealCard(borderColor = SealColors.Success.copy(alpha = 0.45f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Encrypted Link Ready",
                        color = SealColors.Success,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    SealBadge("AES-256-GCM", tint = SealColors.Success)
                }
                LinkCopyBox(
                    label = "Share link",
                    value = result.shareUrl,
                    onCopy = {
                        SecureClipboard.copy(context, "SealDrop link", result.shareUrl, sensitive = true)
                        viewModel.showMessage(copiedMessage)
                    },
                )
                result.accessCode?.let { code ->
                    LinkCopyBox(
                        label = "Access code (share separately)",
                        value = code,
                        tint = SealColors.Cyan,
                        onCopy = {
                            SecureClipboard.copy(context, "SealDrop access code", code, sensitive = true)
                            viewModel.showMessage(copiedMessage)
                        },
                    )
                }
                result.deleteUrl?.let { deleteUrl ->
                    LinkCopyBox(
                        label = "Revoke / delete link (keep private)",
                        value = deleteUrl,
                        isWarning = true,
                        onCopy = {
                            SecureClipboard.copy(context, "SealDrop delete link", deleteUrl, sensitive = true)
                            viewModel.showMessage(copiedMessage)
                        },
                    )
                }
                handoff?.let { code ->
                    LinkCopyBox(
                        label = "10-min Handoff code",
                        value = code.code,
                        tint = SealColors.Cyan,
                        onCopy = {
                            SecureClipboard.copy(context, "SealDrop handoff", code.code, sensitive = true)
                            viewModel.showMessage(copiedMessage)
                        },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { sharePlainText(context, result.filename, result.shareUrl) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Share", modifier = Modifier.padding(start = 6.dp))
                    }
                    OutlinedButton(
                        onClick = { showQrDialog = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("QR", modifier = Modifier.padding(start = 6.dp))
                    }
                }
                if (handoff == null) {
                    OutlinedButton(
                        onClick = viewModel::createSendHandoff,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Smartphone, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Create 10-min Handoff Code", modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    if (showQrDialog && outcome != null) {
        QrCodeDialog(
            title = "Scan to open file",
            content = outcome!!.shareUrl,
            onDismiss = { showQrDialog = false },
        )
    }
}
