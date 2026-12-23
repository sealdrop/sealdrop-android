package io.sealdrop.app.theme

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

object SealColors {
    val BgDeep = Color(0xFF070B10)
    val Bg = Color(0xFF0C1319)
    val BgRaised = Color(0xFF111C26)
    val BgSurface = Color(0xFF172636)
    val SurfaceRaised = Color(0xFF1A2F42)
    val CardFill = Color(0xEB141B26)

    val Accent = Color(0xFF3B82F6)
    val AccentDim = Color(0xFF2563EB)
    val Indigo = Color(0xFF6366F1)
    val Cyan = Color(0xFF22D3EE)

    val TextPrimary = Color(0xFFE8EDF4)
    val TextSecondary = Color(0xFFA3B4C8)
    val TextTertiary = Color(0xFF647B94)

    val Success = Color(0xFF34D399)
    val ErrorRed = Color(0xFFF87171)
    val WarningAmber = Color(0xFFFBBF24)

    val Border = Color(0x1FFFFFFF)
    val BorderSubtle = Color(0x12FFFFFF)
}

private val SealDarkColorScheme = darkColorScheme(
    primary = SealColors.Accent,
    onPrimary = Color.White,
    primaryContainer = SealColors.AccentDim,
    onPrimaryContainer = Color.White,
    secondary = SealColors.Cyan,
    onSecondary = SealColors.BgDeep,
    tertiary = SealColors.Indigo,
    background = SealColors.BgDeep,
    onBackground = SealColors.TextPrimary,
    surface = SealColors.BgRaised,
    onSurface = SealColors.TextPrimary,
    surfaceVariant = SealColors.BgSurface,
    onSurfaceVariant = SealColors.TextSecondary,
    error = SealColors.ErrorRed,
    onError = SealColors.BgDeep,
    outline = SealColors.Border,
)

@Composable
fun SealDropTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SealDarkColorScheme,
        content = content,
    )
}

@Composable
fun AuroraBackground(content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(SealColors.BgDeep, SealColors.Bg, SealColors.BgRaised),
                ),
            )
            .background(
                Brush.radialGradient(
                    colors = listOf(SealColors.Accent.copy(alpha = 0.14f), Color.Transparent),
                    radius = 900f,
                ),
            ),
        content = content,
    )
}

@Composable
fun SealScreenHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = SealColors.TextPrimary,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            color = SealColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun SealCard(
    modifier: Modifier = Modifier,
    borderColor: Color = SealColors.Border,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = SealColors.CardFill,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
fun SealSectionLabel(
    text: String,
    icon: ImageVector? = null,
    tint: Color = SealColors.Accent,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = text.uppercase(Locale.US),
            color = SealColors.TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 1.2.sp,
        )
    }
}

@Composable
fun SealBadge(
    text: String,
    tint: Color = SealColors.Cyan,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = tint,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.30f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
fun GlowPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    containerColor: Color = SealColors.Accent,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 18.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = Color.White,
            disabledContainerColor = Color.White.copy(alpha = 0.08f),
            disabledContentColor = SealColors.TextSecondary.copy(alpha = 0.6f),
        ),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = Color.White,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text = text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
fun LinkCopyBox(
    label: String,
    value: String,
    onCopy: () -> Unit,
    tint: Color = SealColors.Accent,
    isWarning: Boolean = false,
) {
    val boxColor = if (isWarning) SealColors.WarningAmber.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.05f)
    val borderColor = if (isWarning) SealColors.WarningAmber.copy(alpha = 0.30f) else SealColors.Border
    val headerColor = if (isWarning) SealColors.WarningAmber else SealColors.TextSecondary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(boxColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label.uppercase(Locale.US),
            color = headerColor,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                color = SealColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = "Copy $label",
                    tint = if (isWarning) SealColors.WarningAmber else tint,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

object Formatters {
    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble() / 1024.0
        var unitIdx = 0
        while (value >= 1024.0 && unitIdx < units.lastIndex) {
            value /= 1024.0
            unitIdx++
        }
        return String.format(Locale.US, if (value >= 100) "%.0f %s" else "%.1f %s", value, units[unitIdx])
    }

    fun shortId(id: String): String =
        if (id.length > 10) "${id.take(6)}...${id.takeLast(4)}" else id
}

object SecureClipboard {
    fun copy(context: Context, label: String, text: String, sensitive: Boolean = true) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText(label, text)
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        manager.setPrimaryClip(clip)
    }

    fun readText(context: Context): String? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val item = manager.primaryClip?.getItemAt(0) ?: return null
        return item.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }
}
