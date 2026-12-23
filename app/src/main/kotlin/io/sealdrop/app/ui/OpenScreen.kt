package io.sealdrop.app.ui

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
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.sealdrop.app.R
import io.sealdrop.app.SealDropViewModel
import io.sealdrop.app.qr.QrScannerDialog
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.SealBadge
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealScreenHeader
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SecureClipboard

@Composable
fun OpenScreen(
    viewModel: SealDropViewModel,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val input by viewModel.openInput.collectAsState()
    val busy by viewModel.openBusy.collectAsState()
    val activeTransfer by viewModel.activeTransfer.collectAsState()
    val pendingSecret by viewModel.pendingSecretLink.collectAsState()
    val preview by viewModel.openPreview.collectAsState()
    val lastDownload by viewModel.lastDownload.collectAsState()
    val deleteState by viewModel.deleteState.collectAsState()

    var secret by remember { mutableStateOf("") }
    var showScanner by remember { mutableStateOf(false) }
    var confirmRevoke by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SealScreenHeader(
            title = stringResource(R.string.tab_open),
            subtitle = stringResource(R.string.open_subtitle),
        )

        if (activeTransfer != null && busy) {
            ActiveTransferCard(progress = activeTransfer!!, onCancel = viewModel::cancelTransfer)
        }

        lastDownload?.let { dl ->
            SavedDownloadCard(download = dl, context = context, onDismiss = viewModel::dismissLastDownload)
        }

        SealCard {
            SealSectionLabel("Link or Handoff Code", Icons.Filled.LockOpen)
            OutlinedTextField(
                value = input,
                onValueChange = viewModel::updateOpenInput,
                label = { Text("https://sealdrop.io/s/... or ABCDEF 123 456 789") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val pasted = SecureClipboard.readText(context)
                        if (pasted != null) {
                            viewModel.handleIncomingUrlOrCode(pasted)
                        } else {
                            viewModel.showMessage("Clipboard is empty.")
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Paste", modifier = Modifier.padding(start = 6.dp))
                }
                OutlinedButton(
                    onClick = { showScanner = true },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Scan QR", modifier = Modifier.padding(start = 6.dp))
                }
            }
            GlowPrimaryButton(
                text = "Open",
                icon = Icons.Filled.LockOpen,
                enabled = input.isNotBlank(),
                loading = busy && pendingSecret == null && preview == null,
                onClick = { viewModel.handleIncomingUrlOrCode(input) },
            )
        }

        pendingSecret?.let { link ->
            SealCard(borderColor = SealColors.WarningAmber.copy(alpha = 0.40f)) {
                SealSectionLabel(
                    if (link.isAccessCode) "Access Code Required" else "Passphrase Required",
                    Icons.Filled.Lock,
                    tint = SealColors.WarningAmber,
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(if (link.isAccessCode) "XXXX-XXXX" else "Passphrase") },
                    visualTransformation = if (link.isAccessCode) {
                        androidx.compose.ui.text.input.VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                GlowPrimaryButton(
                    text = "Unlock Metadata",
                    icon = Icons.Filled.LockOpen,
                    enabled = secret.isNotBlank(),
                    loading = busy,
                    onClick = {
                        viewModel.unlockPendingSend(secret)
                        secret = ""
                    },
                )
            }
        }

        preview?.let { item ->
            SealCard(borderColor = SealColors.Success.copy(alpha = 0.40f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = item.metadata.filename,
                        color = SealColors.TextPrimary,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    SealBadge(Formatters.formatBytes(item.metadata.sizeBytes), tint = SealColors.Cyan)
                }
                Text(
                    text = buildString {
                        append("Expires: ")
                        append(item.expiresAt.take(16).replace('T', ' '))
                        if (item.remainingDownloads > 0) {
                            append(" · ${item.remainingDownloads} download(s) left")
                        }
                    },
                    color = SealColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                item.metadata.note?.let { n ->
                    Text(
                        text = n,
                        color = SealColors.Cyan,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                GlowPrimaryButton(
                    text = "Decrypt & Save to Downloads",
                    icon = Icons.Filled.Download,
                    loading = busy,
                    onClick = {
                        onRequestNotifications()
                        viewModel.downloadPreviewFile()
                    },
                )
            }
        }

        deleteState?.let { del ->
            SealCard(borderColor = SealColors.ErrorRed.copy(alpha = 0.40f)) {
                SealSectionLabel("Revoke / Delete Link", Icons.Filled.DeleteForever, tint = SealColors.ErrorRed)
                when {
                    del.isLoading -> CircularProgressIndicator()
                    del.deleted -> Text(
                        "File permanently deleted and storage cleaned.",
                        color = SealColors.Success,
                        fontWeight = FontWeight.SemiBold,
                    )
                    del.error != null -> Text(del.error, color = SealColors.ErrorRed)
                    del.status != null -> {
                        val s = del.status
                        Text("Status: ${s.status}", color = SealColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Storage cleaned: ${if (s.storageCleaned) "Yes" else "No"} · Expires: ${s.expiresAt.take(16).replace('T', ' ')}",
                            color = SealColors.TextSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (s.status == "active" || s.status == "available") {
                            GlowPrimaryButton(
                                text = "Revoke & Delete File",
                                icon = Icons.Filled.DeleteForever,
                                containerColor = SealColors.ErrorRed,
                                onClick = { confirmRevoke = true },
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    if (showScanner) {
        QrScannerDialog(
            onResult = { scanned ->
                showScanner = false
                viewModel.handleIncomingUrlOrCode(scanned)
            },
            onDismiss = { showScanner = false },
        )
    }

    if (confirmRevoke) {
        AlertDialog(
            onDismissRequest = { confirmRevoke = false },
            containerColor = SealColors.BgRaised,
            title = { Text("Delete this encrypted file?", color = SealColors.TextPrimary) },
            text = {
                Text("This permanently revokes the share link and deletes the encrypted blobs.", color = SealColors.TextSecondary)
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRevoke = false
                    viewModel.revokeDeleteLink()
                }) { Text("Delete", color = SealColors.ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRevoke = false }) { Text("Cancel") }
            },
        )
    }
}
