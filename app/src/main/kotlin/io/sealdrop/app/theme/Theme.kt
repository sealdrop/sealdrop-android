package io.sealdrop.app.theme

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale

object SealColors {
    val BgDeep = Color(0xFF06090F)
    val BgMid = Color(0xFF0A101B)
    val BgRaised = Color(0xFF101824)
    val BgSurface = Color(0xFF162130)
    val CardFill = Color(0xEB141B26)
    val GlassTop = Color(0x09FFFFFF)
    val FieldFill = Color(0x42000000)

    val Accent = Color(0xFF3B82F6)
    val AccentTop = Color(0xFF2A6FF1)
    val AccentBottom = Color(0xFF3886F9)
    val AccentDim = Color(0xFF2563EB)
    val Indigo = Color(0xFF6366F1)
    val Cyan = Color(0xFF22D3EE)

    val TextPrimary = Color(0xFFE8EDF4)
    val TextSecondary = Color(0xFFA3B4C8)
    val TextTertiary = Color(0xFF647B94)

    val Success = Color(0xFF34D399)
    val ErrorRed = Color(0xFFF87171)
    val WarningAmber = Color(0xFFFBBF24)

    val Border = Color(0x1DFFFFFF)
    val BorderSubtle = Color(0x10FFFFFF)
    val Divider = Color(0x12FFFFFF)

    val PrimaryButtonBrush = Brush.verticalGradient(listOf(AccentTop, AccentBottom))
    val SuccessButtonBrush = Brush.horizontalGradient(listOf(Accent, Success))
    val AuroraBrush = Brush.linearGradient(listOf(Indigo, Accent, Cyan))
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
    inverseSurface = SealColors.BgSurface,
    inverseOnSurface = SealColors.TextPrimary,
    inversePrimary = SealColors.Cyan,
)

@Composable
fun SealDropTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SealDarkColorScheme,
        content = content,
    )
}

/**
 * Quiet, deep obsidian canvas with a restrained zenith atmospheric glow — matches MeshWaveBackground.swift.
 */
@Composable
fun AuroraBackground(content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(SealColors.BgDeep, SealColors.BgMid),
                ),
            )
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            SealColors.Accent.copy(alpha = 0.11f),
                            SealColors.Accent.copy(alpha = 0.03f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width / 2f, 0f),
                        radius = size.width * 0.95f,
                    ),
                )
            },
        content = content,
    )
}

@Composable
fun SealScreenHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onSettingsClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = if (compact) 26.sp else 32.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
            )
            if (onSettingsClick != null) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.07f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.13f), CircleShape)
                        .clickable(onClick = onSettingsClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = SealColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (!compact && subtitle.isNotEmpty()) {
            Text(
                text = subtitle,
                color = SealColors.TextSecondary,
                fontSize = 14.sp,
                lineHeight = 19.sp,
            )
        }
    }
}

@Composable
fun SealCard(
    modifier: Modifier = Modifier,
    tint: Color = SealColors.Accent,
    borderColor: Color = SealColors.Border,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = SealColors.CardFill,
        border = BorderStroke(0.75.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.032f),
                            Color.Transparent,
                            tint.copy(alpha = 0.035f),
                        ),
                    ),
                )
                .padding(contentPadding),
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
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(13.dp),
            )
        }
        Text(
            text = text.uppercase(Locale.US),
            color = SealColors.TextSecondary,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 1.4.sp,
        )
    }
}

@Composable
fun GlassIconBadge(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    val corner = size * 0.30f
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(tint.copy(alpha = 0.16f))
            .border(1.dp, tint.copy(alpha = 0.32f), RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.44f),
        )
    }
}

@Composable
fun FileTypeBadge(
    filename: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    val ext = filename.substringAfterLast('.', "").lowercase(Locale.US)
    val (icon, tint) = when (ext) {
        "pdf" -> Icons.Rounded.PictureAsPdf to Color(0xFFEF4444)
        "zip", "tar", "gz", "7z", "rar" -> Icons.Rounded.Archive to Color(0xFFF97316)
        "mp4", "mov", "avi", "mkv", "webm" -> Icons.Rounded.Movie to Color(0xFFA855F7)
        "mp3", "wav", "aac", "flac", "m4a" -> Icons.Rounded.AudioFile to Color(0xFFEC4899)
        "jpg", "jpeg", "png", "gif", "webp", "heic", "heif" -> Icons.Rounded.Image to Color(0xFF22C55E)
        "txt", "md", "csv", "json", "kt", "swift", "ts", "js", "py" -> Icons.Rounded.Description to SealColors.Accent
        "xls", "xlsx", "ppt", "pptx", "doc", "docx" -> Icons.Rounded.TableChart to SealColors.Cyan
        else -> Icons.AutoMirrored.Rounded.InsertDriveFile to SealColors.Accent
    }
    GlassIconBadge(icon = icon, tint = tint, modifier = modifier, size = size)
}

