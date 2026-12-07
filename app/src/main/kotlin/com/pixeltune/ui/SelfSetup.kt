package com.pixeltune.ui

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixeltune.tune.Brand
import kotlinx.coroutines.delay

/** "Another phone | This phone", with the highlight sliding between them. */
@Composable
fun TargetSwitch(target: Target, onChange: (Target) -> Unit) {
    val reduced = LocalReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val options = listOf(Target.OTHER to "Another phone", Target.SELF to "This phone")
    BoxWithConstraints(
        Modifier
            .entrance()
            .fillMaxWidth()
            .height(48.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(999.dp))
            .padding(4.dp)
    ) {
        val half = maxWidth / 2
        val x by animateDpAsState(if (target == Target.SELF) half else 0.dp, Motion.standard(reduced), label = "targetPill")
        Box(
            Modifier
                .offset(x = x)
                .width(half)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(999.dp))
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEach { (value, label) ->
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(selected = target == value, role = Role.Tab) {
                            if (target != value) {
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                onChange(value)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (target == value) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** The phone's own settings that the checklist ticks off, read again every second. */
private data class LocalChecks(val developerOptions: Boolean, val wifi: Boolean)

private fun readChecks(context: Context): LocalChecks {
    val dev = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
    }.getOrDefault(false)
    val wifi = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)
    return LocalChecks(dev, wifi)
}

/**
 * Tuning this phone itself: it connects to its own Wireless debugging, so it can change the same
 * settings a computer could. A checklist ticks itself off as each part is done.
 */
@Composable
fun SelfCard(
    state: UiState,
    onStartPairing: () -> Unit,
    onPairHere: (String) -> Unit,
    onConnect: () -> Unit,
    preview: Boolean = false
) {
    val context = LocalContext.current
    val idle = state.busy == null
    val brand = Brand.detect(Build.MANUFACTURER, Build.BRAND)
    val checks by produceState(if (preview) LocalChecks(true, true) else readChecks(context)) {
        if (preview) return@produceState
        while (true) {
            value = readChecks(context)
            delay(1_000)
        }
    }
    val wireless = state.self != SelfStatus.OFF
    val paired = state.selfPaired

    MidnightCard {
        Text("Tune this phone", style = MaterialTheme.typography.titleMedium)
        Text(
            "It uses Android's own Wireless debugging, on this phone. About 2 minutes the first time; after that, " +
                "just turn on Wireless debugging.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (level, title, sub) = when {
                state.self == SelfStatus.PAIRING -> Triple(Level.WARN, "Pairing code on screen", "Type it into aTuneup's notification, or below.")
                wireless && paired -> Triple(Level.GOOD, "Ready", if (idle) "Connecting by itself. If not, tap Connect." else "Connecting…")
                wireless -> Triple(Level.WARN, "Wireless debugging is on", "Now pair it with aTuneup: step 4.")
                else -> Triple(Level.NEUTRAL, "Wireless debugging is off", "Work down the list below.")
            }
            Dot(level, 10, pulse = level != Level.GOOD || !idle)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Reveal(wireless && paired && state.phase == Phase.SETUP) {
            Column {
                Spacer(Modifier.height(16.dp))
                PrimaryButton("Connect", onConnect, enabled = idle, big = true)
            }
        }

        HairDivider(Modifier.padding(vertical = 18.dp))
        Check(1, checks.developerOptions, "Developer options on", brand.buildNumberSteps + ", until it says you're a developer.") {
            SecondaryButton("Open About phone", { open(context, Settings.ACTION_DEVICE_INFO_SETTINGS) })
        }
        Check(2, checks.wifi, "On Wi-Fi", "Wireless debugging only works on Wi-Fi. Any network will do: nothing is sent over it.") {
            SecondaryButton("Open Wi-Fi settings", { open(context, Settings.ACTION_WIFI_SETTINGS) })
        }
        Check(
            3, wireless, "Wireless debugging on",
            "In ${brand.developerOptionsSteps}, turn on Wireless debugging and tap Allow." +
                (brand.extraSwitch?.let { " $it" } ?: "")
        ) {
            SecondaryButton("Open Developer options", { openDeveloperOptions(context) }, enabled = checks.developerOptions)
        }
        Check(
            4, paired, "Paired with aTuneup",
            "Tap Pair below. Then in Wireless debugging, tap Pair device with pairing code, and type the code into " +
                "aTuneup's notification (pull down from the top). The pairing screen stays open while you do."
        ) {
            PrimaryButton("Pair", onStartPairing, enabled = idle && checks.developerOptions)
        }
        Check(5, false, "Come back here", "It connects by itself, and the health check appears.", last = true, action = null)

        Reveal(state.self == SelfStatus.PAIRING && !paired) {
            Column {
                HairDivider(Modifier.padding(vertical = 18.dp))
                Text("Or type the code here", style = MaterialTheme.typography.titleSmall)
                Text(
                    "With Settings beside aTuneup in split screen, so the code stays visible.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                var code by rememberSaveable { mutableStateOf("") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { v -> code = v.filter(Char::isDigit).take(6) },
                        singleLine = true,
                        placeholder = { Text("123456") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        textStyle = MaterialTheme.typography.titleLarge.copy(
                            letterSpacing = 6.sp, textAlign = TextAlign.Center, fontFeatureSettings = "tnum"
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(10.dp))
                    PrimaryButton("Pair", { onPairHere(code) }, enabled = idle && code.length == 6)
                }
            }
        }
    }
}

/** One item on the checklist: a tick once it's done, otherwise its number, steps and a shortcut. */
@Composable
private fun Check(
    number: Int,
    done: Boolean,
    title: String,
    body: String,
    last: Boolean = false,
    action: (@Composable () -> Unit)?
) {
    Row(Modifier.padding(bottom = if (last) 0.dp else 16.dp)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (done) {
                Box(Modifier.size(24.dp).popIn().background(Midnight.ReadyGreen.copy(alpha = 0.16f), CircleShape)) {
                    DrawnCheck(Midnight.ReadyGreen, Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            } else StepNumber(number)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(top = 2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
            )
            Reveal(!done) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    action?.invoke()
                }
            }
        }
    }
}

private fun open(context: Context, action: String) {
    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}

/** Opens Developer options with Wireless debugging highlighted, where the phone supports that. */
fun openDeveloperOptions(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure { open(context, Settings.ACTION_SETTINGS) }
}
