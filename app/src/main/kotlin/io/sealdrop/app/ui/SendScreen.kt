package io.sealdrop.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.sealdrop.app.R
import io.sealdrop.app.SealDropViewModel
import io.sealdrop.app.p2p.P2PRole
import io.sealdrop.app.security.VaultPairedTarget
import io.sealdrop.app.theme.FileTypeBadge
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.MorphingCopyButton
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealChip
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealScreenHeader
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SealStatusBanner
import io.sealdrop.app.theme.SubtleDivider
import io.sealdrop.app.transfer.ProtectionMode
import io.sealdrop.core.crypto.Padding
import io.sealdrop.core.crypto.PaddingLevel
import io.sealdrop.core.crypto.PassphraseCrypto

private enum class SendDeliveryMode { CLOUD, DIRECT_P2P }

private val SEND_EXPIRY_OPTIONS = listOf(
    "open-once" to "Once",
    "1h" to "1h",
    "today" to "Today",
    "3d" to "3d",
    "7d" to "7d",
)

private val PROTECTION_OPTIONS = listOf(
    ProtectionMode.LINK_ONLY to "None",
    ProtectionMode.PASSPHRASE to "Passphrase",
    ProtectionMode.ACCESS_CODE to "Code",
)

private val PADDING_OPTIONS = listOf(
    PaddingLevel.STANDARD to "Standard",
    PaddingLevel.ENHANCED to "Enhanced",
    PaddingLevel.MAXIMUM to "Maximum",
)

