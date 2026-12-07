package com.pixeltune.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import com.pixeltune.tune.Afterwards
import com.pixeltune.tune.Brand
import com.pixeltune.tune.Capabilities
import com.pixeltune.tune.Support
import com.pixeltune.tune.Estimates
import com.pixeltune.tune.OptimizeJob
import com.pixeltune.tune.Snapshot
import kotlinx.coroutines.delay

data class DashboardActions(
    val refresh: () -> Unit = {},
    val disconnect: () -> Unit = {},
    val setAnimations: (Float) -> Unit = {},
    val setAlwaysMaxRefresh: (Boolean) -> Unit = {},
    val compileApps: () -> Unit = {},
    val clearCaches: () -> Unit = {},
    val restoreOriginals: () -> Unit = {},
    val restart: () -> Unit = {},
    val finish: () -> Unit = {},
    val finishWhenDone: (restart: Boolean) -> Unit = {}
)

@Composable
fun DashboardContent(state: UiState, snapshot: Snapshot, actions: DashboardActions) {
    val idle = state.busy == null
    val usb = state.link == Link.USB
    val d = snapshot.device
    val h = snapshot.health
    val t = snapshot.settings
    var confirmRestart by rememberSaveable { mutableStateOf(false) }
    val estimate = AppViewModel.estimateFor(snapshot)
    val job = snapshot.optimize
    val optimizing = job?.state == OptimizeJob.State.RUNNING
    val animSupport = Capabilities.animations(snapshot)
    val refreshSupport = Capabilities.refreshRate(snapshot)
    val optimizeSupport = Capabilities.optimize(snapshot)

    // Ticks once a second while optimizing, so elapsed time moves without asking the phone.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (optimizing) {
        LaunchedEffect(job) {
            while (true) { nowMs = System.currentTimeMillis(); delay(1_000) }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Header(
                d.displayName,
                Brand.androidName(d.sdk, d.android) +
                    if (d.securityPatch.isNotEmpty()) " · update ${Format.patch(d.securityPatch)}" else ""
            )
        }
        IconButton(onClick = actions.refresh, enabled = idle) { Icon(Icons.Outlined.Refresh, "Check again") }
    }
    Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusLine(Level.GOOD, if (usb) "Connected by USB cable" else "Connected over Wi-Fi")
        Spacer(Modifier.weight(1f))
        TextButton(onClick = actions.disconnect, enabled = idle) { Text("Disconnect") }
    }

    // ---- Plan ----
    SectionLabel("What to do")
    PlanCard(state, snapshot, estimate)

    // ---- Health ----
    SectionLabel("Health check")
    MidnightCard {
        val freeFraction = h.storageFreeFraction
        val storageLevel = when {
            h.storageTotalKb == 0L -> Level.NEUTRAL
            freeFraction < 0.10f -> Level.BAD
            freeFraction < 0.20f -> Level.WARN
            else -> Level.GOOD
        }
        HealthRow("Storage", "${Format.size(h.storageFreeKb)} free of ${Format.size(h.storageTotalKb)}", storageLevel)
        UsageBar(1f - freeFraction, levelColor(storageLevel))
        if (storageLevel == Level.BAD || storageLevel == Level.WARN) {
            Hint("A nearly full phone slows down. Clear app caches below, or delete old videos and apps nobody uses.")
        }
        RowDivider()

        if (h.thermalStatus != null || h.skinTempC != null) {
        val thermalLevel = when (h.thermalStatus) {
            null, 0 -> Level.GOOD
            1 -> Level.WARN
            else -> Level.BAD
        }
        HealthRow(
            "Temperature",
            Format.thermal(h.thermalStatus) + (h.skinTempC?.let { " · ${"%.0f".format(it)}°C" } ?: ""),
            thermalLevel
        )
        if ((h.thermalStatus ?: 0) >= 2) {
            Hint("Phones slow themselves down when hot. Take the case off, stop charging, and let it cool before judging the speed.")
        }
        RowDivider()
        }

        val batteryLevel = when (h.batteryHealth) {
            "Good", null -> Level.GOOD
            else -> Level.BAD
        }
        HealthRow(
            "Battery",
            listOfNotNull(
                h.batteryLevel?.let { "$it%" },
                h.batteryHealth?.let { "health $it".lowercase().replaceFirstChar(Char::uppercase) },
                h.batteryCycles?.let { "$it cycles" },
                h.batteryTempC?.let { "${"%.0f".format(it)}°C" }
            ).joinToString(" · "),
            batteryLevel
        )
        RowDivider()

        val upLevel = if (h.uptimeSeconds > 7 * 86_400) Level.WARN else Level.GOOD
        HealthRow("Last restart", "${Format.duration(h.uptimeSeconds)} ago", upLevel)
        if (upLevel == Level.WARN) Hint("It hasn't restarted in over a week. A restart at the end clears out slow background apps.")
        RowDivider()

        val memLevel = if (h.memTotalKb > 0 && h.memAvailableKb.toFloat() / h.memTotalKb < 0.12f) Level.WARN else Level.GOOD
        HealthRow("Memory", "${Format.size(h.memAvailableKb)} free of ${Format.size(h.memTotalKb)}", memLevel)

        if (d.buildDateUtc > 0) {
            RowDivider()
            val ageDays = (System.currentTimeMillis() / 1000 - d.buildDateUtc) / 86_400
            HealthRow("System build", Format.date(d.buildDateUtc), if (ageDays < 45) Level.WARN else Level.GOOD)
            if (ageDays < 45 && optimizeSupport == Support.Available) {
                Hint("A recent system update: apps run slower until they're optimized again. Run \"Optimize apps\" below.")
            }
        }
    }

    // ---- Fixes ----
    SectionLabel("Speed fixes")

    if (animSupport is Support.Unavailable) {
        UnavailableCard("Faster animations", animSupport.why)
    } else FixCard(
        title = "Faster animations",
        body = "Makes opening apps and switching screens feel quicker. The change people notice most.",
        timing = "Instant"
    ) {
        val current = t.animationScale
        val options = listOf(1f to "Normal", 0.5f to "Fast", 0f to "Off")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, (scale, label) ->
                SegmentedButton(
                    selected = current == scale,
                    onClick = { actions.setAnimations(scale) },
                    enabled = idle,
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    colors = midnightSegmentColors(),
                    icon = {}
                ) { Text(label, style = MaterialTheme.typography.labelLarge) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (current == null) "Now: mixed speeds" else "Now: ${scaleName(current)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    when (refreshSupport) {
        Support.Available -> FixCard(
            title = "Always ${t.maxRefreshRate.toInt()} Hz",
            body = "Stops the screen dropping to 60 Hz, which can make scrolling stutter. Uses a little more battery.",
            timing = "Instant",
            trailing = {
                Switch(checked = t.alwaysMaxRefresh, onCheckedChange = actions.setAlwaysMaxRefresh, enabled = idle)
            }
        )
        is Support.OnThePhone -> FixCard(
            title = "Smoother screen (${t.maxRefreshRate.toInt()} Hz)",
            body = "This phone keeps its own refresh-rate setting, so set it there: ${refreshSupport.steps}. " +
                "Makes scrolling smoother, for a little more battery.",
            timing = "About 20 seconds, on the phone itself"
        )
        else -> Unit
    }

    FixCard(
        title = "Clear app caches",
        body = "Frees storage space. Apps rebuild what they need, and nobody gets logged out.",
        timing = "Under a minute · stay connected"
    ) {
        SecondaryButton("Clear caches", actions.clearCaches, enabled = idle)
    }

    when (optimizeSupport) {
        Support.Available -> OptimizeCard(job, estimate, snapshot.apps.user, nowMs, idle, usb, actions.compileApps)
        is Support.NotNeeded -> UnavailableCard("Optimize apps", optimizeSupport.why, notNeeded = true)
        is Support.Unavailable -> UnavailableCard("Optimize apps", optimizeSupport.why)
        is Support.OnThePhone -> Unit
    }

    FixCard(
        title = "Restart the phone",
        body = "Optional, and best done last. Clears out apps stuck in the background. It also turns debugging " +
            "off and disconnects you, so you're finished once you tap it.",
        timing = "About a minute on the phone · disconnects you"
    ) {
        SecondaryButton("Restart", { confirmRestart = true }, enabled = idle)
    }

    if (state.canRestoreOriginals) {
        FixCard(
            title = "Put everything back",
            body = "Returns animations and refresh rate to how they were before Pixel Tune changed them.",
            timing = "Instant"
        ) {
            SecondaryButton("Put back", actions.restoreOriginals, enabled = idle)
        }
    }

    SectionLabel("When you're done")
    FinishCard(optimizing, job, h.uptimeSeconds, idle, usb, actions)

    if (state.log.isNotEmpty()) LogCard(state.log)

    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Restart the phone?") },
            text = {
                Text(
                    if (optimizing) "Optimizing is still running, and restarting now stops it partway. To restart " +
                        "once it's done instead, use \"Restart when it's done\" under Finish."
                    else "It restarts straight away (about a minute) and you'll be disconnected. The changes stay."
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmRestart = false; actions.restart() }) {
                    Text(if (optimizing) "Restart anyway" else "Restart")
                }
            },
            dismissButton = { TextButton(onClick = { confirmRestart = false }) { Text("Cancel") } }
        )
    }
}

