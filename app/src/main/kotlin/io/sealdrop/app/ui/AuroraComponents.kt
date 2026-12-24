package io.sealdrop.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.sealdrop.app.theme.SealColors
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val DotMaskTransformation = VisualTransformation { text ->
    TransformedText(AnnotatedString("•".repeat(text.text.length)), OffsetMapping.Identity)
}

/**
 * Capsule segmented control matching iOS ExpirySegmentedControl / Protection / Padding pickers.
 */
@Composable
fun <T> SealSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.30f))
            .border(1.dp, SealColors.Border, CircleShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            val bg by animateColorAsState(
                targetValue = if (isSelected) Color.White.copy(alpha = 0.15f) else Color.Transparent,
                label = "segBg",
            )
            val border by animateColorAsState(
                targetValue = if (isSelected) Color.White.copy(alpha = 0.24f) else Color.Transparent,
                label = "segBorder",
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) Color.White else SealColors.TextSecondary,
                label = "segFg",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(bg)
                    .border(0.75.dp, border, CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!isSelected) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(value)
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = fg,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Glass text input matching iOS SealFieldBackground with focus border glow and optional trailing action.
 */
@Composable
fun SealGlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    tint: Color = SealColors.Accent,
    monospace: Boolean = false,
    masked: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 5,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    onFocusChange: ((Boolean) -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (focused) tint.copy(alpha = 0.78f) else SealColors.Border,
        label = "fieldBorder",
    )
    val shape = RoundedCornerShape(15.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(SealColors.FieldFill)
            .border(if (focused) 1.5.dp else 1.dp, borderColor, shape)
            .padding(horizontal = 13.dp, vertical = if (singleLine) 12.dp else 12.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (focused) tint else SealColors.TextTertiary,
                modifier = Modifier
                    .padding(top = if (singleLine) 0.dp else 2.dp)
                    .size(18.dp),
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = SealColors.TextTertiary,
                    fontSize = if (monospace) 13.5.sp else 14.sp,
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                    maxLines = maxLines,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                minLines = minLines,
                maxLines = maxLines,
                textStyle = TextStyle(
                    color = SealColors.TextPrimary,
                    fontSize = if (monospace) 13.5.sp else 14.5.sp,
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                    fontWeight = if (monospace) FontWeight.Medium else FontWeight.Normal,
                    lineHeight = 20.sp,
                ),
                cursorBrush = SolidColor(tint),
                visualTransformation = if (masked) DotMaskTransformation else VisualTransformation.None,
                keyboardOptions = if (masked && keyboardOptions == KeyboardOptions.Default) {
                    KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
                } else {
                    keyboardOptions
                },
                keyboardActions = keyboardActions,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged {
                        focused = it.isFocused
                        onFocusChange?.invoke(it.isFocused)
                    },
            )
        }
        if (trailingContent != null) {
            trailingContent()
        }
    }
}

/**
 * High-frame-rate orbital transfer ring matching iOS AuroraTransferRing.
 */
@Composable
fun AuroraTransferRing(
    progress: Float?,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    color: Color = SealColors.Cyan,
    size: Dp = 140.dp,
) {
    val infinite = rememberInfiniteTransition(label = "orbital")
    val outerAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Restart),
        label = "outerSpin",
    )
    val innerAngle by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(5_500, easing = LinearEasing), RepeatMode.Restart),
        label = "innerSpin",
    )
    val indeterminateSweep by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1_800, easing = LinearEasing), RepeatMode.Restart),
        label = "indetSpin",
    )
    val clamped = progress?.coerceIn(0f, 1f)

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = this.size.width
            val center = Offset(w / 2f, w / 2f)

            // Ambient radial glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = 0.24f), SealColors.Indigo.copy(alpha = 0.08f), Color.Transparent),
                    center = center,
                    radius = w * 0.54f,
                ),
                radius = w * 0.54f,
                center = center,
            )

            // Outer rotating dashed cipher ring
            rotate(outerAngle, pivot = center) {
                drawCircle(
                    color = color.copy(alpha = 0.28f),
                    radius = w * 0.48f,
                    center = center,
                    style = Stroke(
                        width = 1.6.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 24f), 0f),
                    ),
                )
            }

            // Track ring
            val trackRadius = w * 0.39f
            val trackStroke = 7.dp.toPx()
            drawCircle(
                color = Color.White.copy(alpha = 0.09f),
                radius = trackRadius,
                center = center,
                style = Stroke(width = trackStroke),
            )

            // Counter-rotating inner aurora arc
            rotate(innerAngle, pivot = center) {
                val innerR = w * 0.31f
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color.Transparent,
                            SealColors.Cyan.copy(alpha = 0.85f),
                            SealColors.Indigo.copy(alpha = 0.4f),
                            Color.Transparent,
                        ),
                        center = center,
                    ),
                    startAngle = 20f,
                    sweepAngle = 82f,
                    useCenter = false,
                    topLeft = Offset(center.x - innerR, center.y - innerR),
                    size = Size(innerR * 2f, innerR * 2f),
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            // Progress arc or smooth indeterminate sweep
            val progressBrush = Brush.sweepGradient(
                colors = listOf(SealColors.Indigo, SealColors.Accent, SealColors.Cyan, SealColors.Indigo),
                center = center,
            )
            val arcTopLeft = Offset(center.x - trackRadius, center.y - trackRadius)
            val arcSize = Size(trackRadius * 2f, trackRadius * 2f)

            if (clamped != null) {
                drawArc(
                    brush = progressBrush,
                    startAngle = -90f,
                    sweepAngle = 360f * clamped,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = trackStroke, cap = StrokeCap.Round),
                )
                if (clamped > 0.01f && clamped < 0.995f) {
                    val rad = (clamped * 360f - 90f) * (PI / 180.0)
                    val tip = Offset(
                        x = center.x + (cos(rad) * trackRadius).toFloat(),
                        y = center.y + (sin(rad) * trackRadius).toFloat(),
                    )
                    drawCircle(color = SealColors.Cyan.copy(alpha = 0.45f), radius = 9.dp.toPx(), center = tip)
                    drawCircle(color = Color.White, radius = 4.5.dp.toPx(), center = tip)
                }
            } else {
                rotate(indeterminateSweep, pivot = center) {
                    drawArc(
                        brush = progressBrush,
                        startAngle = -90f,
                        sweepAngle = 92f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = trackStroke, cap = StrokeCap.Round),
                    )
                }
            }
        }

        // Center frosted medallion
        val medallionSize = size * 0.48f
        Box(
            modifier = Modifier
                .size(medallionSize)
                .clip(CircleShape)
                .background(SealColors.CardFill)
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(Color.White.copy(alpha = 0.30f), color.copy(alpha = 0.30f)),
                    ),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(size * 0.20f),
            )
        }
    }
}