@Composable
fun SendScreen(
    viewModel: SealDropViewModel,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.copied_to_clipboard)
    val selectedFiles by viewModel.sendFiles.collectAsState()
    val vaultState by viewModel.vaultState.collectAsState()
    val busy by viewModel.sendBusy.collectAsState()
    val p2pState by viewModel.p2pState.collectAsState()
    val nearbyDevices by viewModel.nearbyDevices.collectAsState()
    val activeBeam by viewModel.activeBeam.collectAsState()
    val lanTransferState by viewModel.lanTransferState.collectAsState()
    val resetToken by viewModel.sendDraftResetToken.collectAsState()

    var deliveryMode by remember { mutableStateOf(SendDeliveryMode.CLOUD) }
    var beamDialogTarget by remember { mutableStateOf<VaultPairedTarget?>(null) }
    var beamPinDraft by remember { mutableStateOf("") }
    var expiryPreset by remember { mutableStateOf("open-once") }
    var paddingLevel by remember { mutableStateOf(PaddingLevel.STANDARD) }
    var protectionMode by remember { mutableStateOf(ProtectionMode.LINK_ONLY) }
    var passphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    var accessCode by remember { mutableStateOf(PassphraseCrypto.generateAccessCode()) }
    var note by remember { mutableStateOf("") }
    var wantDeleteLink by remember { mutableStateOf(true) }
    var showMoreOptions by remember { mutableStateOf(false) }
    var showSecretTextSheet by remember { mutableStateOf(false) }
    var secretTextError by remember { mutableStateOf<String?>(null) }
    var qrPayload by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(resetToken) {
        if (resetToken > 0) {
            passphrase = ""
            showPassphrase = false
            accessCode = PassphraseCrypto.generateAccessCode()
            note = ""
            showMoreOptions = false
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.addSendUris(uris, replace = false)
    }

    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.addSendUris(uris.take(25), replace = false)
    }

    fun launchFilePicker() {
        if (busy) return
        runCatching { filePicker.launch(arrayOf("*/*")) }
            .onFailure { viewModel.showMessage("No file picker available on this device.") }
    }

    fun launchMediaPicker() {
        if (busy) return
        val ok = runCatching {
            mediaPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
            )
        }.isSuccess
        if (!ok) launchFilePicker()
    }

    val hasFiles = selectedFiles.isNotEmpty()
    val totalSizeBytes = selectedFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    val limitLabel = if (!vaultState.plusToken.isNullOrBlank()) "25 GB" else "2 GB"
    val canSend = hasFiles && (protectionMode != ProtectionMode.PASSPHRASE || passphrase.length >= 8)

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(top = 14.dp, bottom = if (hasFiles) 104.dp else 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SealScreenHeader(
                title = stringResource(R.string.tab_send),
                subtitle = stringResource(R.string.send_subtitle),
                compact = hasFiles,
                onSettingsClick = viewModel::openSettings,
            )

            val beam = activeBeam
            if (beam != null) {
                BeamProgressCard(
                    beam = beam,
                    lanState = lanTransferState,
                    onFallbackToInbox = viewModel::fallbackBeamToInbox,
                    onCancel = viewModel::cancelActiveBeam,
                )
            } else if (p2pState.role == P2PRole.SENDING) {
                P2PSenderCard(
                    state = p2pState,
                    context = context,
                    onCancel = viewModel::cancelP2P,
                    onDone = { viewModel.resetP2P(clearSendFiles = true) },
                    onCopied = { viewModel.showMessage(copiedMessage) },
                )
            } else if (!hasFiles) {
                // Hero Drop Zone Card matching iOS logoAndPickerButton
                SealCard(
                    contentPadding = 0.dp,
                    modifier = Modifier.clickable(enabled = !busy) { launchFilePicker() },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 34.dp, horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(R.drawable.ic_sealdrop_logo),
                                contentDescription = "SealDrop",
                                modifier = Modifier.size(52.dp),
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "Drop or choose files",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Up to $limitLabel · End-to-end encrypted",
                                color = SealColors.TextSecondary,
                                fontSize = 12.5.sp,
                            )
                        }
                    }
                }

                // Quick Input Row: Photos or videos + Secret text
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    QuickActionTile(
                        label = "Photos or videos",
                        icon = Icons.Rounded.PhotoLibrary,
                        tint = SealColors.Cyan,
                        modifier = Modifier.weight(1f),
                        onClick = { launchMediaPicker() },
                    )
                    QuickActionTile(
                        label = "Secret text",
                        icon = Icons.Rounded.Description,
                        tint = SealColors.Indigo,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (!busy) {
                                secretTextError = null
                                showSecretTextSheet = true
                            }
                        },
                    )
                }

                // Paired Devices & Own Inboxes Quick Strip
                if (vaultState.pairedTargets.isNotEmpty() || vaultState.personalInboxes.isNotEmpty()) {
                    SealCard(tint = SealColors.Cyan) {
                        SealSectionLabel(stringResource(R.string.inbox_send_to_device), Icons.Rounded.Key, tint = SealColors.Cyan)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            vaultState.pairedTargets.forEach { target ->
                                val isNearby = target.inboxId in nearbyDevices
                                PairedTargetChip(
                                    label = target.displayName,
                                    isNearby = isNearby,
                                    onClick = { viewModel.openPairedTarget(target) },
                                )
                            }
                            vaultState.personalInboxes
                                .filter { mine -> vaultState.pairedTargets.none { it.inboxId == mine.inboxId } }
                                .take(2)
                                .forEach { inbox ->
                                    SealChip(
                                        text = inbox.displayName,
                                        tint = SealColors.Accent,
                                        modifier = Modifier.clickable {
                                            viewModel.openExternalInbox(inbox.origin, inbox.inboxId, inbox.fingerprint)
                                        },
                                    )
                                }
                        }
                    }
                }

                if (vaultState.recentSends.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, start = 4.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SealSectionLabel("Recent sent", Icons.Rounded.History, tint = SealColors.Accent)
                        Text(
                            text = "${vaultState.recentSends.size}",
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

                    vaultState.recentSends.forEach { record ->
                        key(record.fileId) {
                            SealCard(contentPadding = 14.dp) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                FileTypeBadge(filename = record.filename, size = 42.dp)
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = record.filename,
                                        color = SealColors.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${Formatters.formatBytes(record.sizeBytes)} · ${Formatters.relativeExpiry(record.expiresAt)}",
                                        color = SealColors.TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.06f))
                                        .clickable { viewModel.removeRecentSend(record.fileId) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = SealColors.TextTertiary, modifier = Modifier.size(14.dp))
                                }
                            }
                            if (record.isProtected || record.hasNote) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (record.isProtected) {
                                        SealChip("Protected", icon = Icons.Rounded.Lock, tint = SealColors.Indigo)
                                    }
                                    if (record.hasNote) {
                                        SealChip("Note", icon = Icons.AutoMirrored.Rounded.TextSnippet, tint = SealColors.Cyan)
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                record.shareUrl?.let { url ->
                                    SmallCircleAction(
                                        icon = Icons.Rounded.QrCode2,
                                        tint = SealColors.Accent,
                                        contentDescription = "Show QR",
                                        onClick = { qrPayload = record.filename to url },
                                    )
                                    SmallCircleAction(
                                        icon = Icons.Rounded.Share,
                                        tint = SealColors.TextSecondary,
                                        contentDescription = "Share link",
                                        onClick = { sharePlainText(context, record.filename, url) },
                                    )
                                    MorphingCopyButton(
                                        textToCopy = url,
                                        label = record.filename,
                                        tint = SealColors.Accent,
                                        context = context,
                                        modifier = Modifier.size(32.dp),
                                        onCopied = { viewModel.showMessage(copiedMessage) },
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                record.deleteUrl?.let { deleteUrl ->
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(SealColors.ErrorRed.copy(alpha = 0.11f))
                                            .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.26f), CircleShape)
                                            .clickable { viewModel.handleIncomingUrlOrCode(deleteUrl) }
                                            .padding(horizontal = 11.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = SealColors.ErrorRed, modifier = Modifier.size(13.dp))
                                        Text(stringResource(R.string.action_delete), color = SealColors.ErrorRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            } else {
                // Selected File Card
                val primary = selectedFiles.first()
                SealCard(contentPadding = 14.dp) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        FileTypeBadge(filename = primary.name, size = 46.dp)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = if (selectedFiles.size == 1) primary.name else "${selectedFiles.size} items selected",
                                color = SealColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Text(
                                    text = if (totalSizeBytes > 0L) Formatters.formatBytes(totalSizeBytes) else "Unknown size",
                                    color = SealColors.TextSecondary,
                                    fontSize = 12.5.sp,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(SealColors.Success),
                                )
                                Text("Ready", color = SealColors.Success, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.07f))
                                .border(1.dp, SealColors.Border, CircleShape)
                                .clickable(onClick = viewModel::clearSendFiles),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = SealColors.TextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selectedFiles.size > 1) {
                            SealChip(
                                text = "${selectedFiles.size} files bundled (ZIP)",
                                icon = Icons.Rounded.Archive,
                                tint = SealColors.Indigo,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "+ Add more",
                            color = SealColors.Accent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = !busy) { launchFilePicker() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }

                // Paired Device Beam Strip (when files are staged)
                if (vaultState.pairedTargets.isNotEmpty()) {
                    SealCard(tint = SealColors.Cyan, contentPadding = 14.dp) {
                        SealSectionLabel(stringResource(R.string.mesh_beam_to_device_title), Icons.Rounded.SwapHoriz, tint = SealColors.Cyan)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            vaultState.pairedTargets.forEach { target ->
                                val isNearby = target.inboxId in nearbyDevices
                                PairedTargetChip(
                                    label = target.displayName,
                                    isNearby = isNearby,
                                    onClick = {
                                        beamPinDraft = ""
                                        beamDialogTarget = target
                                    },
                                )
                            }
                        }
                    }
                }

                // Delivery mode toggle: Cloud vs Direct P2P
                SealSegmentedControl(
                    options = listOf(
                        SendDeliveryMode.CLOUD to stringResource(R.string.p2p_mode_cloud),
                        SendDeliveryMode.DIRECT_P2P to stringResource(R.string.p2p_mode_direct),
                    ),
                    selected = deliveryMode,
                    onSelect = { deliveryMode = it },
                )

                if (deliveryMode == SendDeliveryMode.DIRECT_P2P) {
                    SealCard(tint = SealColors.Cyan, contentPadding = 14.dp) {
                        SealSectionLabel(
                            text = stringResource(R.string.p2p_intro_title),
                            icon = Icons.Rounded.SwapHoriz,
                            tint = SealColors.Cyan,
                        )
                        Text(
                            text = stringResource(R.string.p2p_intro_body),
                            color = SealColors.TextSecondary,
                            fontSize = 12.5.sp,
                        )
                        SealGlassTextField(
                            value = note,
                            onValueChange = { note = it },
                            placeholder = stringResource(R.string.p2p_note_placeholder),
                            tint = SealColors.Cyan,
                            singleLine = false,
                            minLines = 2,
                            maxLines = 4,
                        )
                    }
                } else {
                // Expiry Card
                SealCard(contentPadding = 14.dp) {
                    SealSectionLabel("Expiry", Icons.Rounded.Schedule, tint = SealColors.Accent)
                    SealSegmentedControl(
                        options = SEND_EXPIRY_OPTIONS,
                        selected = expiryPreset,
                        onSelect = { expiryPreset = it },
                    )
                }

                // Protection Card
                SealCard(tint = SealColors.Indigo, contentPadding = 14.dp) {
                    SealSectionLabel("Protection", Icons.Rounded.Shield, tint = SealColors.Indigo)
                    SealSegmentedControl(
                        options = PROTECTION_OPTIONS,
                        selected = protectionMode,
                        onSelect = { protectionMode = it },
                    )

                    AnimatedVisibility(visible = protectionMode == ProtectionMode.PASSPHRASE) {
                        val ready = passphrase.length >= 8
                        val fieldTint = when {
                            passphrase.isEmpty() -> SealColors.Indigo
                            ready -> SealColors.Success
                            else -> SealColors.ErrorRed
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SealGlassTextField(
                                value = passphrase,
                                onValueChange = { passphrase = it },
                                placeholder = "Min 8 characters",
                                tint = fieldTint,
                                monospace = true,
                                masked = !showPassphrase,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = if (showPassphrase) KeyboardType.Ascii else KeyboardType.Password,
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Done,
                                ),
                                trailingContent = {
                                    Icon(
                                        imageVector = if (showPassphrase) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (showPassphrase) "Hide" else "Show",
                                        tint = SealColors.TextSecondary,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clickable { showPassphrase = !showPassphrase },
                                    )
                                },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                val filledCount = minOf(passphrase.length, 8)
                                repeat(8) { idx ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(3.5.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    idx < filledCount && ready -> SealColors.Success
                                                    idx < filledCount -> SealColors.WarningAmber
                                                    else -> Color.White.copy(alpha = 0.08f)
                                                },
                                            ),
                                    )
                                }
                            }
                            if (passphrase.isNotEmpty()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (ready) SealColors.Success else SealColors.ErrorRed,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = if (ready) "Passphrase ready" else "${passphrase.length} / 8 characters minimum",
                                        color = if (ready) SealColors.Success else SealColors.ErrorRed,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = protectionMode == ProtectionMode.ACCESS_CODE) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(15.dp))
                                .background(SealColors.FieldFill)
                                .border(1.dp, SealColors.Border, RoundedCornerShape(15.dp))
                                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Key, contentDescription = null, tint = SealColors.Indigo, modifier = Modifier.size(17.dp))
                            Text(
                                text = accessCode,
                                color = SealColors.Accent,
                                fontSize = 17.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            SmallCircleAction(
                                icon = Icons.Rounded.Refresh,
                                tint = SealColors.TextSecondary,
                                contentDescription = "Regenerate code",
                                onClick = { accessCode = PassphraseCrypto.generateAccessCode() },
                            )
                            MorphingCopyButton(
                                textToCopy = accessCode,
                                label = "Access code",
                                tint = SealColors.Accent,
                                context = context,
                                onCopied = { viewModel.showMessage(copiedMessage) },
                            )
                        }
                    }
                }

                // Collapsible More Options Card
                val chevronAngle by animateFloatAsState(
                    targetValue = if (showMoreOptions) 180f else 0f,
                    label = "moreChevron",
                )
                val summaryParts = buildList {
                    if (wantDeleteLink) add("Delete link")
                    if (note.isNotBlank()) add("Note")
                    add("${paddingLevel.id.replaceFirstChar(Char::uppercase)} padding")
                }

                SealCard(contentPadding = 14.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showMoreOptions = !showMoreOptions },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(SealColors.Cyan.copy(alpha = if (showMoreOptions) 0.18f else 0.10f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = if (showMoreOptions) SealColors.Cyan else SealColors.TextSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("More options", color = SealColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(summaryParts.joinToString(" · "), color = SealColors.TextTertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(
                            Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = SealColors.TextTertiary,
                            modifier = Modifier.rotate(chevronAngle),
                        )
                    }

                    AnimatedVisibility(visible = showMoreOptions) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            SubtleDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(SealColors.ErrorRed.copy(alpha = if (wantDeleteLink) 0.18f else 0.08f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = null,
                                        tint = if (wantDeleteLink) SealColors.ErrorRed else SealColors.TextSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Delete link", color = SealColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("Allow revoking this file later", color = SealColors.TextTertiary, fontSize = 12.sp)
                                }
                                Switch(
                                    checked = wantDeleteLink,
                                    onCheckedChange = { wantDeleteLink = it },
                                    colors = SwitchDefaults.colors(
                                        checkedTrackColor = SealColors.ErrorRed.copy(alpha = 0.7f),
                                        checkedThumbColor = Color.White,
                                    ),
                                )
                            }

                            SubtleDivider()
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SealSectionLabel("Encrypted note", Icons.AutoMirrored.Rounded.TextSnippet, tint = SealColors.Cyan)
                                SealGlassTextField(
                                    value = note,
                                    onValueChange = { note = it },
                                    placeholder = "Optional note (encrypted with file)",
                                    tint = SealColors.Cyan,
                                    singleLine = false,
                                    minLines = 2,
                                    maxLines = 4,
                                )
                            }

                            SubtleDivider()
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SealSectionLabel("Size privacy (padding)", Icons.Rounded.Shield, tint = SealColors.Indigo)
                                SealSegmentedControl(
                                    options = PADDING_OPTIONS,
                                    selected = paddingLevel,
                                    onSelect = { paddingLevel = it },
                                )
                                if (totalSizeBytes > 0L) {
                                    val targetBytes = Padding.targetSizeForLevel(totalSizeBytes, paddingLevel) ?: totalSizeBytes
                                    Text(
                                        text = "Uploads as ${Formatters.formatBytes(targetBytes)}",
                                        color = SealColors.Cyan,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }
        }

        // Sticky bottom gradient CTA bar when files selected
        if (hasFiles && p2pState.role != P2PRole.SENDING && activeBeam == null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .imePadding()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, SealColors.BgDeep.copy(alpha = 0.90f), SealColors.BgDeep),
                        ),
                    )
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                if (deliveryMode == SendDeliveryMode.DIRECT_P2P) {
                    GlowPrimaryButton(
                        text = stringResource(R.string.p2p_start_cta),
                        icon = Icons.Rounded.SwapHoriz,
                        enabled = hasFiles && !p2pState.isActive,
                        loading = busy,
                        onClick = {
                            onRequestNotifications()
                            viewModel.startP2PSend(note = note)
                        },
                    )
                } else {
                    GlowPrimaryButton(
                        text = "Send encrypted file",
                        icon = Icons.Rounded.Shield,
                        enabled = canSend,
                        loading = busy,
                        onClick = {
                            onRequestNotifications()
                            viewModel.startSend(
                                expiryPreset = expiryPreset,
                                paddingLevel = paddingLevel,
                                protectionMode = protectionMode,
                                passphrase = passphrase,
                                preGeneratedAccessCode = if (protectionMode == ProtectionMode.ACCESS_CODE) accessCode else null,
                                note = note,
                                wantDeleteLink = wantDeleteLink,
                            )
                        },
                    )
                }
            }
        }
    }

    if (showSecretTextSheet) {
        SecretTextComposerSheet(
            errorMessage = secretTextError,
            onDismiss = {
                secretTextError = null
                showSecretTextSheet = false
            },
            onPrepare = { name, body ->
                secretTextError = null
                viewModel.prepareSecretText(
                    filename = name,
                    content = body,
                    onDone = { showSecretTextSheet = false },
                    onError = { err -> secretTextError = err },
                )
            },
        )
    }

    qrPayload?.let { (title, url) ->
        QrCodeDialog(
            title = title,
            subtitle = "Scan with SealDrop or Camera — works offline",
            content = url,
            onDismiss = { qrPayload = null },
        )
    }

    beamDialogTarget?.let { target ->
        val isNearby = target.inboxId in nearbyDevices
        AlertDialog(
            onDismissRequest = { beamDialogTarget = null },
            containerColor = SealColors.BgRaised,
            title = {
                Text(
                    text = stringResource(R.string.mesh_beam_dialog_title, target.displayName),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (target.requiresPin) {
                        SealGlassTextField(
                            value = beamPinDraft,
                            onValueChange = { beamPinDraft = it },
                            placeholder = stringResource(R.string.inbox_upload_pin_placeholder),
                            tint = SealColors.Cyan,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background((if (isNearby) SealColors.Success else SealColors.Cyan).copy(alpha = 0.14f))
                            .border(
                                1.dp,
                                (if (isNearby) SealColors.Success else SealColors.Cyan).copy(alpha = 0.38f),
                                RoundedCornerShape(14.dp),
                            )
                            .clickable {
                                val pin = beamPinDraft
                                beamDialogTarget = null
                                onRequestNotifications()
                                viewModel.startBeamToPairedTarget(
                                    target = target,
                                    note = note,
                                    uploadPin = pin,
                                )
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = if (isNearby) Icons.Rounded.Wifi else Icons.Rounded.SwapHoriz,
                            contentDescription = null,
                            tint = if (isNearby) SealColors.Success else SealColors.Cyan,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(
                                    if (isNearby) R.string.mesh_beam_now_lan else R.string.mesh_beam_now_knock,
                                ),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                            Text(
                                text = stringResource(
                                    if (isNearby) R.string.mesh_beam_now_lan_sub else R.string.mesh_beam_now_knock_sub,
                                ),
                                color = SealColors.TextSecondary,
                                fontSize = 11.5.sp,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(1.dp, SealColors.Border, RoundedCornerShape(14.dp))
                            .clickable {
                                val pin = beamPinDraft
                                beamDialogTarget = null
                                onRequestNotifications()
                                viewModel.sendStagedFilesToInbox(
                                    target = target,
                                    note = note,
                                    uploadPin = pin,
                                )
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudUpload,
                            contentDescription = null,
                            tint = SealColors.Accent,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.mesh_drop_in_inbox),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                            Text(
                                text = stringResource(R.string.mesh_drop_in_inbox_sub),
                                color = SealColors.TextSecondary,
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { beamDialogTarget = null }) {
                    Text(stringResource(R.string.action_cancel), color = SealColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun PairedTargetChip(
    label: String,
    isNearby: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (isNearby) SealColors.Success else SealColors.Cyan
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.34f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isNearby) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(SealColors.Success),
            )
        }
        Text(
            text = label,
            color = SealColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        if (isNearby) {
            Text(
                text = stringResource(R.string.mesh_nearby_badge),
                color = SealColors.Success,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun QuickActionTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(SealColors.CardFill)
            .border(1.dp, tint.copy(alpha = 0.25f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
        Text(
            text = label,
            color = SealColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 7.dp),
        )
    }
}

@Composable
private fun SmallCircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.25f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(16.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SecretTextComposerSheet(
    errorMessage: String?,
    onDismiss: () -> Unit,
    onPrepare: (filename: String, content: String) -> Unit,
) {
    var filename by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    val byteCount = remember(text) { text.toByteArray(Charsets.UTF_8).size }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                Text("Secret text", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel), color = SealColors.TextSecondary)
                }
            }

            errorMessage?.let { err ->
                SealStatusBanner(Icons.Rounded.ErrorOutline, err, SealColors.ErrorRed)
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SealSectionLabel("Filename (optional)", Icons.Rounded.Description, tint = SealColors.Indigo)
                SealGlassTextField(
                    value = filename,
                    onValueChange = { filename = it },
                    placeholder = "secret-note.txt",
                    tint = SealColors.Indigo,
                    monospace = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    SealSectionLabel("Secret text", Icons.Rounded.Lock, tint = SealColors.Indigo)
                    Text(
                        text = Formatters.formatBytes(byteCount.toLong()),
                        color = SealColors.TextTertiary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                SealGlassTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = "Write a password, recovery note, or snippet…",
                    tint = SealColors.Indigo,
                    monospace = true,
                    singleLine = false,
                    minLines = 7,
                    maxLines = 12,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        autoCorrectEnabled = false,
                    ),
                )
            }

            Spacer(Modifier.height(2.dp))
            GlowPrimaryButton(
                text = "Prepare encrypted text",
                icon = Icons.Rounded.Shield,
                enabled = text.trim().isNotEmpty(),
                onClick = { onPrepare(filename, text) },
            )
        }
    }
}
