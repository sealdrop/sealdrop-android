package io.sealdrop.app.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.sealdrop.app.R
import io.sealdrop.app.SealDropViewModel
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.LinkCard
import io.sealdrop.app.theme.MorphingCopyButton
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealChip
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SealStatusBanner
import io.sealdrop.app.transfer.ProtectionMode
import io.sealdrop.app.transfer.SendOutcome

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendResultModalSheet(
    outcome: SendOutcome,
    viewModel: SealDropViewModel,
) {
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.copied_to_clipboard)
    val handoff by viewModel.sendHandoff.collectAsState()
    val handoffBusy by viewModel.sendHandoffBusy.collectAsState()
    val feedback by viewModel.sendResultFeedback.collectAsState()
    var qrPayload by remember { mutableStateOf<Pair<String, String>?>(null) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden },
    )

    val (protIcon, protLabel, protTint) = when (outcome.protectionMode) {
        ProtectionMode.ACCESS_CODE -> Triple(Icons.Rounded.Key, "Access code", SealColors.Indigo)
        ProtectionMode.PASSPHRASE -> Triple(Icons.Rounded.Lock, "Passphrase", SealColors.Indigo)
        ProtectionMode.LINK_ONLY -> Triple(Icons.Rounded.Shield, "End-to-end encrypted", SealColors.Success)
    }

    ModalBottomSheet(
        onDismissRequest = { /* require explicit Done / Send another file to avoid losing access code */ },
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
        containerColor = SealColors.BgDeep,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Sent", color = SealColors.TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { viewModel.dismissSendResult(resetForAnother = true) }) {
                    Text("Done", color = SealColors.Accent, fontWeight = FontWeight.SemiBold)
                }
            }

            feedback?.let { msg ->
                SealStatusBanner(Icons.Rounded.ErrorOutline, msg, SealColors.Cyan)
            }

            SealCompletionEmblem(color = SealColors.Success, size = 88.dp)

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("File sent", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SealChip(text = outcome.expiryPreset, icon = Icons.Rounded.Schedule, tint = SealColors.Accent)
                    SealChip(text = protLabel, icon = protIcon, tint = protTint)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlowPrimaryButton(
                    text = "Share link",
                    icon = Icons.Rounded.Share,
                    brush = SealColors.SuccessButtonBrush,
                    onClick = { sharePlainText(context, outcome.filename, outcome.shareUrl) },
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .height(54.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, SealColors.Border, RoundedCornerShape(18.dp))
                        .clickable { qrPayload = "Share link QR" to outcome.shareUrl }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.QrCode2, contentDescription = "Show QR", tint = SealColors.TextPrimary, modifier = Modifier.size(20.dp))
                        Text("QR", color = SealColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                }
            }

            LinkCard(
                title = "Or copy link",
                link = outcome.shareUrl,
                icon = Icons.Rounded.Link,
                context = context,
                onCopied = { viewModel.showSendResultFeedback(copiedMessage) },
            )

            // 10-minute Handoff code generator card
            SealCard(tint = SealColors.Cyan, contentPadding = 15.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    SealSectionLabel("Open on another device", Icons.Rounded.Smartphone, tint = SealColors.Cyan)
                    if (handoff != null) {
                        Text(
                            text = "10 min · 1-time",
                            color = SealColors.Cyan,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
                val code = handoff
                if (code == null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SealColors.Cyan.copy(alpha = 0.12f))
                            .border(1.dp, SealColors.Cyan.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                            .clickable(enabled = !handoffBusy, onClick = viewModel::createSendHandoff)
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (handoffBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = SealColors.Cyan, strokeWidth = 2.dp)
                            Spacer(Modifier.size(8.dp))
                        } else {
                            Icon(Icons.Rounded.Smartphone, contentDescription = null, tint = SealColors.Cyan, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.size(8.dp))
                        }
                        Text(
                            text = if (handoffBusy) "Generating…" else "Generate handoff code",
                            color = SealColors.Cyan,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = code.code,
                            color = SealColors.Cyan,
                            fontSize = 20.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        MorphingCopyButton(
                            textToCopy = code.code,
                            label = "Handoff code",
                            tint = SealColors.Cyan,
                            context = context,
                            onCopied = { viewModel.showSendResultFeedback(copiedMessage) },
                        )
                    }
                }
            }

            outcome.accessCode?.let { code ->
                SealCard(tint = SealColors.Indigo, contentPadding = 16.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SealSectionLabel("Access code", Icons.Rounded.Key, tint = SealColors.Indigo)
                            Text(
                                text = code,
                                color = SealColors.Accent,
                                fontSize = 24.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        MorphingCopyButton(
                            textToCopy = code,
                            label = "Access code",
                            tint = SealColors.Indigo,
                            context = context,
                            onCopied = { viewModel.showSendResultFeedback(copiedMessage) },
                        )
                    }
                }
            }

            outcome.deleteUrl?.let { deleteUrl ->
                LinkCard(
                    title = "Delete link (revoke access)",
                    link = deleteUrl,
                    icon = Icons.Rounded.DeleteForever,
                    context = context,
                    isWarning = true,
                    onCopied = { viewModel.showSendResultFeedback(copiedMessage) },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(17.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, SealColors.Border, RoundedCornerShape(17.dp))
                    .clickable { viewModel.dismissSendResult(resetForAnother = true) }
                    .padding(vertical = 15.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Send, contentDescription = null, tint = SealColors.TextPrimary, modifier = Modifier.size(17.dp))
                Text(
                    text = "Send another file",
                    color = SealColors.TextPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }

    qrPayload?.let { (title, url) ->
        QrCodeDialog(
            title = title,
            subtitle = "Scan with SealDrop or Camera — works offline",
            content = url,
            onDismiss = { qrPayload = null },
        )
    }
}
