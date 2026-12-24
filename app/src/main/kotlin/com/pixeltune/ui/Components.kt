package com.pixeltune.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Apods' Midnight card: near-black surface, 22 dp corners and a fine even edge. Rises into place
 * with its screen, and presses in with a haptic tick when it can be tapped.
 */
@Composable
fun MidnightCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    padding: Dp = 20.dp,
    color: Color = MaterialTheme.colorScheme.surface,
    edge: Color = Midnight.CardEdge,
    content: @Composable ColumnScope.() -> Unit
) {
    val base = modifier.entrance().fillMaxWidth()
    if (onClick != null) {
        val reduced = LocalReducedMotion.current
        val haptic = LocalHapticFeedback.current
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val scale by animateFloatAsState(if (pressed && enabled) Motion.PRESS_SCALE else 1f, Motion.press(reduced), label = "cardPress")
        Surface(
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() },
            enabled = enabled,
            interactionSource = interaction,
            shape = MaterialTheme.shapes.extraLarge,
            color = color,
            border = BorderStroke(1.dp, edge),
            modifier = base.graphicsLayer { scaleX = scale; scaleY = scale }
        ) { Column(Modifier.padding(padding), content = content) }
    } else {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = color,
            border = BorderStroke(1.dp, edge),
            modifier = base
        ) { Column(Modifier.padding(padding), content = content) }
    }
}

