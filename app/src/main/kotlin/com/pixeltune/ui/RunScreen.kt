package com.pixeltune.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pixeltune.tune.LaunchTimes
import com.pixeltune.tune.Plan
import com.pixeltune.tune.Afterwards
import com.pixeltune.tune.Change
import com.pixeltune.tune.Estimates
import com.pixeltune.tune.ManualTip
import com.pixeltune.tune.OptimizeJob
import com.pixeltune.tune.StepKind
import kotlinx.coroutines.delay

/** Works through the chosen changes, ticking each one off once the phone confirms it. */
@Composable
fun RunContent(run: RunState, onStop: () -> Unit = {}) {
    val optimizing = run.current?.kind == StepKind.OPTIMIZE && run.optimize?.state == OptimizeJob.State.RUNNING
    val noun = run.form.noun
    Header("Tuning", run.deviceName)

    Panes(
        first = {
            MidnightCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProgressRing(run.doneCount, run.steps.size)
                    Spacer(Modifier.width(20.dp))
                    Column(Modifier.weight(1f)) {
                        val reduced = LocalReducedMotion.current
                        AnimatedContent(
                            targetState = run.current?.title,
                            transitionSpec = {
                                if (reduced) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                else (fadeIn(tween(260)) + slideInVertically(Motion.sheet(reduced)) { it / 2 }) togetherWith
                                    (fadeOut(tween(160)) + slideOutVertically(Motion.sheet(reduced)) { -it / 2 })
                            },
                            label = "currentStep"
                        ) { title ->
                            Column {
                                Text(
                                    if (title != null) "Now" else if (run.stopping) "Stopping" else "Getting ready",
                                    style = SectionLabelStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(title ?: "…", style = MaterialTheme.typography.titleLarge)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            when {
                                run.stopping && optimizing -> "Leaving it to the $noun…"
                                run.stopping -> "Stopping after this step"
                                optimizing -> "Running on the $noun"
                                run.self -> "Keep aTuneup open"
                                else -> "Keep the two ${if (run.usb) "plugged in" else "connected"}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        second = {
            MidnightCard(padding = 0.dp) {
                run.steps.forEachIndexed { i, step ->
                    if (i > 0) HairDivider(Modifier.padding(start = 64.dp, end = 20.dp))
                    StepRow(i + 1, step, run)
                }
            }
        },
        last = {
            Reveal(optimizing && !run.stopping) {
                Column {
                    OkToLeave(
                        (if (run.self) "You can close aTuneup now if you like. Optimizing carries on by itself"
                        else "You can ${if (run.usb) "unplug" else "disconnect"} now if you like. Optimizing carries on on the $noun by itself") +
                            when (run.optimize?.afterwards) {
                                Afterwards.RESTART -> ", then it restarts and turns off debugging."
                                Afterwards.TURN_OFF -> ", then it turns off debugging."
                                else -> "."
                            } + " The $noun can be used as normal meanwhile.",
                        Modifier.entrance()
                    )
                    Spacer(Modifier.height(12.dp))
                    SecondaryButton(if (run.self) "Let it finish by itself" else "Leave it to the $noun", onStop, modifier = Modifier.fillMaxWidth())
                }
            }
            Reveal(!optimizing && !run.stopping && run.current != null) {
                TextButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
                    Text("Stop after this step", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    )
}

/** The summary: what changed, what the phone is still doing, and what's left to do by hand. */
@Composable
fun DoneContent(
    run: RunState,
    tips: List<ManualTip>,
    onNext: () -> Unit = {},
    onCopyDetails: () -> Unit = {},
    onTip: ((ManualTip) -> Unit)? = null,
    reminderOn: Boolean = false,
    onReminder: ((Boolean) -> Unit)? = null
) {
    val failed = run.steps.count { it.status == StepStatus.FAILED }
    val skipped = run.steps.count { it.status == StepStatus.SKIPPED }
    val handedOff = run.steps.any { it.kind == StepKind.OPTIMIZE && it.status == StepStatus.HANDED_OFF }
    val good = failed == 0 && skipped == 0
    val noun = run.form.noun

    Panes(
        first = {
            Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                DoneBadge(if (good) Midnight.ReadyGreen else Midnight.WarningAmber, good)
                Spacer(Modifier.height(20.dp))
                Text(
                    when {
                        good && handedOff -> "Your part's done"
                        good -> "All done"
                        failed > 0 -> "Done, with a snag"
                        else -> "Stopped"
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.entrance()
                )
                Spacer(Modifier.height(4.dp))
                // Only what changed something counts: not timing, finishing up, or caches already small.
                val made = run.steps.count { it.changed }
                val checked = run.steps.count { it.status == StepStatus.DONE && it.kind in Plan.SPEED_STEPS }
                Text(
                    buildString {
                        append(
                            when {
                                made == 0 && checked > 0 -> "${run.deviceName} was already in good shape: nothing needed changing"
                                made == 0 -> "Nothing changed on ${run.deviceName}"
                                made == 1 -> "1 change made and checked on ${run.deviceName}"
                                else -> "$made changes made and checked on ${run.deviceName}"
                            }
                        )
                        run.finishedAtMs?.let { end ->
                            val secs = (end - run.startedAtMs) / 1000
                            if (secs > 0) append(", in ${Estimates.elapsed(secs)}")
                        }
                        append('.')
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.entrance().padding(horizontal = 24.dp)
                )
            }

            if (!run.connected) {
                OkToLeave(
                    (when {
                        run.self && handedOff -> "You can close aTuneup."
                        run.self -> "Wireless debugging is off."
                        run.usb -> "You can unplug the cable now."
                        else -> "The two are disconnected."
                    }) +
                        if (handedOff) " The $noun finishes optimizing by itself" + when {
                            Change.RESTART in run.chosen -> ", then restarts."
                            Change.TURN_OFF in run.chosen -> ", then turns off debugging."
                            else -> "."
                        } else "",
                    Modifier.entrance()
                )
            }

            run.speed?.let { SpeedCard(it) }
        },
        second = {
            SectionLabel("What happened")
            MidnightCard(padding = 0.dp) {
                run.steps.forEachIndexed { i, step ->
                    if (i > 0) HairDivider(Modifier.padding(start = 64.dp, end = 20.dp))
                    StepRow(i + 1, step, run)
                }
            }

            if (tips.isNotEmpty()) {
                SectionLabel("On the $noun itself")
                val canOpen = run.self || run.connected
                tips.forEach { tip ->
                    TipCard(tip, onTip?.takeIf { canOpen }?.let { { it(tip) } }, if (run.self) null else "Open on the $noun")
                }
            }

            if (run.self && onReminder != null) ReminderCard(reminderOn, onReminder)
        },
        last = {
            Spacer(Modifier.height(4.dp))
            if (failed > 0) {
                SecondaryButton("Copy details", onCopyDetails, modifier = Modifier.entrance())
            }
            Column(Modifier.entrance()) {
                PrimaryButton(
                    when {
                        run.connected -> "Disconnect"
                        run.self -> "Done"
                        else -> "Tune another device"
                    },
                    onNext,
                    big = true,
                    sub = if (run.connected) "${if (run.self || !run.usb) "Wireless" else "USB"} debugging stays on, as you chose" else null
                )
            }
        }
    )
}

/** How much faster apps open now, with each app's times. */
@Composable
fun SpeedCard(speed: LaunchTimes.Comparison) {
    val color = when (speed.verdict) {
        LaunchTimes.Verdict.FASTER -> Midnight.ReadyGreen
        LaunchTimes.Verdict.SAME -> MaterialTheme.colorScheme.onSurface
        LaunchTimes.Verdict.SLOWER -> Midnight.WarningAmber
    }
    SectionLabel("Speed")
    MidnightCard(modifier = Modifier.entrance()) {
        Text(LaunchTimes.headline(speed), style = MaterialTheme.typography.titleLarge, color = color)
        Spacer(Modifier.height(4.dp))
        Text(
            LaunchTimes.explanation(speed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))
        speed.apps.forEachIndexed { i, app ->
            if (i > 0) HairDivider(Modifier.padding(vertical = 10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(app.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(
                    "${LaunchTimes.seconds(app.beforeMs)}  →  ${LaunchTimes.seconds(app.afterMs)}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** One step: its state icon, title and the confirmation (or problem) underneath. */
@Composable
private fun StepRow(number: Int, step: RunStep, run: RunState) {
    val reduced = LocalReducedMotion.current
    val active = step.status == StepStatus.RUNNING
    val titleColor by animateColorAsState(
        when (step.status) {
            StepStatus.WAITING, StepStatus.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.onSurface
        },
        Motion.colorFade(reduced), label = "stepTitle"
    )
    val rowTint by animateColorAsState(
        if (active) Color.White.copy(alpha = 0.035f) else Color.Transparent,
        Motion.colorFade(reduced), label = "stepRow"
    )
    Row(
        Modifier.fillMaxWidth().background(rowTint).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.Top
    ) {
        Crossfade(step.status, animationSpec = tween(if (reduced) 0 else 240), label = "stepIcon") { status ->
            StepIcon(number, status)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).padding(top = 3.dp)) {
            Text(step.title, style = MaterialTheme.typography.titleMedium, color = titleColor)
            if (active && step.kind == StepKind.OPTIMIZE) {
                OptimizeProgress(run)
            }
            Reveal(step.detail != null) {
                Text(
                    step.detail.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = when (step.status) {
                        StepStatus.FAILED -> Midnight.ErrorRed
                        StepStatus.DONE, StepStatus.HANDED_OFF -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    },
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun StepIcon(number: Int, status: StepStatus) {
    val box = Modifier.size(28.dp)
    when (status) {
        StepStatus.WAITING -> Box(
            box.border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center
        ) { Text("$number", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        StepStatus.RUNNING -> Spinner(MaterialTheme.colorScheme.primary, box.padding(1.dp))
        StepStatus.DONE -> Box(box.popIn().background(Midnight.ReadyGreen.copy(alpha = 0.16f), CircleShape)) {
            DrawnCheck(Midnight.ReadyGreen, Modifier.size(28.dp))
        }
        StepStatus.HANDED_OFF -> Box(box.background(Midnight.ReadyGreen.copy(alpha = 0.10f), CircleShape), contentAlignment = Alignment.Center) {
            Breathing(Midnight.ReadyGreen)
        }
        StepStatus.FAILED -> Box(box.popIn().background(Midnight.ErrorRed.copy(alpha = 0.16f), CircleShape)) {
            DrawnCross(Midnight.ErrorRed, Modifier.size(28.dp))
        }
        StepStatus.SKIPPED -> Box(box.border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 10.dp, height = 2.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(1.dp)))
        }
    }
}

/** A slow green pulse: still going, on the phone. */
@Composable
private fun Breathing(color: Color) {
    val reduced = LocalReducedMotion.current
    val a = if (reduced) 1f else {
        val t = rememberInfiniteTransition(label = "breathe")
        val v by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(1300, easing = EntranceEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "alpha")
        v
    }
    Box(Modifier.size(10.dp).graphicsLayer { alpha = a }.background(color, CircleShape))
}

/** Time so far and a bar that creeps towards the usual finishing time. */
@Composable
private fun OptimizeProgress(run: RunState) {
    val job = run.optimize ?: return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(job) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    val elapsed = job.elapsedSeconds(now)
    val estimate = run.estimate
    Text(
        "${Estimates.elapsed(elapsed)} so far" + (estimate?.let { " · ${it.basis}" } ?: ""),
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 3.dp)
    )
    if (estimate != null) {
        val reduced = LocalReducedMotion.current
        val target = (elapsed / (estimate.high * 60f)).coerceIn(0.03f, 0.95f)
        val fraction by animateFloatAsState(target, Motion.standard(reduced), label = "optimizeBar")
        val shimmer = if (reduced) 0f else {
            val t = rememberInfiniteTransition(label = "shimmer")
            val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "x")
            v
        }
        val track = MaterialTheme.colorScheme.surfaceContainerHighest
        Canvas(Modifier.fillMaxWidth().padding(top = 10.dp).height(6.dp)) {
            val r = size.height / 2
            drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
            val w = size.width * fraction
            drawRoundRect(
                Brush.horizontalGradient(
                    listOf(Midnight.ReadyGreen, lerp(Midnight.ReadyGreen, Color.White, 0.45f), Midnight.ReadyGreen),
                    startX = w * (shimmer * 2 - 1), endX = w * (shimmer * 2)
                ),
                size = Size(w, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(r)
            )
        }
        Text(
            Estimates.remaining(estimate, elapsed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

/** Overall progress: a ring that sweeps on as each step is confirmed. */
@Composable
private fun ProgressRing(done: Int, total: Int) {
    val reduced = LocalReducedMotion.current
    val fraction by animateFloatAsState(if (total == 0) 0f else done.toFloat() / total, Motion.sheet(reduced), label = "runRing")
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(84.dp)) {
            val s = 7.dp.toPx()
            val topLeft = Offset(s / 2, s / 2)
            val arc = Size(size.width - s, size.height - s)
            drawArc(track, -90f, 360f, false, topLeft, arc, style = Stroke(s, cap = StrokeCap.Round))
            if (fraction > 0.001f) {
                drawArc(Midnight.ReadyGreen.copy(alpha = 0.16f), -90f, 360f * fraction, false, topLeft, arc, style = Stroke(s * 1.9f, cap = StrokeCap.Round))
                drawArc(
                    Brush.linearGradient(listOf(lerp(Midnight.ReadyGreen, Color.White, 0.35f), Midnight.ReadyGreen)),
                    -90f, 360f * fraction, false, topLeft, arc, style = Stroke(s, cap = StrokeCap.Round)
                )
            }
        }
        Text(
            "$done/$total",
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold)
        )
    }
}

/** The big tick (or exclamation) at the top of the summary, ringed and softly glowing. */
@Composable
private fun DoneBadge(color: Color, good: Boolean) {
    val reduced = LocalReducedMotion.current
    val ring = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { ring.animateTo(1f, Motion.fill(reduced)) }
    val glow = if (reduced) 0.5f else {
        val t = rememberInfiniteTransition(label = "badgeGlow")
        val v by t.animateFloat(0.35f, 0.7f, infiniteRepeatable(tween(2200, easing = EntranceEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "glow")
        v
    }
    Box(Modifier.size(112.dp).popIn(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(112.dp)) {
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.22f * glow), Color.Transparent)), radius = size.minDimension / 2)
            val s = 5.dp.toPx()
            val inset = 14.dp.toPx()
            val topLeft = Offset(inset, inset)
            val arc = Size(size.width - inset * 2, size.height - inset * 2)
            drawArc(color.copy(alpha = 0.18f), -90f, 360f, false, topLeft, arc, style = Stroke(s))
            drawArc(color, -90f, 360f * ring.value, false, topLeft, arc, style = Stroke(s, cap = StrokeCap.Round))
        }
        if (good) {
            DrawnCheck(color, Modifier.size(64.dp), strokeWidth = 5.dp, delayMs = if (reduced) 0 else 500)
        } else {
            Text("!", style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black), color = color)
        }
    }
}
