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
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

private val RECEIVE_EXPIRIES = listOf(
    "one-file" to "1 file",
    "1h" to "1h",
    "today" to "Today",
    "3-files" to "3 files",
    "7d" to "7 days",
)

@Composable
fun ReceiveScreen(
    viewModel: SealDropViewModel,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.copied_to_clipboard)
    val vaultState by viewModel.vaultState.collectAsState()
    val busy by viewModel.receiveBusy.collectAsState()
    val activeTransfer by viewModel.activeTransfer.collectAsState()
    val ownerInbox by viewModel.ownerInbox.collectAsState()
    val externalDrop by viewModel.externalDrop.collectAsState()
    val dropHandoff by viewModel.dropHandoff.collectAsState()
    val lastDownload by viewModel.lastDownload.collectAsState()

    var label by remember { mutableStateOf("") }
    var expiryPreset by remember { mutableStateOf("one-file") }
    var qrContent by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingDeleteDropId by remember { mutableStateOf<String?>(null) }

    val externalPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.setExternalDropFiles(uris)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SealScreenHeader(
            title = stringResource(R.string.tab_receive),
            subtitle = stringResource(R.string.receive_subtitle),
        )

        if (activeTransfer != null && busy) {
            ActiveTransferCard(progress = activeTransfer!!, onCancel = viewModel::cancelTransfer)
        }

        lastDownload?.let { dl ->
            SavedDownloadCard(download = dl, context = context, onDismiss = viewModel::dismissLastDownload)
        }

        // Mode 1: Uploading into an external /r/<dropId> link
        externalDrop?.let { drop ->
            SealCard(borderColor = SealColors.Cyan.copy(alpha = 0.40f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = viewModel::closeExternalDrop) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = SealColors.TextPrimary)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Upload to Receive Drop",
                            color = SealColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "Drop ${Formatters.shortId(drop.dropId)}",
                            color = SealColors.TextSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    drop.session?.let { s -> SealBadge(s.keyExchange, tint = SealColors.Cyan) }
                }
                when {
                    drop.isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                    drop.error != null -> Text(drop.error, color = SealColors.ErrorRed)
                    drop.session != null -> {
                        val s = drop.session
                        Text(
                            text = if (s.isOpen) {
                                "Open — ${s.receivedFileCount} / ${s.maxFiles} files received"
                            } else {
                                "This drop is closed or expired."
                            },
                            color = if (s.isOpen) SealColors.Success else SealColors.WarningAmber,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (drop.uploadedFilename != null) {
                            Text(
                                "Uploaded encrypted file: ${drop.uploadedFilename}",
                                color = SealColors.Success,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (s.isOpen) {
                            OutlinedButton(
                                onClick = { externalPicker.launch(arrayOf("*/*")) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Filled.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(
                                    if (drop.files.isEmpty()) "Choose Files to Drop" else "${drop.files.size} file(s) selected",
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                            OutlinedTextField(
                                value = drop.note,
                                onValueChange = viewModel::updateExternalDropNote,
                                label = { Text("Optional encrypted note") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GlowPrimaryButton(
                                text = "Encrypt & Drop",
                                icon = Icons.Filled.CloudUpload,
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
            SealCard(borderColor = SealColors.Indigo.copy(alpha = 0.45f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = viewModel::closeOwnerInbox) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = SealColors.TextPrimary)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(inbox.label, color = SealColors.TextPrimary, fontWeight = FontWeight.Bold)
                        Text(
                            "Owner Inbox · ${Formatters.shortId(inbox.dropId)}",
                            color = SealColors.TextSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    SealBadge(inbox.keyExchange, tint = SealColors.Cyan)
                }
                if (!inbox.savedToVault) {
                    OutlinedButton(
                        onClick = viewModel::saveCurrentOwnerInboxToVault,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Save Owner Key to Keystore Vault", modifier = Modifier.padding(start = 6.dp))
                    }
                }
                when {
                    inbox.isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                    inbox.error != null -> Text(inbox.error, color = SealColors.ErrorRed)
                    inbox.files.isEmpty() -> Text(
                        "No files received yet. Share the drop link so others can upload encrypted files.",
                        color = SealColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    else -> inbox.files.forEach { file ->
                        SealCard(borderColor = SealColors.BorderSubtle) {
                            Text(
                                file.metadata.filename,
                                color = SealColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                Formatters.formatBytes(file.metadata.sizeBytes),
                                color = SealColors.TextSecondary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            file.metadata.note?.let { n ->
                                Text(n, color = SealColors.Cyan, style = MaterialTheme.typography.bodySmall)
                            }
                            GlowPrimaryButton(
                                text = "Decrypt & Save",
                                icon = Icons.Filled.Download,
                                loading = busy,
                                onClick = {
                                    onRequestNotifications()
                                    viewModel.downloadOwnerFile(file)
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            return@Column
        }

        // Default Mode: Create new Receive Drop + Vaulted drops list
        SealCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SealSectionLabel("New Receive Drop", Icons.Filled.AddBox, tint = SealColors.Cyan)
                SealBadge("X-Wing PQ", tint = SealColors.Cyan)
            }
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Drop label (e.g. Client invoices)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RECEIVE_EXPIRIES.forEach { (preset, text) ->
                    FilterChip(
                        selected = expiryPreset == preset,
                        onClick = { expiryPreset = preset },
                        label = { Text(text) },
                    )
                }
            }
            GlowPrimaryButton(
                text = "Create Post-Quantum Drop",
                icon = Icons.Filled.Inbox,
                loading = busy,
                onClick = {
                    onRequestNotifications()
                    viewModel.createReceiveDrop(label, expiryPreset)
                    label = ""
                },
            )
        }

        SealSectionLabel("Keystore Vault (${vaultState.drops.size})", Icons.Filled.Key, tint = SealColors.Indigo)
        if (vaultState.drops.isEmpty()) {
            SealCard {
                Text(
                    "Your owner private keys are encrypted with AES-256-GCM inside Android Keystore and never leave this device.",
                    color = SealColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            vaultState.drops.forEach { drop ->
                SealCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(drop.label, color = SealColors.TextPrimary, fontWeight = FontWeight.Bold)
                            Text(
                                "${Formatters.shortId(drop.dropId)} · ${drop.expiryPreset}",
                                color = SealColors.TextSecondary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        SealBadge(drop.keyExchange, tint = SealColors.Cyan)
                    }
                    LinkCopyBox(
                        label = "Public drop link",
                        value = drop.dropUrl,
                        onCopy = {
                            SecureClipboard.copy(context, "SealDrop drop link", drop.dropUrl, sensitive = false)
                            viewModel.showMessage(copiedMessage)
                        },
                    )
                    if (dropHandoff?.first == drop.dropId) {
                        LinkCopyBox(
                            label = "10-min Handoff code",
                            value = dropHandoff!!.second.code,
                            tint = SealColors.Cyan,
                            onCopy = {
                                SecureClipboard.copy(context, "Handoff code", dropHandoff!!.second.code, sensitive = true)
                                viewModel.showMessage(copiedMessage)
                            },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.openVaultDropInbox(drop) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.Inbox, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("Inbox", modifier = Modifier.padding(start = 6.dp))
                        }
                        IconButton(onClick = { sharePlainText(context, drop.label, drop.dropUrl) }) {
                            Icon(Icons.Filled.Share, contentDescription = "Share drop link", tint = SealColors.TextPrimary)
                        }
                        IconButton(onClick = { qrContent = drop.label to drop.dropUrl }) {
                            Icon(Icons.Filled.QrCode2, contentDescription = "Show QR", tint = SealColors.TextPrimary)
                        }
                        IconButton(onClick = { viewModel.createDropHandoff(drop) }) {
                            Icon(Icons.Filled.Smartphone, contentDescription = "Handoff code", tint = SealColors.Cyan)
                        }
                        IconButton(onClick = { pendingDeleteDropId = drop.dropId }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove drop", tint = SealColors.ErrorRed)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    qrContent?.let { (title, url) ->
        QrCodeDialog(title = title, content = url, onDismiss = { qrContent = null })
    }

    pendingDeleteDropId?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDeleteDropId = null },
            containerColor = SealColors.BgRaised,
            title = { Text("Remove drop from vault?", color = SealColors.TextPrimary) },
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
                }) { Text("Remove", color = SealColors.ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDropId = null }) { Text("Cancel") }
            },
        )
    }
}
