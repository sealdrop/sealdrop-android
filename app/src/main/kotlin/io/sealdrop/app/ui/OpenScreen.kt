package io.sealdrop.app.ui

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.sealdrop.app.R
import io.sealdrop.app.SealDropViewModel
import io.sealdrop.app.p2p.P2PRole
import io.sealdrop.app.qr.QrScannerDialog
import io.sealdrop.app.theme.FileTypeBadge
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlassIconBadge
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealChip
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealScreenHeader
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SealStatusBanner
import io.sealdrop.app.theme.SecureClipboard
import io.sealdrop.core.crypto.HandoffCrypto
import io.sealdrop.core.crypto.SealDropLink
import io.sealdrop.core.crypto.SealDropLinks

@Composable
fun OpenScreen(
    viewModel: SealDropViewModel,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val input by viewModel.openInput.collectAsState()
    val busy by viewModel.openBusy.collectAsState()
    val pendingSecret by viewModel.pendingSecretLink.collectAsState()
    val preview by viewModel.openPreview.collectAsState()
    val lastDownload by viewModel.lastDownload.collectAsState()
    val deleteState by viewModel.deleteState.collectAsState()
    val p2pState by viewModel.p2pState.collectAsState()

    var secret by remember(pendingSecret) { mutableStateOf("") }
    var showSecret by remember(pendingSecret) { mutableStateOf(false) }
    var showScanner by remember { mutableStateOf(false) }
    var confirmRevoke by remember { mutableStateOf(false) }

    val parsedLink = remember(input) { SealDropLinks.parse(input) }
    val parsedSyncCode = remember(input) { SealDropLinks.extractSyncCode(input) }
    val parsedHandoff = remember(input) { HandoffCrypto.parseHandoffCode(input) }
    val strippedLen = remember(input) {
        input.replace(Regex("[\\s-]"), "").length
    }
    val looksLikeUrl = input.trim().startsWith("http://") || input.trim().startsWith("https://")
    val buttonTitle = when {
        parsedLink is SealDropLink.Send -> "Open download"
        parsedLink is SealDropLink.ReceiveDrop -> "Open drop"
        parsedLink is SealDropLink.Owner -> "Open owner inbox"
        parsedLink is SealDropLink.InboxUpload -> "Send to Personal Inbox"
        parsedLink is SealDropLink.InboxDomain -> "Send to Personal Inbox"
        parsedLink is SealDropLink.InboxOwner -> "Open Personal Inbox"
        parsedLink is SealDropLink.DirectP2P -> stringResource(R.string.p2p_open_btn)
        parsedLink is SealDropLink.PairDevice -> stringResource(R.string.mesh_open_pair_btn)
        parsedLink is SealDropLink.Delete -> "Inspect revoke link"
        parsedSyncCode != null -> stringResource(R.string.mesh_open_sync_btn)
        else -> "Open link"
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
            title = stringResource(R.string.tab_open),
            subtitle = stringResource(R.string.open_subtitle),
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

        if (p2pState.role == P2PRole.RECEIVING) {
            P2PReceiverCard(
                state = p2pState,
                context = context,
                onAccept = {
                    onRequestNotifications()
                    viewModel.acceptP2PReceive()
                },
                onDecline = viewModel::cancelP2P,
                onClose = { viewModel.resetP2P() },
                onMessage = viewModel::showMessage,
            )
        }

        // Focused glowing link / handoff input card matching iOS HandoffView
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SealGlassTextField(
                value = input,
                onValueChange = viewModel::updateOpenInput,
                placeholder = "Link or handoff code",
                leadingIcon = Icons.Rounded.Keyboard,
                tint = SealColors.Indigo,
                monospace = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = {
                        if (parsedLink != null || parsedHandoff != null || parsedSyncCode != null) {
                            viewModel.handleIncomingUrlOrCode(input)
                        }
                    },
                ),
                trailingContent = {
                    if (input.isEmpty()) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                                .clickable {
                                    val pasted = SecureClipboard.readText(context)
                                    if (pasted != null) {
                                        viewModel.handleIncomingUrlOrCode(pasted)
                                    } else {
                                        viewModel.showMessage("Clipboard is empty.")
                                    }
                                }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = SealColors.Accent, modifier = Modifier.size(13.dp))
                            Text(stringResource(R.string.action_paste), color = SealColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear",
                            tint = SealColors.TextTertiary,
                            modifier = Modifier
                                .size(20.dp)
                                .clickable {
                                    viewModel.updateOpenInput("")
                                    viewModel.resetOpenState()
                                },
                        )
                    }
                },
            )

            if (input.isNotBlank()) {
                val (statusIcon, statusText, statusColor) = when {
                    parsedLink is SealDropLink.Send -> Triple(Icons.Rounded.CheckCircle, "Download link — ready to open", SealColors.Success)
                    parsedLink is SealDropLink.ReceiveDrop -> Triple(Icons.Rounded.CheckCircle, "Receive drop link — ready to upload", SealColors.Success)
                    parsedLink is SealDropLink.Owner -> Triple(Icons.Rounded.CheckCircle, "Owner inbox link — ready to open", SealColors.Success)
                    parsedLink is SealDropLink.InboxUpload -> Triple(Icons.Rounded.CheckCircle, "Personal Inbox link — ready to send", SealColors.Success)
                    parsedLink is SealDropLink.InboxDomain -> Triple(Icons.Rounded.CheckCircle, "Personal Inbox domain (@${parsedLink.domain}) — ready to send", SealColors.Success)
                    parsedLink is SealDropLink.InboxOwner -> Triple(Icons.Rounded.CheckCircle, "Personal Inbox owner link — ready to open", SealColors.Success)
                    parsedLink is SealDropLink.DirectP2P -> Triple(Icons.Rounded.CheckCircle, stringResource(R.string.p2p_open_status_ready), SealColors.Success)
                    parsedLink is SealDropLink.PairDevice -> Triple(Icons.Rounded.CheckCircle, stringResource(R.string.mesh_open_pair_ready), SealColors.Success)
                    parsedLink is SealDropLink.Delete -> Triple(Icons.Rounded.CheckCircle, "Revoke link — ready to inspect", SealColors.Success)
                    parsedSyncCode != null -> Triple(Icons.Rounded.CheckCircle, stringResource(R.string.mesh_open_sync_ready), SealColors.Success)
                    parsedHandoff != null -> Triple(Icons.Rounded.CheckCircle, "Valid handoff code — ready to open", SealColors.Success)
                    looksLikeUrl -> Triple(Icons.Rounded.Link, "Paste a SealDrop /s/ or /r/ link (with #key= for downloads)", SealColors.WarningAmber)
                    strippedLen >= 15 -> Triple(Icons.Rounded.Link, "Invalid handoff code format", SealColors.WarningAmber)
                    else -> Triple(Icons.Rounded.Tag, "$strippedLen / 15 characters", SealColors.TextTertiary)
                }
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(statusIcon, contentDescription = null, tint = statusColor, modifier = Modifier.size(14.dp))
                    Text(
                        text = statusText,
                        color = statusColor,
                        fontSize = 12.sp,
                        fontFamily = if (!looksLikeUrl && parsedLink == null && parsedHandoff == null) FontFamily.Monospace else FontFamily.Default,
                    )
                }
            }
        }

        // Scan QR Action Card matching iOS HandoffView
        SealCard(
            tint = SealColors.Cyan,
            contentPadding = 14.dp,
            modifier = Modifier.clickable { showScanner = true },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassIconBadge(Icons.Rounded.QrCodeScanner, tint = SealColors.Cyan, size = 40.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.action_scan_qr), color = SealColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Scan a SealDrop link or handoff QR code", color = SealColors.TextTertiary, fontSize = 12.sp)
                }
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = SealColors.TextTertiary)
            }
        }

        GlowPrimaryButton(
            text = buttonTitle,
            icon = Icons.Rounded.LockOpen,
            enabled = parsedLink != null || parsedHandoff != null || parsedSyncCode != null,
            loading = busy && pendingSecret == null && preview == null,
            onClick = { viewModel.handleIncomingUrlOrCode(input) },
        )

        // Passphrase / Access Code Unlock Card
        pendingSecret?.let { link ->
            SealCard(tint = SealColors.WarningAmber, borderColor = SealColors.WarningAmber.copy(alpha = 0.40f)) {
                SealSectionLabel(
                    if (link.isAccessCode) "Access code required" else "Passphrase required",
                    Icons.Rounded.Lock,
                    tint = SealColors.WarningAmber,
                )
                SealGlassTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    placeholder = if (link.isAccessCode) "XXXX-XXXX" else "Enter passphrase",
                    tint = SealColors.WarningAmber,
                    monospace = true,
                    masked = !link.isAccessCode && !showSecret,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (link.isAccessCode || showSecret) KeyboardType.Ascii else KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    trailingContent = if (!link.isAccessCode) {
                        {
                            Icon(
                                imageVector = if (showSecret) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showSecret) "Hide" else "Show",
                                tint = SealColors.TextSecondary,
                                modifier = Modifier.size(20.dp).clickable { showSecret = !showSecret },
                            )
                        }
                    } else null,
                )
                GlowPrimaryButton(
                    text = "Unlock metadata",
                    icon = Icons.Rounded.LockOpen,
                    enabled = secret.isNotBlank(),
                    loading = busy,
                    onClick = {
                        viewModel.unlockPendingSend(secret) {
                            secret = ""
                        }
                    },
                )
            }
        }

        // Decrypted File Preview Card
        preview?.let { item ->
            SealCard(tint = SealColors.Success, borderColor = SealColors.Success.copy(alpha = 0.40f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FileTypeBadge(filename = item.metadata.filename, size = 46.dp)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = item.metadata.filename,
                            color = Color.White,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SealChip(Formatters.formatBytes(item.metadata.sizeBytes), tint = SealColors.Cyan)
                            SealChip(Formatters.relativeExpiry(item.expiresAt), icon = Icons.Rounded.Schedule, tint = SealColors.TextSecondary)
                        }
                    }
                }
                if (item.remainingDownloads > 0) {
                    SealStatusBanner(
                        Icons.Rounded.Download,
                        "${item.remainingDownloads} download(s) remaining before deletion.",
                        SealColors.WarningAmber,
                    )
                }
                item.metadata.note?.let { note ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            .background(SealColors.Cyan.copy(alpha = 0.10f))
                            .border(1.dp, SealColors.Cyan.copy(alpha = 0.24f), androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            .padding(12.dp),
                    ) {
                        Text(note, color = SealColors.Cyan, fontSize = 13.sp)
                    }
                }
                GlowPrimaryButton(
                    text = "Decrypt & save to Downloads",
                    icon = Icons.Rounded.Download,
                    brush = SealColors.SuccessButtonBrush,
                    loading = busy,
                    onClick = {
                        onRequestNotifications()
                        viewModel.downloadPreviewFile()
                    },
                )
            }
        }

        // Revoke / Delete Link Card
        deleteState?.let { del ->
            SealCard(tint = SealColors.ErrorRed, borderColor = SealColors.ErrorRed.copy(alpha = 0.42f)) {
                SealSectionLabel("Revoke / delete link", Icons.Rounded.DeleteForever, tint = SealColors.ErrorRed)
                when {
                    del.isLoading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = SealColors.ErrorRed)
                    }
                    del.deleted -> SealStatusBanner(
                        Icons.Rounded.CheckCircle,
                        "File permanently deleted and storage cleaned.",
                        SealColors.Success,
                    )
                    del.error != null -> SealStatusBanner(Icons.Rounded.DeleteForever, del.error, SealColors.ErrorRed)
                    del.status != null -> {
                        val s = del.status
                        Text("Status: ${s.status}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            "Storage cleaned: ${if (s.storageCleaned) "Yes" else "No"} · ${Formatters.relativeExpiry(s.expiresAt)}",
                            color = SealColors.TextSecondary,
                            fontSize = 12.5.sp,
                        )
                        if (s.status == "active" || s.status == "available") {
                            GlowPrimaryButton(
                                text = "Revoke & delete file",
                                icon = Icons.Rounded.DeleteForever,
                                solidTint = SealColors.ErrorRed,
                                onClick = { confirmRevoke = true },
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(Icons.Rounded.Shield, contentDescription = null, tint = SealColors.TextTertiary, modifier = Modifier.size(14.dp))
            Text(
                text = "Links open natively. Handoff codes are one-time and expire in 10 minutes.",
                color = SealColors.TextTertiary,
                fontSize = 12.sp,
            )
        }

        Spacer(Modifier.height(18.dp))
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
            title = { Text("Delete this encrypted file?", color = Color.White) },
            text = {
                Text("This permanently revokes the share link and deletes the encrypted blobs.", color = SealColors.TextSecondary)
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRevoke = false
                    viewModel.revokeDeleteLink()
                }) { Text("Delete", color = SealColors.ErrorRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRevoke = false }) { Text("Cancel", color = SealColors.TextSecondary) }
            },
        )
    }
}
