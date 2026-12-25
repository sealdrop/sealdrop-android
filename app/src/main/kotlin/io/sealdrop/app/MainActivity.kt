package io.sealdrop.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import io.sealdrop.app.auth.TurnstileOverlayHost
import io.sealdrop.app.lan.LanTransferPhase
import io.sealdrop.app.lan.LanTransferState
import io.sealdrop.app.theme.AuroraBackground
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlassIconBadge
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealChip
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealDropTheme
import io.sealdrop.app.theme.SealStatusBanner
import io.sealdrop.app.ui.OpenScreen
import io.sealdrop.app.ui.ReceiveScreen
import io.sealdrop.app.ui.SendResultModalSheet
import io.sealdrop.app.ui.SendScreen
import io.sealdrop.app.ui.SettingsModalSheet
import io.sealdrop.app.ui.TransferProgressModalSheet
import io.sealdrop.core.crypto.HandoffCrypto
import io.sealdrop.core.crypto.SealDropLinks

class MainActivity : ComponentActivity() {
    private val viewModel: SealDropViewModel by viewModels()

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* optional notification permission */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        if (savedInstanceState == null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            handleIncomingIntent(intent)
        }

        setContent {
            val vaultState by viewModel.vaultState.collectAsState()
            val vaultLoadFailed by viewModel.vaultLoadFailed.collectAsState()
            val selectedTab by viewModel.selectedTab.collectAsState()
            val showSettings by viewModel.showSettings.collectAsState()
            val activeTransfer by viewModel.activeTransfer.collectAsState()
            val turnstileRequest by viewModel.turnstileRequest.collectAsState()
            val showResultSheet by viewModel.showSendResultSheet.collectAsState()
            val sendOutcome by viewModel.sendOutcome.collectAsState()
            val p2pState by viewModel.p2pState.collectAsState()
            val p2pWebView by viewModel.p2pWebView.collectAsState()
            val lanTransferState by viewModel.lanTransferState.collectAsState()
            val incomingBeam by viewModel.incomingBeam.collectAsState()
            val message by viewModel.message.collectAsState()
            val snackbarHostState = remember { SnackbarHostState() }

            LaunchedEffect(vaultState.flagSecure) {
                if (vaultState.flagSecure) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            LaunchedEffect(p2pState.isActive, lanTransferState.isActive) {
                if (p2pState.isActive || lanTransferState.isActive) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            LaunchedEffect(message) {
                val text = message ?: return@LaunchedEffect
                snackbarHostState.showSnackbar(text)
                viewModel.consumeMessage()
            }

            SealDropTheme {
                AuroraBackground {
                    Scaffold(
                        containerColor = Color.Transparent,
                        snackbarHost = {
                            SnackbarHost(snackbarHostState) { data ->
                                Snackbar(
                                    snackbarData = data,
                                    containerColor = SealColors.BgSurface,
                                    contentColor = SealColors.TextPrimary,
                                    actionColor = SealColors.Cyan,
                                    shape = RoundedCornerShape(14.dp),
                                )
                            }
                        },
                        bottomBar = {
                            GlassTabBar(
                                selected = selectedTab,
                                dropCount = vaultState.drops.size,
                                onSelect = viewModel::selectTab,
                            )
                        },
                    ) { innerPadding ->
                        Column(modifier = Modifier.padding(innerPadding)) {
                            if (vaultLoadFailed) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 8.dp)
                                        .clickable(onClick = viewModel::openSettings),
                                ) {
                                    SealStatusBanner(
                                        icon = Icons.Rounded.Warning,
                                        text = stringResource(R.string.vault_load_failed_banner),
                                        tint = SealColors.ErrorRed,
                                    )
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                when (selectedTab) {
                                    SealTab.SEND -> SendScreen(
                                        viewModel = viewModel,
                                        onRequestNotifications = ::maybeRequestNotificationPermission,
                                    )
                                    SealTab.RECEIVE -> ReceiveScreen(
                                        viewModel = viewModel,
                                        onRequestNotifications = ::maybeRequestNotificationPermission,
                                    )
                                    SealTab.OPEN -> OpenScreen(
                                        viewModel = viewModel,
                                        onRequestNotifications = ::maybeRequestNotificationPermission,
                                    )
                                }
                            }
                        }
                    }

                    if (showSettings) {
                        SettingsModalSheet(viewModel = viewModel)
                    }

                    if (activeTransfer != null && turnstileRequest?.isInteractive != true) {
                        activeTransfer?.let { progress ->
                            TransferProgressModalSheet(
                                progress = progress,
                                onCancel = viewModel::cancelTransfer,
                            )
                        }
                    }

                    turnstileRequest?.let { req ->
                        TurnstileOverlayHost(
                            request = req,
                            manager = viewModel.turnstileManager,
                        )
                    }

                    // Keep the hidden WebRTC WebView attached at 1.dp so Chromium never throttles DataChannels.
                    p2pWebView?.let { wv ->
                        key(wv) {
                            AndroidView(
                                factory = {
                                    (wv.parent as? ViewGroup)?.removeView(wv)
                                    wv
                                },
                                modifier = Modifier
                                    .size(1.dp)
                                    .alpha(0.01f),
                            )
                        }
                    }

                    val outcome = sendOutcome
                    if (showResultSheet && outcome != null) {
                        SendResultModalSheet(
                            outcome = outcome,
                            viewModel = viewModel,
                        )
                    }

                    incomingBeam?.let { banner ->
                        IncomingBeamOverlayBanner(
                            banner = banner,
                            onAccept = {
                                maybeRequestNotificationPermission()
                                viewModel.acceptIncomingBeam()
                            },
                            onDecline = viewModel::declineIncomingBeam,
                        )
                    }

                    if (!lanTransferState.isSending && lanTransferState.isActive) {
                        IncomingLanProgressBanner(
                            state = lanTransferState,
                            onCancel = viewModel::cancelIncomingLanTransfer,
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForeground()
    }

    override fun onStop() {
        viewModel.onAppBackground()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun isSafeExternalUri(uri: Uri): Boolean =
        uri.scheme == "content" && uri.authority != "$packageName.fileprovider"

    private fun clipDataUris(intent: Intent): List<Uri> {
        val clip = intent.clipData ?: return emptyList()
        return buildList {
            for (i in 0 until clip.itemCount) {
                val uri = clip.getItemAt(i)?.uri ?: continue
                if (isSafeExternalUri(uri)) add(uri)
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val openInboxId = intent.getStringExtra(EXTRA_OPEN_INBOX_ID)?.takeIf { it.isNotBlank() }
        if (openInboxId != null) {
            intent.removeExtra(EXTRA_OPEN_INBOX_ID)
            viewModel.openSavedPersonalInboxById(openInboxId)
            return
        }
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val streamUri = getStreamExtra(intent)?.takeIf(::isSafeExternalUri)
                val uris = if (streamUri != null) listOf(streamUri) else clipDataUris(intent)
                if (uris.isNotEmpty()) {
                    viewModel.addSendUris(uris, replace = true)
                } else {
                    val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                    if (sharedText.isNotEmpty()) {
                        if (SealDropLinks.parse(sharedText) != null ||
                            HandoffCrypto.parseHandoffCode(sharedText) != null ||
                            SealDropLinks.extractSyncCode(sharedText) != null
                        ) {
                            viewModel.handleIncomingUrlOrCode(sharedText)
                        } else {
                            viewModel.prepareSecretText("shared-note.txt", sharedText)
                        }
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val extraUris = getStreamExtrasList(intent).filter(::isSafeExternalUri)
                val uris = extraUris.ifEmpty { clipDataUris(intent) }
                if (uris.isNotEmpty()) {
                    viewModel.addSendUris(uris, replace = true)
                }
            }
            Intent.ACTION_VIEW -> {
                val url = intent.dataString ?: return
                viewModel.handleIncomingUrlOrCode(url)
            }
        }
    }

    private fun getStreamExtra(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    private fun getStreamExtrasList(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }

    companion object {
        const val EXTRA_OPEN_INBOX_ID = "io.sealdrop.app.OPEN_INBOX_ID"
    }
}

@Composable
private fun IncomingBeamOverlayBanner(
    banner: IncomingBeamBanner,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    val accent = if (banner.isLan) SealColors.Success else SealColors.Cyan
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        SealCard(
            tint = accent,
            borderColor = accent.copy(alpha = 0.55f),
            contentPadding = 14.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassIconBadge(
                    icon = if (banner.isLan) Icons.Rounded.Wifi else Icons.Rounded.SwapHoriz,
                    tint = accent,
                    size = 40.dp,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (banner.isLan) R.string.mesh_incoming_lan_title else R.string.mesh_incoming_p2p_title,
                            ),
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        SealChip(
                            text = stringResource(if (banner.isLan) R.string.mesh_nearby_badge else R.string.p2p_badge_label),
                            tint = accent,
                        )
                    }
                    Text(
                        text = "${banner.filename} · ${Formatters.formatBytes(banner.sizeBytes)}",
                        color = SealColors.TextPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                    banner.senderName?.takeIf { it.isNotBlank() }?.let { sender ->
                        Text(
                            text = stringResource(R.string.inbox_from_sender, sender),
                            color = SealColors.TextSecondary,
                            fontSize = 11.5.sp,
                        )
                    }
                    banner.note?.takeIf { it.isNotBlank() }?.let { note ->
                        Text(
                            text = note,
                            color = accent,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SealColors.ErrorRed.copy(alpha = 0.14f))
                        .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .clickable(onClick = onDecline)
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.p2p_decline_btn),
                        color = SealColors.ErrorRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1.3f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = 0.22f))
                        .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        .clickable(onClick = onAccept)
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.p2p_accept_btn),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun IncomingLanProgressBanner(
    state: LanTransferState,
    onCancel: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        SealCard(
            tint = SealColors.Success,
            borderColor = SealColors.Success.copy(alpha = 0.50f),
            contentPadding = 14.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassIconBadge(
                    icon = Icons.Rounded.Wifi,
                    tint = SealColors.Success,
                    size = 40.dp,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(
                            if (state.phase is LanTransferPhase.Connecting) {
                                R.string.mesh_lan_connecting_status
                            } else {
                                R.string.mesh_lan_receiving_title
                            },
                        ),
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (state.filename.isNotBlank()) {
                        Text(
                            text = state.filename,
                            color = SealColors.TextPrimary,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (state.totalBytes > 0L) {
                        Text(
                            text = "${Formatters.formatBytes(state.bytesTransferred)} / ${Formatters.formatBytes(state.totalBytes)}",
                            color = SealColors.TextSecondary,
                            fontSize = 11.5.sp,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(SealColors.ErrorRed.copy(alpha = 0.14f))
                        .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .clickable(onClick = onCancel)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_cancel),
                        tint = SealColors.ErrorRed,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = SealColors.ErrorRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (state.phase is LanTransferPhase.Transferring) {
                LinearProgressIndicator(
                    progress = { state.progress.coerceIn(0f, 1f) },
                    color = SealColors.Success,
                    trackColor = Color.White.copy(alpha = 0.10f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape),
                )
            } else {
                LinearProgressIndicator(
                    color = SealColors.Success,
                    trackColor = Color.White.copy(alpha = 0.10f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape),
                )
            }
        }
    }
}

@Composable
private fun GlassTabBar(
    selected: SealTab,
    dropCount: Int,
    onSelect: (SealTab) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SealColors.BgDeep.copy(alpha = 0.94f))
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.75.dp)
                .background(Color.White.copy(alpha = 0.09f)),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            GlassTabItem(
                label = stringResource(R.string.tab_send),
                icon = Icons.AutoMirrored.Rounded.Send,
                selected = selected == SealTab.SEND,
                badgeCount = 0,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(SealTab.SEND) },
            )
            GlassTabItem(
                label = stringResource(R.string.tab_receive),
                icon = Icons.Rounded.Inbox,
                selected = selected == SealTab.RECEIVE,
                badgeCount = dropCount,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(SealTab.RECEIVE) },
            )
            GlassTabItem(
                label = stringResource(R.string.tab_open),
                icon = Icons.Rounded.LockOpen,
                selected = selected == SealTab.OPEN,
                badgeCount = 0,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(SealTab.OPEN) },
            )
        }
    }
}

@Composable
private fun GlassTabItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badgeCount: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val fg by animateColorAsState(
        targetValue = if (selected) SealColors.Accent else SealColors.TextTertiary,
        label = "tabFg",
    )
    Column(
        modifier = modifier
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(22.dp),
            )
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 9.dp, y = (-4).dp)
                        .clip(CircleShape)
                        .background(SealColors.Cyan)
                        .padding(horizontal = 4.5.dp, vertical = 0.5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (badgeCount > 9) "9+" else "$badgeCount",
                        color = SealColors.BgDeep,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
        }
        Text(
            text = label,
            color = fg,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}