/** The recommended order, ticking off what's done, with how long each step takes. */
@Composable
private fun PlanCard(state: UiState, snapshot: Snapshot, estimate: Estimates.Minutes) {
    val t = snapshot.settings
    val job = snapshot.optimize
    data class Step(val title: String, val time: String, val done: Boolean, val active: Boolean = false)
    val steps = buildList {
        if (Capabilities.animations(snapshot) == Support.Available) {
            add(Step("Faster animations: tap Fast", "instant", (t.animationScale ?: 1f) <= 0.5f))
        }
        when (Capabilities.refreshRate(snapshot)) {
            Support.Available -> add(Step("Turn on Always ${t.maxRefreshRate.toInt()} Hz", "instant", t.alwaysMaxRefresh))
            is Support.OnThePhone -> add(Step("Set the screen to ${t.maxRefreshRate.toInt()} Hz in its settings", "about 20 seconds", false))
            else -> Unit
        }
        add(Step("Clear app caches", "under a minute", state.cachesCleared))
        if (Capabilities.optimize(snapshot) == Support.Available) add(
            Step(
                "Optimize apps",
                when (job?.state) {
                    OptimizeJob.State.RUNNING -> "running on the phone"
                    OptimizeJob.State.FINISHED -> "done"
                    else -> "${estimate.text}, runs on the phone"
                },
                job?.state == OptimizeJob.State.FINISHED,
                active = job?.state == OptimizeJob.State.RUNNING
            )
        )
        add(Step("Finish", "instant, turns off debugging" + if (state.link == Link.USB) ", then unplug" else "", false))
    }
    MidnightCard {
        Text(
            if (Capabilities.optimize(snapshot) == Support.Available) {
                "Work down this list. Your part takes about 2 minutes. Optimizing then runs on the phone by itself " +
                    "for ${estimate.text}, and you don't need to stay " +
                    (if (state.link == Link.USB) "plugged in" else "connected") + " for it."
            } else "Work down this list. It takes about 2 minutes.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            steps.forEachIndexed { i, step ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                        when {
                            step.done -> Icon(Icons.Outlined.CheckCircle, "Done", Modifier.size(20.dp), tint = Midnight.ReadyGreen)
                            step.active -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Midnight.ReadyGreen)
                            else -> Text(
                                "${i + 1}",
                                style = TextStyle(fontFamily = BrandMono, fontSize = 13.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            step.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (step.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                        )
                        Text(step.time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            if (snapshot.optimize?.state == OptimizeJob.State.RUNNING) {
                "Restarting is optional. If you want it, pick \"Restart when it's done\" under Finish."
            } else "Restarting is optional. If you want it, tap Restart the phone as the very last step: it finishes up too.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun OptimizeCard(
    job: OptimizeJob?,
    estimate: Estimates.Minutes,
    userApps: Int,
    nowMs: Long,
    idle: Boolean,
    usb: Boolean,
    start: () -> Unit
) {
    val body = "Does the app optimization Android normally saves for overnight charging, so apps open and " +
        "scroll faster. Helps most after a system update. If it ran recently, it finishes in a minute or two."
    val appsNote = if (userApps > 0) "$userApps apps" else null
    when (job?.state) {
        OptimizeJob.State.RUNNING -> FixCard(
            title = "Optimize apps",
            body = body,
            timing = listOfNotNull(estimate.text, appsNote).joinToString(" · ")
        ) {
            val elapsed = job.elapsedSeconds(nowMs)
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Midnight.ReadyGreen)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Running on the phone · ${Estimates.elapsed(elapsed)} so far",
                    style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum")
                )
            }
            Text(
                Estimates.remaining(estimate, elapsed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 26.dp, top = 2.dp)
            )
            Spacer(Modifier.height(14.dp))
            OkToLeave(
                (if (usb) "You can unplug the cable now. " else "You can disconnect now. ") +
                    "The work is happening on the phone and doesn't need your phone. " +
                    "The phone can be used as normal meanwhile, but shouldn't restart until it's done."
            )
            if (job.afterwards != Afterwards.NOTHING) {
                Spacer(Modifier.height(8.dp))
                Text(
                    if (job.afterwards == Afterwards.RESTART) "When it's done, the phone restarts by itself."
                    else "When it's done, the phone turns off debugging by itself.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        OptimizeJob.State.FINISHED -> FixCard(
            title = "Optimize apps",
            body = body,
            timing = listOfNotNull(estimate.text, appsNote).joinToString(" · ")
        ) {
            StatusLine(
                if (job.exitCode == 0 || job.exitCode == null) Level.GOOD else Level.WARN,
                "Done on the phone · took ${Estimates.elapsed(job.elapsedSeconds(nowMs))}"
            )
            Spacer(Modifier.height(14.dp))
            SecondaryButton("Run again", start, enabled = idle)
        }
        else -> FixCard(
            title = "Optimize apps",
            body = body,
            timing = listOfNotNull(estimate.text, appsNote).joinToString(" · ") + " · runs on the phone"
        ) {
            if (job?.state == OptimizeJob.State.CUT_OFF) {
                StatusLine(Level.WARN, "The last run stopped before finishing. Run it again.")
                Spacer(Modifier.height(10.dp))
            }
            Text(
                "Stay connected for the few seconds it takes to start. Once it says it's running on the phone, " +
                    (if (usb) "you can unplug." else "you can disconnect."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Start optimizing", start, enabled = idle)
        }
    }
}

@Composable
private fun FinishCard(optimizing: Boolean, job: OptimizeJob?, uptimeSeconds: Long, idle: Boolean, usb: Boolean, actions: DashboardActions) {
    MidnightCard {
        Text("Finish", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(2.dp))
        if (optimizing) {
            var restart by rememberSaveable { mutableStateOf(uptimeSeconds > 7 * 86_400) }
            Text(
                "Optimizing is still running, so the phone can finish up by itself: when it's done, it " +
                    (if (restart) "restarts and turns off debugging." else "turns off debugging.") +
                    (if (usb) " You can unplug straight away and put your phone down." else " You disconnect straight away and can put your phone down."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Restart when it's done", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (uptimeSeconds > 7 * 86_400) "Recommended: it's been ${Format.duration(uptimeSeconds)} since the last restart"
                        else "Optional",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = restart, onCheckedChange = { restart = it }, enabled = idle)
            }
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Finish when it's done", { actions.finishWhenDone(restart) }, enabled = idle)
            Spacer(Modifier.height(8.dp))
            Timing(if (usb) "A few seconds · then unplug" else "A few seconds · then you're free to go")
        } else {
            Text(
                "Turns off debugging on the phone" + (if (usb) ". Then you can unplug." else " and disconnects.") + " The changes stay." +
                    if (job?.state == OptimizeJob.State.FINISHED || job == null) "" else
                        " Start optimizing first if you haven't: you can still leave straight after.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Finish and turn off", actions.finish, enabled = idle)
            Spacer(Modifier.height(8.dp))
            Timing("Instant")
        }
    }
}

/** A fix this phone doesn't need or can't do, with why, so nothing silently goes missing. */
@Composable
private fun UnavailableCard(title: String, why: String, notNeeded: Boolean = false) {
    MidnightCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Pill(if (notNeeded) "Not needed" else "Not available", if (notNeeded) Level.GOOD else Level.NEUTRAL)
        }
        Spacer(Modifier.height(6.dp))
        Text(why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A green note that it's safe to walk away. */
@Composable
private fun OkToLeave(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Midnight.ReadyGreen.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp), tint = Midnight.ReadyGreen)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Timing(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Schedule, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun scaleName(scale: Float) = when (scale) {
    1f -> "normal speed"
    0.5f -> "fast (0.5×)"
    0f -> "off"
    else -> "${scale}×"
}

@Composable
private fun midnightSegmentColors() = SegmentedButtonDefaults.colors(
    activeContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    activeContentColor = MaterialTheme.colorScheme.onSurface,
    activeBorderColor = MaterialTheme.colorScheme.outline,
    inactiveContainerColor = Color.Transparent,
    inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    inactiveBorderColor = MaterialTheme.colorScheme.outline
)

@Composable
private fun FixCard(
    title: String,
    body: String,
    timing: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null
) {
    MidnightCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            trailing?.invoke()
        }
        Spacer(Modifier.height(2.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (timing != null) {
            Spacer(Modifier.height(8.dp))
            Timing(timing)
        }
        if (content != null) {
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun HealthRow(label: String, value: String, level: Level) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(level, 8)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = Midnight.WarningAmber,
        modifier = Modifier.padding(start = 20.dp, top = 6.dp)
    )
}

@Composable
private fun RowDivider() = HairDivider(Modifier.padding(vertical = 12.dp))

@Composable
private fun UsageBar(fraction: Float, color: Color) {
    Box(
        Modifier
            .padding(start = 20.dp, top = 10.dp)
            .fillMaxWidth()
            .height(6.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(3.dp))
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                .height(6.dp)
                .background(color, RoundedCornerShape(3.dp))
        )
    }
}

@Composable
private fun LogCard(log: List<String>) {
    var open by rememberSaveable { mutableStateOf(false) }
    MidnightCard {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text("What Pixel Tune ran", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
        }
        if (open) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                log.takeLast(30).forEach {
                    Text(
                        it,
                        style = TextStyle(fontFamily = BrandMono, fontSize = 11.sp, lineHeight = 15.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
