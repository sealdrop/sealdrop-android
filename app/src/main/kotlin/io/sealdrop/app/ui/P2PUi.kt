package io.sealdrop.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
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
import io.sealdrop.app.ActiveBeamState
import io.sealdrop.app.R
import io.sealdrop.app.lan.LanTransferPhase
import io.sealdrop.app.lan.LanTransferState
import io.sealdrop.app.p2p.P2PPhase
import io.sealdrop.app.p2p.P2PRole
import io.sealdrop.app.p2p.P2PSessionState
import io.sealdrop.app.theme.FileTypeBadge
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.MorphingCopyButton
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealChip
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SealStatusBanner

@Composable
private fun p2pStatusLabel(state: P2PSessionState): String = when (val p = state.phase) {
    is P2PPhase.Idle -> ""
    is P2PPhase.CreatingRoom -> stringResource(R.string.p2p_status_creating)
    is P2PPhase.WaitingForPeer -> stringResource(R.string.p2p_status_waiting_peer)
    is P2PPhase.Connecting -> stringResource(R.string.p2p_status_connecting)
    is P2PPhase.WaitingForAccept -> stringResource(R.string.p2p_status_waiting_accept)
    is P2PPhase.ReadyToAccept -> stringResource(R.string.p2p_status_ready_to_accept)
    is P2PPhase.Transferring -> if (state.role == P2PRole.SENDING) {
        stringResource(R.string.p2p_status_sending)
    } else {
        stringResource(R.string.p2p_status_receiving)
    }
    is P2PPhase.Reconnecting -> stringResource(R.string.p2p_status_reconnecting)
    is P2PPhase.Completed -> if (p.verified) {
        stringResource(R.string.p2p_status_delivered)
    } else {
        stringResource(R.string.p2p_status_integrity_failed)
    }
    is P2PPhase.Failed -> p.message
}

private fun p2pAccentColor(phase: P2PPhase): Color = when (phase) {
    is P2PPhase.Completed -> if (phase.verified) SealColors.Success else SealColors.ErrorRed
    is P2PPhase.Failed -> SealColors.ErrorRed
    is P2PPhase.Reconnecting -> SealColors.WarningAmber
    else -> SealColors.Cyan
}

