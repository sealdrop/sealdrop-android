package io.sealdrop.app.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.sealdrop.app.R
import io.sealdrop.app.qr.QrCodeGenerator
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealChip
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.transfer.SavedDownload
import io.sealdrop.app.transfer.TransferDirection
import io.sealdrop.app.transfer.TransferProgress

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferProgressModalSheet(
    progress: TransferProgress,
    onCancel: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden },
    )
    val phaseIcon = when {
        progress.direction == TransferDirection.DOWNLOAD && progress.stageIndex >= 3 -> Icons.Rounded.VerifiedUser
        progress.direction == TransferDirection.DOWNLOAD -> Icons.Rounded.CloudDownload
        progress.stageIndex == 0 -> Icons.Rounded.Lock
        progress.stageIndex == 1 -> Icons.Rounded.Shield
        progress.stageIndex == 2 -> Icons.Rounded.CloudUpload
        else -> Icons.Rounded.VerifiedUser
    }
    val titles = if (progress.direction == TransferDirection.DOWNLOAD) {
        listOf("Connect", "Download", "Decrypt", "Verify")
    } else {
        listOf("Hash", "Auth", "Upload", "Seal")
    }
    val accentColor = if (progress.stageIndex >= 3) SealColors.Indigo else SealColors.Cyan
    val (speed, eta) = Formatters.speedAndEta(
        bytesTransferred = progress.bytesTransferred,
        bytesTotal = progress.bytesTotal,
        startedAtMs = progress.startedAtMs,
    )

    ModalBottomSheet(
        onDismissRequest = { /* keep non-dismissible while transferring */ },
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
        containerColor = SealColors.BgDeep,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = if (progress.direction == TransferDirection.DOWNLOAD) "Receiving" else "Sending",
                color = SealColors.TextSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
            )

            AuroraTransferRing(
                progress = progress.fraction,
                icon = phaseIcon,
                color = accentColor,
                size = 138.dp,
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = progress.stage,
                    color = SealColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (progress.fraction != null) {
                    Text(
                        text = "${(progress.fraction * 100f).toInt().coerceIn(0, 100)}%",
                        color = SealColors.Cyan,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                SealChip(
                    text = buildString {
                        append(progress.title)
                        if (progress.bytesTotal > 0L) {
                            append(" · ")
                            append(Formatters.formatBytes(progress.bytesTotal))
                        }
                    },
                    tint = SealColors.TextSecondary,
                )
            }

            SealTransferPipeline(
                titles = titles,
                activeIndex = progress.stageIndex,
                isCompleted = false,
                tint = SealColors.Cyan,
                modifier = Modifier.padding(horizontal = 6.dp),
            )

            val metaParts = listOfNotNull(progress.detailText, speed, eta)
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    color = SealColors.TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(SealColors.ErrorRed.copy(alpha = 0.11f))
                    .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.28f), CircleShape)
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 24.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.Close, contentDescription = null, tint = SealColors.ErrorRed, modifier = Modifier.size(16.dp))
                Text(
                    stringResource(R.string.action_cancel),
                    color = SealColors.ErrorRed,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private fun resolveViewMimeType(download: SavedDownload): String {
    if (download.mimeType != "application/octet-stream" && download.mimeType.isNotBlank()) {
        return download.mimeType
    }
    val ext = download.filename.substringAfterLast('.', "").lowercase()
    if (ext.isNotEmpty()) {
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
    }
    return "*/*"
}

@Composable
fun SavedDownloadCard(
    download: SavedDownload,
    context: Context,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit = {},
) {
    SealCard(
        tint = SealColors.Success,
        borderColor = SealColors.Success.copy(alpha = 0.38f),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SealColors.Success, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Saved to Downloads",
                    color = SealColors.Success,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.5.sp,
                )
                Text(
                    text = "${download.filename} · ${Formatters.formatBytes(download.sizeBytes)}",
                    color = SealColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onDismiss) {
                Text("Done", color = SealColors.TextSecondary)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(13.dp))
                    .background(SealColors.Success.copy(alpha = 0.14f))
                    .border(1.dp, SealColors.Success.copy(alpha = 0.30f), RoundedCornerShape(13.dp))
                    .clickable {
                        try {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(download.uri, resolveViewMimeType(download))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, download.filename).apply {
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                        } catch (_: Throwable) {
                            onMessage("No app installed to open this file. Saved in Downloads.")
                        }
                    }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = SealColors.Success, modifier = Modifier.size(16.dp))
                Text(
                    stringResource(R.string.action_open),
                    color = SealColors.Success,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, SealColors.Border, RoundedCornerShape(13.dp))
                    .clickable {
                        try {
                            val clip = ClipData.newRawUri(download.filename, download.uri)
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = download.mimeType.ifBlank { "*/*" }
                                putExtra(Intent.EXTRA_STREAM, download.uri)
                                clipData = clip
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            val chooser = Intent.createChooser(intent, download.filename).apply {
                                clipData = clip
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(chooser)
                        } catch (_: Throwable) {
                            onMessage("Could not open share sheet.")
                        }
                    }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Share, contentDescription = null, tint = SealColors.TextPrimary, modifier = Modifier.size(16.dp))
                Text(
                    stringResource(R.string.action_share),
                    color = SealColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

@Composable
fun QrCodeDialog(
    title: String,
    content: String,
    subtitle: String = "Scan with SealDrop or Camera",
    onDismiss: () -> Unit,
) {
    val bitmap = remember(content) { QrCodeGenerator.generateBitmap(content, 512)?.asImageBitmap() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SealColors.BgRaised,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(subtitle, color = SealColors.TextSecondary, fontSize = 12.sp)
            }
        },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (bitmap != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White)
                            .padding(14.dp),
                    ) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = title,
                            filterQuality = FilterQuality.None,
                            modifier = Modifier.size(220.dp),
                        )
                    }
                } else {
                    Text(
                        text = "Link is too long for a QR code — copy or share it directly.",
                        color = SealColors.WarningAmber,
                        fontSize = 13.sp,
                    )
                }
                Text(
                    text = content,
                    color = SealColors.TextSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = SealColors.Accent, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

fun sharePlainText(context: Context, title: String, text: String) {
    try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, title))
    } catch (_: Throwable) {
        // Share sheet unavailable.
    }
}
