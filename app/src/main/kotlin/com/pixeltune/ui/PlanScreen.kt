package com.pixeltune.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.pixeltune.tune.Brand
import com.pixeltune.tune.Change
import com.pixeltune.tune.Option
import com.pixeltune.tune.OptimizeJob
import com.pixeltune.tune.History
import com.pixeltune.tune.ManualTip
import com.pixeltune.tune.Plan
import com.pixeltune.tune.Snapshot

private val ChoiceSaver = Saver<Set<Change>, ArrayList<String>>(
    save = { ArrayList(it.map(Change::name)) },
    restore = { saved -> saved.mapNotNull { name -> Change.entries.firstOrNull { it.name == name } }.toSet() }
)

/**
 * The phone's health at a glance, how it works in three lines, one switch per change and a
 * Start button. The recommended changes start switched on.
 */
@Composable
fun PlanContent(
    state: UiState,
    snapshot: Snapshot,
    onStart: (Set<Change>) -> Unit = {},
    onDisconnect: () -> Unit = {},
    onUndo: () -> Unit = {},
    initialChoice: Set<Change>? = null,
    onTip: ((ManualTip) -> Unit)? = null
) {
    val usb = state.link == Link.USB
    val self = state.link == Link.SELF
    val idle = state.busy == null
    val d = snapshot.device
    val noun = d.form.noun
    val lastOptimize = remember(state.history, d) { History.lastOptimizeSeconds(state.history, History.keyFor(d)) }
    val baseOptions = remember(snapshot, usb, self, lastOptimize) { Plan.options(snapshot, usb, self, lastOptimize) }
    var chosen by rememberSaveable(d.serial, stateSaver = ChoiceSaver) {
        mutableStateOf(initialChoice ?: Plan.defaults(baseOptions))
    }
    val options = Plan.lockIfRestarting(baseOptions, chosen)
    val effective = chosen + (if (Change.RESTART in chosen) setOf(Change.TURN_OFF) else emptySet())

    Header(
        if (self) "${d.displayName} (this $noun)" else d.displayName,
        Brand.androidName(d.sdk, d.android) + if (d.securityPatch.isNotEmpty()) " · update ${Format.patch(d.securityPatch)}" else "",
        trailing = { TextButton(onClick = onDisconnect, enabled = idle) { Text("Disconnect") } }
    )
    Row(Modifier.entrance().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusLine(
            Level.GOOD,
            when {
                self -> "Connected to itself over wireless debugging"
                usb -> "Connected by USB cable"
                else -> "Connected over Wi-Fi"
            },
            pulse = true
        )
    }

    Panes(
        first = {
            SectionLabel("Health check")
            HealthCard(snapshot)

            SectionLabel("How it works")
            MidnightCard {
                val optimizing = Change.OPTIMIZE in effective
                val minutes = Plan.attendedMinutes(effective)
                HowStep(1, "Pick what to change. The recommended changes are already on.")
                HowStep(2, "Tap Start. Each change runs in turn, and is checked on the $noun before the next one starts.")
                val forAbout = "for about $minutes minute${if (minutes > 1) "s" else ""}."
                HowStep(
                    3,
                    if (self) "Keep aTuneup open $forAbout" +
                        (if (optimizing) " Optimizing then carries on by itself, and it tells you when you can close the app." else "")
                    else "Keep the two ${if (usb) "plugged together" else "connected"} $forAbout" +
                        if (optimizing) " Optimizing then carries on by itself, and it tells you when you can unplug." else "",
                    last = true
                )
            }
        },
        second = {
            SectionLabel("Changes")
            MidnightCard(padding = 0.dp) {
                options.forEachIndexed { i, option ->
                    if (i > 0) HairDivider(Modifier.padding(horizontal = 20.dp))
                    val on = option.change in effective
                    OptionRow(
                        option = option,
                        on = on,
                        enabled = idle && option.lockedOn == null,
                        noun = noun,
                        running = option.change == Change.OPTIMIZE && snapshot.optimize?.state == OptimizeJob.State.RUNNING,
                        onToggle = { chosen = if (it) chosen + option.change else chosen - option.change }
                    )
                }
            }

            val tips = Plan.tips(snapshot)
            if (tips.isNotEmpty()) {
                SectionLabel("Good to know")
                tips.forEach { tip ->
                    TipCard(tip, onTip?.let { { it(tip) } }, if (self) null else "Open on the $noun")
                }
            }

            Spacer(Modifier.height(4.dp))
            val count = Plan.steps(effective).size
            Column(Modifier.entrance()) {
                PrimaryButton(
                    "Start",
                    { onStart(effective) },
                    enabled = idle && count > 0,
                    big = true,
                    sub = if (count == 0) "Switch something on first" else "$count step${if (count > 1) "s" else ""} · runs by itself"
                )
            }
            if (state.canRestoreOriginals) {
                TextButton(onClick = onUndo, enabled = idle, modifier = Modifier.fillMaxWidth()) {
                    Text("Undo animation and refresh-rate changes", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    )
}

@Composable
private fun HowStep(number: Int, text: String, last: Boolean = false) {
    Row(Modifier.padding(bottom = if (last) 0.dp else 12.dp)) {
        StepNumber(number)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
    }
}

/** A change with its switch. The whole row toggles, with a haptic tick. */
@Composable
private fun OptionRow(option: Option, on: Boolean, enabled: Boolean, noun: String, running: Boolean, onToggle: (Boolean) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val toggle = { value: Boolean ->
        haptic.performHapticFeedback(if (value) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        onToggle(value)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = toggle)
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .animateContentSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(option.title, style = MaterialTheme.typography.titleMedium)
                if (option.alreadyDone) Pill("Already done", Level.GOOD)
                if (running) Pill("Running now", Level.GOOD)
            }
            Spacer(Modifier.height(3.dp))
            Text(
                option.lockedOn ?: if (running) "Running on the $noun from before. Start picks it up where it is." else option.body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Text(option.timing, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f))
        }
        Spacer(Modifier.width(14.dp))
        Switch(
            checked = on,
            onCheckedChange = null,
            enabled = enabled || option.lockedOn != null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Midnight.ReadyGreen,
                checkedThumbColor = Color.White,
                disabledCheckedTrackColor = Midnight.ReadyGreen.copy(alpha = 0.45f),
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline
            )
        )
    }
}

/** Three rings (space, battery, memory) and a line each for heat, restart and system age. */
@Composable
private fun HealthCard(snapshot: Snapshot) {
    val h = snapshot.health
    val d = snapshot.device
    MidnightCard {
        val free = h.storageFreeFraction
        val storageLevel = when {
            h.storageTotalKb == 0L -> Level.NEUTRAL
            free < 0.10f -> Level.BAD
            free < 0.20f -> Level.WARN
            else -> Level.GOOD
        }
        val battery = h.batteryLevel
        val worn = h.batteryCapacityPercent?.let { it < 80 } == true
        val batteryLevel = when {
            h.batteryHealth != null && h.batteryHealth != "Good" -> Level.BAD
            worn -> Level.BAD
            battery != null && battery < 20 -> Level.WARN
            else -> Level.GOOD
        }
        val mem = if (h.memTotalKb > 0) h.memAvailableKb.toFloat() / h.memTotalKb else null
        val memLevel = if (mem != null && mem < 0.12f) Level.WARN else Level.GOOD
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RingGauge(
                if (h.storageTotalKb > 0) free else null, levelColor(storageLevel), "Space free",
                if (h.storageTotalKb > 0) "${Format.size(h.storageFreeKb)} of ${Format.size(h.storageTotalKb)}" else "Unknown",
                Modifier.weight(1f)
            )
            RingGauge(
                battery?.let { it / 100f }, levelColor(batteryLevel), "Battery",
                h.batteryHealth?.let { "Health: ${it.lowercase()}" } ?: "Charge",
                Modifier.weight(1f)
            )
            RingGauge(
                mem, levelColor(memLevel), "Memory free",
                if (h.memTotalKb > 0) "${Format.size(h.memAvailableKb)} of ${Format.size(h.memTotalKb)}" else "Unknown",
                Modifier.weight(1f)
            )
        }
        if (storageLevel == Level.BAD) {
            Spacer(Modifier.height(14.dp))
            Hint("Nearly full ${d.form.noun}s slow down. Clearing caches helps; old videos and unused apps free the most.")
        }
        HairDivider(Modifier.padding(vertical = 16.dp))

        if (h.thermalStatus != null || h.skinTempC != null) {
            val heat = when (h.thermalStatus) {
                null, 0 -> Level.GOOD
                1 -> Level.WARN
                else -> Level.BAD
            }
            HealthLine(heat, "Temperature", Format.thermal(h.thermalStatus) + (h.skinTempC?.let { " · ${"%.0f".format(it)}°C" } ?: ""))
            if ((h.thermalStatus ?: 0) >= 2) Hint("Hot ${d.form.noun}s slow themselves down. Let it cool before judging the speed.")
        }
        val hz = snapshot.settings.maxRefreshRate
        HealthLine(
            Level.GOOD, "Screen",
            if (hz > 60.5f) "Up to ${hz.toInt()} Hz" + if (snapshot.settings.alwaysMaxRefresh) ", always" else ""
            else "60 Hz"
        )
        if (h.batteryCapacityPercent != null || h.batteryCycles != null) {
            HealthLine(
                when {
                    worn -> Level.BAD
                    (h.batteryCapacityPercent ?: 100) < 90 -> Level.WARN
                    else -> Level.GOOD
                },
                "Battery wear",
                listOfNotNull(
                    h.batteryCapacityPercent?.let { "holds $it% of new" },
                    h.batteryCycles?.let { if (it == 1) "1 charge" else "$it charges" }
                ).joinToString(" · ").replaceFirstChar { it.uppercase() }
            )
        }
        val longUp = h.uptimeSeconds > Plan.LONG_UPTIME_SECONDS
        HealthLine(if (longUp) Level.WARN else Level.GOOD, "Last restart", "${Format.duration(h.uptimeSeconds)} ago")
        if (d.buildDateUtc > 0) {
            val ageDays = (System.currentTimeMillis() / 1000 - d.buildDateUtc) / 86_400
            HealthLine(if (ageDays < 45) Level.WARN else Level.GOOD, "System update", Format.date(d.buildDateUtc))
            if (ageDays < 45) Hint("Recent: apps run slower until they're optimized again.")
        }
        if (batteryLevel == Level.BAD) Hint("The battery is worn. A new one is the biggest speed-up for a ${d.form.noun} this age.")
    }
}

@Composable
private fun HealthLine(level: Level, label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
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
        modifier = Modifier.padding(start = 20.dp, bottom = 4.dp).fillMaxWidth()
    )
}