@Composable
fun SealChip(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = SealColors.TextSecondary,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.24f), CircleShape)
            .padding(horizontal = 9.dp, vertical = 4.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = text,
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SealBadge(
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = SealColors.Cyan,
) = SealChip(text = text, modifier = modifier, tint = tint)

@Composable
fun SealStatusBanner(
    icon: ImageVector,
    text: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(tint.copy(alpha = 0.10f))
            .border(1.dp, tint.copy(alpha = 0.26f), RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(
            text = text,
            color = tint,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 18.sp,
        )
    }
}

@Composable
fun GlowPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    brush: Brush = SealColors.PrimaryButtonBrush,
    solidTint: Color? = null,
) {
    val active = enabled && !loading
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && active) 0.972f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "glowBtnScale",
    )
    val shape = RoundedCornerShape(18.dp)
    val effectiveBrush = solidTint?.let { Brush.verticalGradient(listOf(it.copy(alpha = 0.92f), it)) } ?: brush

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .scale(scale)
            .clip(shape)
            .then(
                if (active || loading) {
                    Modifier
                        .background(effectiveBrush)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.20f), Color.Transparent),
                            ),
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.18f), shape)
                } else {
                    Modifier
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, SealColors.Border, shape)
                },
            )
            .clickable(
                enabled = active,
                interactionSource = interactionSource,
                indication = null,
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        val fg = if (active || loading) Color.White else SealColors.TextSecondary.copy(alpha = 0.6f)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 18.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = Color.White,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(10.dp))
            } else if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(9.dp))
            }
            Text(
                text = text,
                color = fg,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
            )
        }
    }
}

@Composable
fun MorphingCopyButton(
    textToCopy: String,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = SealColors.Accent,
    sensitive: Boolean = true,
    context: Context,
    onCopied: (() -> Unit)? = null,
) {
    var copied by remember(textToCopy) { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val activeTint by animateColorAsState(
        targetValue = if (copied) SealColors.Success else tint,
        label = "copyTint",
    )

    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }

    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(activeTint.copy(alpha = 0.14f))
            .border(1.dp, activeTint.copy(alpha = 0.28f), CircleShape)
            .clickable {
                SecureClipboard.copy(context, label, textToCopy, sensitive = sensitive)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                copied = true
                onCopied?.invoke()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
            contentDescription = if (copied) "Copied" else "Copy $label",
            tint = activeTint,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
fun LinkCard(
    title: String,
    link: String,
    icon: ImageVector,
    context: Context,
    modifier: Modifier = Modifier,
    tint: Color = SealColors.Accent,
    isWarning: Boolean = false,
    sensitive: Boolean = true,
    onCopied: (() -> Unit)? = null,
) {
    val headerTint = if (isWarning) SealColors.WarningAmber else SealColors.TextSecondary
    val bgTint = if (isWarning) SealColors.WarningAmber.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.045f)
    val borderTint = if (isWarning) SealColors.WarningAmber.copy(alpha = 0.28f) else SealColors.Border
    val shape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgTint)
            .border(1.dp, borderTint, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = headerTint, modifier = Modifier.size(13.dp))
            Text(
                text = title.uppercase(Locale.US),
                color = headerTint,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = link,
                color = SealColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            MorphingCopyButton(
                textToCopy = link,
                label = title,
                tint = if (isWarning) SealColors.WarningAmber else tint,
                sensitive = sensitive,
                context = context,
                onCopied = onCopied,
            )
        }
    }
}

@Composable
fun SubtleDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(SealColors.Divider),
    )
}

object Formatters {
    fun formatBytes(bytes: Long): String {
        val clamped = bytes.coerceAtLeast(0L)
        if (clamped < 1024L) return "$clamped B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = clamped.toDouble() / 1024.0
        var unitIdx = 0
        while (value >= 1024.0 && unitIdx < units.lastIndex) {
            value /= 1024.0
            unitIdx++
        }
        return String.format(Locale.US, if (value >= 100) "%.0f %s" else "%.1f %s", value, units[unitIdx])
    }

    fun shortId(id: String): String =
        if (id.length > 10) "${id.take(6)}…${id.takeLast(4)}" else id

    fun relativeExpiry(isoString: String): String {
        val instant = runCatching { OffsetDateTime.parse(isoString).toInstant() }
            .getOrElse { runCatching { Instant.parse(isoString) }.getOrNull() }
            ?: return isoString
        val seconds = Duration.between(Instant.now(), instant).seconds
        if (seconds <= 0L) return "Expired"
        val minutes = seconds / 60L
        if (minutes < 1L) return "<1m left"
        if (minutes < 60L) return "${minutes}m left"
        val hours = seconds / 3600L
        if (hours < 24L) return "${hours}h left"
        val days = seconds / 86_400L
        return "${days}d left"
    }

    fun speedAndEta(bytesTransferred: Long, bytesTotal: Long, startedAtMs: Long): Pair<String?, String?> {
        val elapsedSec = (System.currentTimeMillis() - startedAtMs) / 1000.0
        if (elapsedSec < 0.7 || bytesTransferred <= 0L) return null to null
        val bps = bytesTransferred / elapsedSec
        val speed = "${formatBytes(bps.toLong())}/s"
        val eta = if (bytesTotal > bytesTransferred && bps > 100.0) {
            val rem = ((bytesTotal - bytesTransferred) / bps).toLong()
            if (rem < 60L) "${rem}s left" else "${rem / 60L}m ${rem % 60L}s left"
        } else {
            null
        }
        return speed to eta
    }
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
        runCatching { manager.setPrimaryClip(clip) }
    }

    fun readText(context: Context): String? = runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        val item = clip.getItemAt(0) ?: return null
        item.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
