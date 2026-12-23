package io.sealdrop.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.sealdrop.app.qr.QrCodeGenerator
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.transfer.SavedDownload
import io.sealdrop.app.transfer.TransferProgress

@Composable
fun ActiveTransferCard(
    progress: TransferProgress,
    onCancel: () -> Unit,
) {
    SealCard(borderColor = SealColors.Accent.copy(alpha = 0.40f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = progress.title,
                    color = SealColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = progress.stage,
                    color = SealColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onCancel) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Cancel", modifier = Modifier.padding(start = 4.dp))
            }
        }
        val fraction = progress.fraction
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp)),
                color = SealColors.Cyan,
                trackColor = Color.White.copy(alpha = 0.08f),
            )
            Text(
                text = "${(fraction * 100f).toInt().coerceIn(0, 100)}%",
                color = SealColors.Cyan,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp)),
                color = SealColors.Accent,
                trackColor = Color.White.copy(alpha = 0.08f),
            )
        }
    }
}

@Composable
fun SavedDownloadCard(
    download: SavedDownload,
    context: Context,
    onDismiss: () -> Unit,
) {
    SealCard(borderColor = SealColors.Success.copy(alpha = 0.40f)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = SealColors.Success)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Saved to Downloads",
                    color = SealColors.Success,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${download.filename} (${Formatters.formatBytes(download.sizeBytes)})",
                    color = SealColors.TextPrimary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onDismiss) { Text("Done") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(download.uri, download.mimeType)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { context.startActivity(Intent.createChooser(intent, download.filename)) }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = SealColors.TextPrimary),
            ) {
                Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Open", modifier = Modifier.padding(start = 6.dp))
            }
            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = download.mimeType
                        putExtra(Intent.EXTRA_STREAM, download.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { context.startActivity(Intent.createChooser(intent, download.filename)) }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = SealColors.TextPrimary),
            ) {
                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Share", modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
fun QrCodeDialog(
    title: String,
    content: String,
    onDismiss: () -> Unit,
) {
    val bitmap = remember(content) { QrCodeGenerator.generateBitmap(content, 512).asImageBitmap() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SealColors.BgRaised,
        title = { Text(title, color = SealColors.TextPrimary) },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(12.dp),
                ) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = title,
                        modifier = Modifier.size(220.dp),
                    )
                }
                Text(
                    text = content,
                    color = SealColors.TextSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 3,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

fun sharePlainText(context: Context, title: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, title)) }
}