/**
 * 4-stage cryptographic pipeline stepper matching iOS SealTransferPipeline.
 */
@Composable
fun SealTransferPipeline(
    titles: List<String>,
    activeIndex: Int,
    modifier: Modifier = Modifier,
    isCompleted: Boolean = false,
    tint: Color = SealColors.Cyan,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        titles.forEachIndexed { idx, title ->
            val done = isCompleted || idx < activeIndex
            val active = !isCompleted && idx == activeIndex
            val nodeColor = when {
                done -> SealColors.Success
                active -> tint
                else -> Color.White.copy(alpha = 0.22f)
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier.size(22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (active) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(nodeColor.copy(alpha = 0.22f)),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(if (done) 14.dp else if (active) 10.dp else 8.dp)
                            .clip(CircleShape)
                            .background(nodeColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Color.Black.copy(alpha = 0.8f),
                                modifier = Modifier.size(9.dp),
                            )
                        }
                    }
                }
                Text(
                    text = title.uppercase(Locale.US),
                    color = if (done || active) SealColors.TextPrimary else SealColors.TextTertiary,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (done || active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
            if (idx < titles.lastIndex) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = 17.dp, start = 2.dp, end = 2.dp)
                        .height(2.dp)
                        .clip(CircleShape)
                        .then(
                            if (idx < activeIndex || isCompleted) {
                                Modifier.background(SealColors.AuroraBrush)
                            } else {
                                Modifier.background(Color.White.copy(alpha = 0.12f))
                            },
                        ),
                )
            }
        }
    }
}

/**
 * Animated emerald completion ring + checkmark matching iOS SealCompletionEmblem.
 */
@Composable
fun SealCompletionEmblem(
    modifier: Modifier = Modifier,
    color: Color = SealColors.Success,
    size: Dp = 88.dp,
) {
    val ringProgress = remember { Animatable(0f) }
    val checkScale = remember { Animatable(0.55f) }
    val pulseScale = remember { Animatable(0.95f) }
    val pulseAlpha = remember { Animatable(0.38f) }

    LaunchedEffect(Unit) {
        launch { ringProgress.animateTo(1f, tween(550, easing = FastOutSlowInEasing)) }
        launch {
            kotlinx.coroutines.delay(140)
            checkScale.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium))
        }
        launch {
            kotlinx.coroutines.delay(160)
            launch { pulseScale.animateTo(1.38f, tween(900, easing = FastOutSlowInEasing)) }
            launch { pulseAlpha.animateTo(0f, tween(900, easing = FastOutSlowInEasing)) }
        }
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val stroke = 3.dp.toPx()
            val radius = (this.size.minDimension - stroke) / 2f
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            drawCircle(
                color = color.copy(alpha = pulseAlpha.value),
                radius = radius * pulseScale.value,
                center = center,
                style = Stroke(width = 1.5.dp.toPx()),
            )
            drawCircle(
                color = color.copy(alpha = 0.11f),
                radius = radius,
                center = center,
            )
            drawCircle(
                color = color.copy(alpha = 0.18f),
                radius = radius,
                center = center,
                style = Stroke(width = stroke),
            )
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = 360f * ringProgress.value,
                useCenter = false,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = "Complete",
            tint = color,
            modifier = Modifier
                .size(size * 0.42f)
                .scale(checkScale.value),
        )
    }
}