@Composable
fun P2PSenderCard(
    state: P2PSessionState,
    context: Context,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    onCopied: () -> Unit,
) {
    var showQr by remember { mutableStateOf(false) }
    val accent = p2pAccentColor(state.phase)
    val label = p2pStatusLabel(state)

    SealCard(
        tint = accent,
        borderColor = accent.copy(alpha = 0.36f),
        contentPadding = 16.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SealSectionLabel(
                text = stringResource(R.string.p2p_badge_label),
                icon = Icons.Rounded.SwapHoriz,
                tint = accent,
            )
            Spacer(Modifier.weight(1f))
            state.expiresAtIso?.let { exp ->
                SealChip(
                    text = stringResource(R.string.p2p_expires_at, Formatters.relativeExpiry(exp)),
                    icon = Icons.Rounded.Schedule,
                    tint = SealColors.TextSecondary,
                )
            }
        }

        if (state.filename.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FileTypeBadge(filename = state.filename, size = 44.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = state.filename,
                        color = SealColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = Formatters.formatBytes(state.totalBytes),
                        color = SealColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        val bannerIcon = when (val p = state.phase) {
            is P2PPhase.Completed -> if (p.verified) Icons.Rounded.VerifiedUser else Icons.Rounded.ErrorOutline
            is P2PPhase.Failed -> Icons.Rounded.ErrorOutline
            is P2PPhase.Reconnecting -> Icons.Rounded.Sync
            is P2PPhase.Transferring -> Icons.Rounded.CloudUpload
            else -> Icons.Rounded.Shield
        }
        SealStatusBanner(icon = bannerIcon, text = label, tint = accent)

        if (state.phase is P2PPhase.WaitingForPeer ||
            state.phase is P2PPhase.Connecting ||
            state.phase is P2PPhase.WaitingForAccept
        ) {
            state.shareLink?.let { link ->
                Text(
                    text = stringResource(R.string.p2p_link_ready_hint),
                    color = SealColors.TextSecondary,
                    fontSize = 12.sp,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SealColors.FieldFill)
                        .border(1.dp, SealColors.Border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = link,
                        color = SealColors.Cyan,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(SealColors.Cyan.copy(alpha = 0.14f))
                            .border(1.dp, SealColors.Cyan.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                            .clickable { showQr = true }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(16.dp))
                            Text("QR", color = SealColors.Cyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(1.dp, SealColors.Border, RoundedCornerShape(12.dp))
                            .clickable { sharePlainText(context, state.filename, link) }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, tint = SealColors.TextPrimary, modifier = Modifier.size(15.dp))
                            Text(stringResource(R.string.action_share), color = SealColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    MorphingCopyButton(
                        textToCopy = link,
                        label = state.filename,
                        tint = SealColors.Cyan,
                        context = context,
                        onCopied = onCopied,
                    )
                }
            }
        }

        if (state.phase is P2PPhase.Transferring || state.phase is P2PPhase.Reconnecting) {
            LinearProgressIndicator(
                progress = { state.progress.coerceIn(0f, 1f) },
                color = accent,
                trackColor = Color.White.copy(alpha = 0.10f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape),
            )
            val pct = (state.progress * 100f).toInt().coerceIn(0, 100)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${Formatters.formatBytes(state.bytesTransferred)} / ${Formatters.formatBytes(state.totalBytes)}",
                    color = SealColors.TextSecondary,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = "$pct%",
                    color = accent,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (state.isActive) {
            Text(
                text = stringResource(R.string.p2p_keep_open_hint),
                color = SealColors.TextTertiary,
                fontSize = 11.5.sp,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(SealColors.ErrorRed.copy(alpha = 0.12f))
                    .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.28f), RoundedCornerShape(13.dp))
                    .clickable(onClick = onCancel)
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Close, contentDescription = null, tint = SealColors.ErrorRed, modifier = Modifier.size(16.dp))
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = SealColors.ErrorRed,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        } else {
            GlowPrimaryButton(
                text = stringResource(R.string.p2p_done_btn),
                icon = Icons.Rounded.CheckCircle,
                onClick = onDone,
            )
        }
    }

    if (showQr && state.shareLink != null) {
        QrCodeDialog(
            title = state.filename.ifBlank { stringResource(R.string.p2p_badge_label) },
            subtitle = stringResource(R.string.p2p_qr_subtitle),
            content = state.shareLink,
            onDismiss = { showQr = false },
        )
    }
}

@Composable
fun P2PReceiverCard(
    state: P2PSessionState,
    context: Context,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onClose: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val accent = p2pAccentColor(state.phase)
    val label = p2pStatusLabel(state)

    if (state.phase is P2PPhase.Completed && state.phase.verified && state.savedDownload != null) {
        SavedDownloadCard(
            download = state.savedDownload,
            context = context,
            onDismiss = onClose,
            onMessage = onMessage,
        )
        return
    }

    SealCard(
        tint = accent,
        borderColor = accent.copy(alpha = 0.36f),
        contentPadding = 16.dp,
    ) {
        SealSectionLabel(
            text = stringResource(R.string.p2p_badge_label),
            icon = Icons.Rounded.SwapHoriz,
            tint = accent,
        )

        if (state.filename.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FileTypeBadge(filename = state.filename, size = 46.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = state.filename,
                        color = Color.White,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = Formatters.formatBytes(state.totalBytes),
                        color = SealColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        state.note?.takeIf { it.isNotBlank() }?.let { note ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SealColors.Cyan.copy(alpha = 0.10f))
                    .border(1.dp, SealColors.Cyan.copy(alpha = 0.24f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text(note, color = SealColors.Cyan, fontSize = 13.sp)
            }
        }

        val bannerIcon = when (val p = state.phase) {
            is P2PPhase.Completed -> if (p.verified) Icons.Rounded.VerifiedUser else Icons.Rounded.ErrorOutline
            is P2PPhase.Failed -> Icons.Rounded.ErrorOutline
            is P2PPhase.Reconnecting -> Icons.Rounded.Sync
            is P2PPhase.Transferring -> Icons.Rounded.CloudDownload
            else -> Icons.Rounded.Shield
        }
        SealStatusBanner(icon = bannerIcon, text = label, tint = accent)

        when (state.phase) {
            is P2PPhase.ReadyToAccept -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(SealColors.ErrorRed.copy(alpha = 0.12f))
                            .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                            .clickable(onClick = onDecline)
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.p2p_decline_btn),
                            color = SealColors.ErrorRed,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Box(modifier = Modifier.weight(1.4f)) {
                        GlowPrimaryButton(
                            text = stringResource(R.string.p2p_accept_btn),
                            icon = Icons.Rounded.CloudDownload,
                            brush = SealColors.SuccessButtonBrush,
                            onClick = onAccept,
                        )
                    }
                }
            }
            is P2PPhase.Transferring, is P2PPhase.Reconnecting -> {
                LinearProgressIndicator(
                    progress = { state.progress.coerceIn(0f, 1f) },
                    color = accent,
                    trackColor = Color.White.copy(alpha = 0.10f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape),
                )
                val pct = (state.progress * 100f).toInt().coerceIn(0, 100)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${Formatters.formatBytes(state.bytesTransferred)} / ${Formatters.formatBytes(state.totalBytes)}",
                        color = SealColors.TextSecondary,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        text = "$pct%",
                        color = accent,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = stringResource(R.string.p2p_keep_open_hint),
                    color = SealColors.TextTertiary,
                    fontSize = 11.5.sp,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(SealColors.ErrorRed.copy(alpha = 0.12f))
                        .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.28f), RoundedCornerShape(13.dp))
                        .clickable(onClick = onDecline)
                        .padding(vertical = 11.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = SealColors.ErrorRed, modifier = Modifier.size(16.dp))
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = SealColors.ErrorRed,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            is P2PPhase.Connecting -> {
                Text(
                    text = stringResource(R.string.p2p_keep_open_hint),
                    color = SealColors.TextTertiary,
                    fontSize = 11.5.sp,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, SealColors.Border, RoundedCornerShape(13.dp))
                        .clickable(onClick = onDecline)
                        .padding(vertical = 11.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = SealColors.TextSecondary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            else -> {
                GlowPrimaryButton(
                    text = stringResource(R.string.action_close),
                    icon = Icons.Rounded.Close,
                    onClick = onClose,
                )
            }
        }
    }
}

@Composable
fun BeamProgressCard(
    beam: ActiveBeamState,
    lanState: LanTransferState,
    onFallbackToInbox: () -> Unit,
    onCancel: () -> Unit,
) {
    val accent = when {
        beam.error != null -> SealColors.ErrorRed
        beam.mode == "lan" -> SealColors.Success
        else -> SealColors.Cyan
    }
    val icon = when (beam.mode) {
        "lan" -> Icons.Rounded.Wifi
        "fallback" -> Icons.Rounded.CloudUpload
        else -> Icons.Rounded.SwapHoriz
    }
    SealCard(
        tint = accent,
        borderColor = accent.copy(alpha = 0.40f),
        contentPadding = 16.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SealSectionLabel(
                text = when (beam.mode) {
                    "lan" -> stringResource(R.string.mesh_nearby_badge)
                    "fallback" -> stringResource(R.string.mesh_drop_in_inbox)
                    else -> stringResource(R.string.p2p_badge_label)
                },
                icon = icon,
                tint = accent,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = beam.target.displayName,
                color = SealColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (beam.filename.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FileTypeBadge(filename = beam.filename, size = 44.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = beam.filename,
                        color = SealColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = Formatters.formatBytes(beam.sizeBytes),
                        color = SealColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        val bannerText = when {
            beam.error != null -> beam.error
            beam.mode == "knock" -> stringResource(R.string.mesh_knock_countdown, beam.countdownSeconds)
            !beam.statusText.isNullOrBlank() -> beam.statusText
            else -> stringResource(R.string.mesh_knocking_status, beam.target.displayName)
        }
        SealStatusBanner(
            icon = if (beam.error != null) Icons.Rounded.ErrorOutline else icon,
            text = bannerText,
            tint = accent,
        )

        if (beam.error == null) {
            when (beam.mode) {
                "knock" -> LinearProgressIndicator(
                    progress = { (beam.countdownSeconds / 15f).coerceIn(0f, 1f) },
                    color = accent,
                    trackColor = Color.White.copy(alpha = 0.10f),
                    modifier = Modifier.fillMaxWidth().clip(CircleShape),
                )
                "lan" -> if (lanState.phase is LanTransferPhase.Transferring) {
                    LinearProgressIndicator(
                        progress = { lanState.progress.coerceIn(0f, 1f) },
                        color = accent,
                        trackColor = Color.White.copy(alpha = 0.10f),
                        modifier = Modifier.fillMaxWidth().clip(CircleShape),
                    )
                } else {
                    LinearProgressIndicator(
                        color = accent,
                        trackColor = Color.White.copy(alpha = 0.10f),
                        modifier = Modifier.fillMaxWidth().clip(CircleShape),
                    )
                }
                else -> LinearProgressIndicator(
                    color = accent,
                    trackColor = Color.White.copy(alpha = 0.10f),
                    modifier = Modifier.fillMaxWidth().clip(CircleShape),
                )
            }
        }

        if (beam.canFallback) {
            GlowPrimaryButton(
                text = stringResource(R.string.mesh_send_to_inbox_instead),
                icon = Icons.Rounded.CloudUpload,
                onClick = onFallbackToInbox,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(13.dp))
                .background(SealColors.ErrorRed.copy(alpha = 0.12f))
                .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.28f), RoundedCornerShape(13.dp))
                .clickable(onClick = onCancel)
                .padding(vertical = 11.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Close, contentDescription = null, tint = SealColors.ErrorRed, modifier = Modifier.size(16.dp))
            Text(
                text = stringResource(R.string.action_cancel),
                color = SealColors.ErrorRed,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}