/** Editorial screen header: tight bold title, quiet subtitle, optional trailing control. */
@Composable
fun Header(title: String, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.entrance().fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/**
 * A tip for something only the phone itself can change. [onOpen], when given, opens the right
 * settings screen; [openLabel] says where, e.g. "Open on the phone".
 */
@Composable
fun TipCard(tip: com.pixeltune.tune.ManualTip, onOpen: (() -> Unit)? = null, openLabel: String? = null) {
    MidnightCard {
        Text(tip.title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(tip.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val shortcut = tip.shortcut
        if (onOpen != null && shortcut != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                androidx.compose.material3.TextButton(onClick = onOpen) { Text(openLabel ?: "Open ${shortcut.label}") }
            }
        }
    }
}

/** The monthly reminder's on/off switch, with a line on what it does. */
@Composable
fun ReminderCard(on: Boolean, onChange: (Boolean) -> Unit) {
    MidnightCard {
        Row(
            Modifier.fillMaxWidth().toggleable(value = on, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Remind me monthly", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(3.dp))
                Text(
                    "A notification when this ${LocalThisForm.current.noun} hasn't had a tune-up for a month.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(14.dp))
            androidx.compose.material3.Switch(
                checked = on,
                onCheckedChange = null,
                colors = androidx.compose.material3.SwitchDefaults.colors(
                    checkedTrackColor = Midnight.ReadyGreen,
                    checkedThumbColor = androidx.compose.ui.graphics.Color.White,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    uncheckedBorderColor = MaterialTheme.colorScheme.outline
                )
            )
        }
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text.uppercase(Locale.ROOT),
        style = SectionLabelStyle,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
        modifier = Modifier.entrance().padding(start = 10.dp, top = 8.dp)
    )
}

enum class Level { GOOD, WARN, BAD, NEUTRAL }

@Composable
fun levelColor(level: Level): Color = when (level) {
    Level.GOOD -> Midnight.ReadyGreen
    Level.WARN -> Midnight.WarningAmber
    Level.BAD -> Midnight.ErrorRed
    Level.NEUTRAL -> MaterialTheme.colorScheme.outline
}

/** A status light that fades between colours, and breathes while [pulse] is on. */
@Composable
fun Dot(level: Level, size: Int = 7, pulse: Boolean = false) {
    val reduced = LocalReducedMotion.current
    val color by animateColorAsState(levelColor(level), Motion.colorFade(reduced), label = "dot")
    if (pulse && !reduced) {
        val t = rememberInfiniteTransition(label = "dotPulse")
        val halo by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "halo")
        Box(Modifier.size((size * 2.6f).dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(size.dp)
                    .graphicsLayer { scaleX = 1f + halo * 1.6f; scaleY = 1f + halo * 1.6f; alpha = (1f - halo) * 0.5f }
                    .background(color, CircleShape)
            )
            Box(Modifier.size(size.dp).background(color, CircleShape))
        }
    } else {
        Box(Modifier.size(size.dp).background(color, CircleShape))
    }
}

@Composable
fun StatusLine(level: Level, text: String, pulse: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(level, pulse = pulse)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun HairDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

/** Value in a small pill, as in Apods' studio sliders. */
@Composable
fun Pill(text: String, level: Level = Level.NEUTRAL) {
    val accent = if (level == Level.NEUTRAL) MaterialTheme.colorScheme.onSurfaceVariant else levelColor(level)
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = accent.copy(alpha = 0.14f),
        contentColor = accent,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/** Silver pill button that presses in with a haptic tick. [big] is the screen's one main action. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    big: Boolean = false,
    sub: String? = null
) {
    val reduced = LocalReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) 0.96f else 1f, Motion.press(reduced), label = "buttonPress")
    Button(
        onClick = {
            haptic.performHapticFeedback(if (big) HapticFeedbackType.Confirm else HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        interactionSource = interaction,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (big) Modifier.fillMaxWidth().heightIn(min = 60.dp) else Modifier),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text,
                style = if (big) MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                else MaterialTheme.typography.labelLarge
            )
            if (sub != null) {
                Text(sub, style = MaterialTheme.typography.labelSmall, modifier = Modifier.graphicsLayer { alpha = 0.7f })
            }
        }
    }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) 0.96f else 1f, Motion.press(reduced), label = "buttonPress")
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier.graphicsLayer { scaleX = scale; scaleY = scale },
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface) }
}

@Composable
fun BusyBanner(label: String, hint: String? = null) {
    MidnightCard(padding = 16.dp, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spinner(MaterialTheme.colorScheme.primary, Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column {
                Text("$label…", style = MaterialTheme.typography.bodyMedium)
                if (hint != null) {
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun MessageBanner(message: Message, onDismiss: () -> Unit, onCopyDetails: (() -> Unit)? = null) {
    val color = if (message.isError) Midnight.ErrorRed else Midnight.ReadyGreen
    MidnightCard(
        onClick = onDismiss,
        padding = 16.dp,
        color = lerp(MaterialTheme.colorScheme.surface, color, 0.10f),
        edge = color.copy(alpha = 0.35f)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 6.dp)) { Dot(if (message.isError) Level.BAD else Level.GOOD) }
            Spacer(Modifier.width(10.dp))
            Text(message.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
        if (message.isError && onCopyDetails != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                androidx.compose.material3.TextButton(onClick = onCopyDetails) {
                    Text("Copy details", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** A green note that it's safe to walk away. */
@Composable
fun OkToLeave(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(Midnight.ReadyGreen.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp), tint = Midnight.ReadyGreen)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Shows and hides with a fade and a smooth change of height. */
@Composable
fun Reveal(visible: Boolean, content: @Composable () -> Unit) {
    val reduced = LocalReducedMotion.current
    AnimatedVisibility(
        visible,
        enter = if (reduced) fadeIn(tween(0)) else fadeIn(tween(280)) + expandVertically(Motion.sheet(reduced)),
        exit = if (reduced) fadeOut(tween(0)) else fadeOut(tween(180)) + shrinkVertically(Motion.sheet(reduced))
    ) { content() }
}

/**
 * Apods' ring gauge: a track, a soft glow and a gradient arc that fills from empty when first
 * shown, with the number counting up alongside.
 */
@Composable
fun RingGauge(
    fraction: Float?,
    color: Color,
    label: String,
    caption: String,
    modifier: Modifier = Modifier,
    ringSize: Dp = 76.dp,
    stroke: Dp = 6.dp
) {
    val reduced = LocalReducedMotion.current
    val target = (fraction ?: 0f).coerceIn(0f, 1f)
    val progress = remember { Animatable(if (reduced) target else 0f) }
    LaunchedEffect(target) { progress.animateTo(target, Motion.fill(reduced)) }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(ringSize), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(ringSize)) {
                val s = stroke.toPx()
                val topLeft = Offset(s / 2, s / 2)
                val arcSize = Size(size.width - s, size.height - s)
                drawArc(track, -90f, 360f, false, topLeft, arcSize, style = Stroke(s, cap = StrokeCap.Round))
                val p = progress.value
                if (fraction != null && p > 0.001f) {
                    drawArc(color.copy(alpha = 0.16f), -90f, 360f * p, false, topLeft, arcSize, style = Stroke(s * 1.9f, cap = StrokeCap.Round))
                    drawArc(
                        Brush.linearGradient(listOf(lerp(color, Color.White, 0.35f), color)),
                        -90f, 360f * p, false, topLeft, arcSize, style = Stroke(s, cap = StrokeCap.Round)
                    )
                }
            }
            Text(
                if (fraction != null) "${(progress.value * 100).roundToInt()}%" else "–",
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold)
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        Text(
            caption,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** A tick that draws itself in. */
@Composable
fun DrawnCheck(color: Color, modifier: Modifier = Modifier, strokeWidth: Dp = 2.4.dp, delayMs: Int = 0) {
    val reduced = LocalReducedMotion.current
    val progress = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(420, delayMillis = delayMs, easing = EntranceEasing)) }
    Canvas(modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.26f, size.height * 0.53f)
            lineTo(size.width * 0.44f, size.height * 0.70f)
            lineTo(size.width * 0.76f, size.height * 0.34f)
        }
        val measure = PathMeasure().apply { setPath(path, false) }
        val partial = Path()
        measure.getSegment(0f, measure.length * progress.value, partial, true)
        drawPath(partial, color, style = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** A cross that draws itself in, for a step that didn't work. */
@Composable
fun DrawnCross(color: Color, modifier: Modifier = Modifier, strokeWidth: Dp = 2.4.dp) {
    val reduced = LocalReducedMotion.current
    val progress = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(360, easing = EntranceEasing)) }
    Canvas(modifier) {
        val a = size.width * 0.34f
        val b = size.width * 0.66f
        val p = progress.value
        val first = (p * 2).coerceAtMost(1f)
        val second = (p * 2 - 1).coerceIn(0f, 1f)
        val w = strokeWidth.toPx()
        drawLine(color, Offset(a, a), Offset(a + (b - a) * first, a + (b - a) * first), w, StrokeCap.Round)
        if (second > 0f) drawLine(color, Offset(b, a), Offset(b - (b - a) * second, a + (b - a) * second), w, StrokeCap.Round)
    }
}

/** An arc that sweeps round while something is happening. */
@Composable
fun Spinner(color: Color, modifier: Modifier = Modifier, strokeWidth: Dp = 2.4.dp) {
    if (LocalReducedMotion.current) {
        // Animations are off: a still quarter arc reads as "in progress" without moving.
        Canvas(modifier) {
            val w = strokeWidth.toPx()
            val topLeft = Offset(w / 2, w / 2)
            val arcSize = Size(size.width - w, size.height - w)
            drawArc(color.copy(alpha = 0.16f), 0f, 360f, false, topLeft, arcSize, style = Stroke(w))
            drawArc(color, -90f, 100f, false, topLeft, arcSize, style = Stroke(w, cap = StrokeCap.Round))
        }
        return
    }
    val t = rememberInfiniteTransition(label = "spinner")
    val turn by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "turn")
    val sweep by t.animateFloat(40f, 250f, infiniteRepeatable(tween(900, easing = EntranceEasing), RepeatMode.Reverse), label = "sweep")
    Canvas(modifier) {
        val w = strokeWidth.toPx()
        val topLeft = Offset(w / 2, w / 2)
        val arcSize = Size(size.width - w, size.height - w)
        drawArc(color.copy(alpha = 0.16f), 0f, 360f, false, topLeft, arcSize, style = Stroke(w))
        drawArc(color, turn - 90f, sweep, false, topLeft, arcSize, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** A number in a soft circle, for numbered instructions. */
@Composable
fun StepNumber(number: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.size(24.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text("$number", style = MaterialTheme.typography.labelMedium, fontSize = 12.sp)
    }
}

/** Grows from slightly small with a soft overshoot when it first appears. */
@Composable
fun Modifier.popIn(): Modifier {
    val reduced = LocalReducedMotion.current
    val s = remember { Animatable(if (reduced) 1f else 0.6f) }
    LaunchedEffect(Unit) { if (!reduced) s.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 420f)) }
    return graphicsLayer { scaleX = s.value; scaleY = s.value }
}
