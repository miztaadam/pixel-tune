package com.pixeltune.ui

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/*
 * Motion, from Apods: calm, non-bouncy springs, a quick press-in on cards, colour fades, and a
 * staggered rise as each screen appears. All of it snaps when the phone's animations are off.
 */

/** True when this phone's animations are turned off: then everything snaps into place. */
val LocalReducedMotion = staticCompositionLocalOf { false }

object Motion {
    const val PRESS_SCALE = 0.975f

    fun <T> standard(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)

    /** Screens and panels sliding in. */
    fun <T> sheet(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) tween(160) else spring(dampingRatio = 0.84f, stiffness = 380f)

    fun <T> press(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(Spring.DampingRatioNoBouncy, Spring.StiffnessHigh)

    /** Colour changes: status lights and step states. */
    fun <T> colorFade(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(420, easing = FastOutSlowInEasing)

    /** Gauges filling and numbers counting up. */
    fun <T> fill(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(900, easing = EntranceEasing)
}

fun isReducedMotion(context: Context): Boolean = try {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0f
} catch (_: Throwable) {
    false
}

@Composable
fun ProvideMotion(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val reduced = remember(context) { isReducedMotion(context) }
    CompositionLocalProvider(LocalReducedMotion provides reduced, content = content)
}

/**
 * Counts the cards and labels of one screen in the order they first appear, so they rise into
 * place one after another. Each screen makes a fresh one with [ProvideEntrance].
 */
class EntranceStagger {
    private val startedAtMs = SystemClock.uptimeMillis()
    private var next = 0
    fun elapsedMs(): Long = SystemClock.uptimeMillis() - startedAtMs
    fun nextOrder(): Int = next++
}

private val LocalEntrance = compositionLocalOf<EntranceStagger?> { null }

/** Gives the screen shown for [key] its own entrance: everything in it rises in again. */
@Composable
fun ProvideEntrance(key: Any, content: @Composable () -> Unit) {
    val stagger = remember(key) { EntranceStagger() }
    CompositionLocalProvider(LocalEntrance provides stagger, content = content)
}

/** Long enough for the first screenful; anything composed later (by scrolling) just appears. */
private const val ENTRANCE_WINDOW_MS = 600L
private const val STAGGER_STEP_MS = 40L
private const val MAX_STAGGER_STEPS = 8
private const val ENTRANCE_DURATION_MS = 360
private val ENTRANCE_RISE = 14.dp

/** Decelerates hard at the end, so things settle rather than stop. */
val EntranceEasing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/**
 * Fades and lifts this element into place the first time its screen is shown, a beat after the
 * element above it. Does nothing with reduced motion, or outside a [ProvideEntrance].
 */
@Composable
fun Modifier.entrance(): Modifier {
    val stagger = LocalEntrance.current ?: return this
    val reduced = LocalReducedMotion.current
    var entered by rememberSaveable { mutableStateOf(reduced) }
    if (entered) return this
    val order = remember { if (stagger.elapsedMs() > ENTRANCE_WINDOW_MS) -1 else stagger.nextOrder() }
    if (order < 0) return this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(order.coerceAtMost(MAX_STAGGER_STEPS) * STAGGER_STEP_MS)
        progress.animateTo(1f, tween(ENTRANCE_DURATION_MS, easing = EntranceEasing))
        entered = true
    }
    val risePx = with(LocalDensity.current) { ENTRANCE_RISE.toPx() }
    return graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * risePx
    }
}
