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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixeltune.adb.FoundService
import com.pixeltune.tune.Brand
import com.pixeltune.tune.FormFactor
import com.pixeltune.tune.TuneUp

/** One phone or tablet on the network, with whichever of its services were found. */
data class FoundPhone(val host: String, val serial: String?, val pairing: FoundService?, val connect: FoundService?)

fun groupPhones(found: List<FoundService>): List<FoundPhone> =
    found.groupBy { it.serial ?: it.host }.values.map { services ->
        val pairing = services.firstOrNull { it.kind == FoundService.Kind.PAIRING }
        val connect = services.firstOrNull { it.kind == FoundService.Kind.CONNECT }
        val any = pairing ?: connect!!
        FoundPhone(any.host, any.serial, pairing, connect)
    }.sortedBy { it.host }

@Composable
fun SetupContent(
    state: UiState,
    onPair: (host: String, port: Int, code: String, serial: String?) -> Unit,
    onConnect: (FoundService) -> Unit,
    onConnectManual: (host: String, port: Int) -> Unit,
    onConnectUsb: () -> Unit = {},
    needsNetworkPermission: Boolean = false,
    onAllowNetwork: () -> Unit = {},
    onWifiOpened: () -> Unit = {},
    onTarget: (Target) -> Unit = {},
    onStartSelfPairing: () -> Unit = {},
    onPairSelf: (String) -> Unit = {},
    onConnectSelf: () -> Unit = {},
    onClearHistory: () -> Unit = {},
    onReminder: (Boolean) -> Unit = {},
    preview: Boolean = false
) {
    var pairTarget by remember { mutableStateOf<FoundPhone?>(null) }
    val idle = state.busy == null
    // Kept here, above the one or two columns, so they survive a tablet being turned round.
    var wifiOpen by rememberSaveable { mutableStateOf(false) }
    var form by rememberSaveable { mutableStateOf(FormFactor.PHONE) }
    var brand by rememberSaveable { mutableStateOf(Brand.OTHER) }
    // Once something is plugged in, USB says who made it: show that brand's steps.
    LaunchedEffect(state.usbMaker, state.usbName) {
        val maker = state.usbMaker.orEmpty()
        val name = state.usbName.orEmpty()
        if (maker.isNotBlank() || name.isNotBlank()) {
            FormFactor.guess(maker, name)?.let { form = it }
            Brand.detect(maker, name).takeIf { it != Brand.OTHER }?.let { brand = it }
        }
    }
    val steps: @Composable () -> Unit = {
        UsbSteps(form, { form = it; if (it == FormFactor.PHONE && brand == Brand.AMAZON) brand = Brand.OTHER }, brand) { brand = it }
    }

    Header("aTuneup", "Speed up an Android phone or tablet: someone else's, or this one")
    TargetSwitch(state.target) { onTarget(it) }

    val reduced = LocalReducedMotion.current
    AnimatedContent(
        targetState = state.target,
        transitionSpec = {
            val dir = if (targetState == Target.SELF) 1 else -1
            if (reduced) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            else (fadeIn(tween(260, delayMillis = 60)) + slideInHorizontally(Motion.sheet(reduced)) { dir * it / 8 }) togetherWith
                (fadeOut(tween(140)) + slideOutHorizontally(Motion.sheet(reduced)) { -dir * it / 8 })
        },
        label = "target"
    ) { target ->
        val wide = LocalWide.current
        Panes(
            first = {
                if (target == Target.SELF) {
                    if (needsNetworkPermission) NetworkPermissionCard(onAllowNetwork)
                    if (wide) MidnightCard { SelfStatusPart(state, onConnectSelf) }
                    else MidnightCard {
                        SelfStatusPart(state, onConnectSelf)
                        HairDivider(Modifier.padding(vertical = 18.dp))
                        SelfChecklist(state, onStartSelfPairing, onPairSelf, preview)
                    }
                } else {
                    MidnightCard {
                        UsbStatusPart(state, idle, onConnectUsb)
                        if (!wide) {
                            HairDivider(Modifier.padding(vertical = 18.dp))
                            steps()
                        }
                    }
                    WifiCard(wifiOpen) { wifiOpen = !wifiOpen; if (wifiOpen) onWifiOpened() }
                    Reveal(wifiOpen) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            WifiSetup(state, idle, needsNetworkPermission, onAllowNetwork, onConnect, onPair, onConnectManual) { pairTarget = it }
                        }
                    }
                }
                if (state.history.isNotEmpty()) PastTuneUps(state.history, onClearHistory)
                // Once this one has been tuned, or the reminder is on, it can be switched here too.
                if (target == Target.SELF && (state.reminderOn || state.history.any { it.self })) {
                    ReminderCard(state.reminderOn, onReminder)
                }
            },
            second = {
                if (wide) MidnightCard {
                    if (target == Target.SELF) SelfChecklist(state, onStartSelfPairing, onPairSelf, preview) else steps()
                }
            }
        )
    }

    pairTarget?.let { phone ->
        PairDialog(
            host = phone.host,
            onDismiss = { pairTarget = null },
            onPair = { code ->
                pairTarget = null
                onPair(phone.host, phone.pairing!!.port, code, phone.serial)
            }
        )
    }
}

@Composable
private fun WifiCard(open: Boolean, onToggle: () -> Unit) {
    MidnightCard(onClick = onToggle) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Use Wi-Fi instead", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Android 11 or newer only. No cable, but both must be on the same Wi-Fi, and some networks block it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Chevron(open)
        }
    }
}

/** What's on the end of the cable, live, and the button to connect to it. */
@Composable
private fun UsbStatusPart(state: UiState, idle: Boolean, onConnectUsb: () -> Unit) {
    Text("Connect with a USB cable", style = MaterialTheme.typography.titleMedium)
    Text(
        "About 2 minutes the first time. After that, just plug in.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))

    // Live status of the cable.
    Row(verticalAlignment = Alignment.CenterVertically) {
        when (state.usb) {
            UsbStatus.NOTHING -> Dot(Level.NEUTRAL, 10, pulse = true)
            UsbStatus.NO_DEBUGGING -> Dot(Level.WARN, 10)
            UsbStatus.WAITING_FOR_ALLOW -> Dot(Level.WARN, 10, pulse = true)
            UsbStatus.READY -> Dot(Level.GOOD, 10, pulse = !idle)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when (state.usb) {
                    UsbStatus.NOTHING -> "Waiting for a phone or tablet…"
                    UsbStatus.NO_DEBUGGING -> "Plugged in, but USB debugging is off"
                    UsbStatus.READY -> "${state.usbName ?: "The other device"} is plugged in"
                    UsbStatus.WAITING_FOR_ALLOW -> "Look at the other device and tap Allow"
                },
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                when (state.usb) {
                    UsbStatus.NOTHING -> "Plug the cable into both. Nothing after 10 seconds? See \"Nothing showing up?\"."
                    UsbStatus.NO_DEBUGGING -> "Do steps 1 and 2 on the other device, then unplug and plug in again."
                    UsbStatus.READY -> if (idle) "Tap Connect." else "Connecting…"
                    UsbStatus.WAITING_FOR_ALLOW -> "Unlock it, tick \"Always allow from this computer\", then tap Allow."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    Reveal(state.usb == UsbStatus.READY) {
        Column {
            Spacer(Modifier.height(16.dp))
            PrimaryButton("Connect", onConnectUsb, enabled = idle, big = true)
        }
    }
}

/** How to get the other device ready, in its own maker's menu names. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsbSteps(form: FormFactor, onForm: (FormFactor) -> Unit, brand: Brand, onBrand: (Brand) -> Unit) {
    val noun = form.noun
    Text("What are you tuning?", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FormFactor.entries.forEach { f ->
            ChoiceChip(f.noun.replaceFirstChar { it.uppercase() }, form == f) { onForm(f) }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text("Who made it?", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Brand.entries.filter { it != Brand.AMAZON || form == FormFactor.TABLET }.forEach { b ->
            ChoiceChip(b.label, brand == b) { onBrand(b) }
        }
    }
    Spacer(Modifier.height(16.dp))
    Step(1, "On that $noun: ${brand.buildNumberSteps(form)}, until it says you're a developer. It may ask for the PIN.")
    Step(2, "Then open ${brand.developerOptionsSteps} and turn on USB debugging." + (brand.extraSwitch(form)?.let { " $it" } ?: ""))
    Step(3, "Connect the two with a cable that carries data: USB-C to USB-C, or USB-C to micro-USB for older ones. Most charging cables that come in the box do.")
    Step(4, "On this ${LocalThisForm.current.noun}, tap OK when asked to let aTuneup use the USB device.")
    Step(5, "On that $noun, tick \"Always allow from this computer\" and tap Allow (anything older than Android 4.2 doesn't ask). The health check then appears here.", last = true)

    val here = LocalThisForm.current.noun
    var help by rememberSaveable { mutableStateOf(false) }
    HairDivider(Modifier.padding(top = 18.dp, bottom = 6.dp))
    Row(
        Modifier.fillMaxWidth().clickable { help = !help }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Nothing showing up?", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Chevron(help)
    }
    Reveal(help) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
            Tip(
                "This $here has to be in charge of the cable. Pull down from the top of its screen, tap the " +
                    "USB notification, and set \"USB controlled by\" to \"This device\". On the other one, set it to " +
                    "\"Connected device\"."
            )
            Tip("Unplug and plug in again, or turn the cable round so the other end is in this $here.")
            Tip("Try a different cable. Some cheap ones only charge.")
            Tip("A USB-C OTG adapter on this $here's end makes it the one in charge.")
            Tip("This $here charges the other one while they're connected. That's normal.")
        }
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            selectedLabelColor = MaterialTheme.colorScheme.onSurface
        )
    )
}

@Composable
private fun Tip(text: String) {
    Row {
        Text("•", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WifiSetup(
    state: UiState,
    idle: Boolean,
    needsNetworkPermission: Boolean,
    onAllowNetwork: () -> Unit,
    onConnect: (FoundService) -> Unit,
    onPair: (host: String, port: Int, code: String, serial: String?) -> Unit,
    onConnectManual: (host: String, port: Int) -> Unit,
    onPairTarget: (FoundPhone) -> Unit
) {
    val phones = groupPhones(state.found)
    if (needsNetworkPermission) NetworkPermissionCard(onAllowNetwork)
    val anyPaired = state.paired.isNotEmpty()
    MidnightCard {
        Text(if (anyPaired) "Connect again" else "Get the other device ready", style = MaterialTheme.typography.titleMedium)
        Text(
            if (anyPaired) "About 30 seconds. You only pair once."
            else "About 2 minutes the first time. After that, reconnecting takes seconds.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))
        if (anyPaired) {
            Step(1, "Put both on the same Wi-Fi.")
            Step(2, "On the other device: Developer options → turn on Wireless debugging.")
            Step(3, "It appears below and this ${LocalThisForm.current.noun} connects by itself.", last = true)
        } else {
            Step(1, "Put both on the same Wi-Fi. A hotspot from one of them works too.")
            Step(2, "On the other device, turn on Developer options: tap Build number 7 times in Settings → About phone or About tablet (Samsung: → Software information). It may ask for the PIN.")
            Step(3, "In Developer options (Pixel: Settings → System), turn on Wireless debugging. Tap Allow if it asks about this network.")
            Step(4, "Tap the words Wireless debugging to open it, then tap Pair device with pairing code. Leave that code on screen.")
            Step(5, "The other device appears below. Tap Pair and type the 6-digit code. It connects straight after.", last = true)
        }
    }

    SectionLabel("Devices nearby")

    if (phones.isEmpty()) {
        MidnightCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spinner(MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(18.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Looking for the other device…", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "It shows up here once Wireless debugging is on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    } else {
        phones.forEach { phone ->
            val pairedBefore = phone.serial != null && phone.serial in state.paired
            MidnightCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Outlined.Devices, null) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Device at ${phone.host}", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(2.dp))
                        StatusLine(
                            if (pairedBefore || phone.pairing != null) Level.GOOD else Level.NEUTRAL,
                            when {
                                phone.pairing != null -> "Ready to pair"
                                pairedBefore -> "Paired before"
                                else -> "Wireless debugging on. Tap Pair device with pairing code on it."
                            }
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (phone.pairing != null) {
                        PrimaryButton("Pair", { onPairTarget(phone) }, enabled = idle)
                    }
                    if (phone.connect != null && (pairedBefore || phone.pairing == null)) {
                        val connectButton: @Composable () -> Unit = {
                            if (pairedBefore) PrimaryButton("Connect", { onConnect(phone.connect) }, enabled = idle)
                            else SecondaryButton("Connect", { onConnect(phone.connect) }, enabled = idle)
                        }
                        connectButton()
                    }
                }
            }
        }
    }

    ManualEntry(enabled = idle, onPair = onPair, onConnect = onConnectManual)

}

@Composable
private fun NetworkPermissionCard(onAllow: () -> Unit) {
    MidnightCard {
        Text("Allow access to your Wi-Fi network", style = MaterialTheme.typography.titleMedium)
        Text(
            "aTuneup needs it to find wireless debugging. It doesn't connect to anything else.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))
        PrimaryButton("Allow", onAllow)
    }
}

/** Past tune-ups, newest first: folded away until opened. */
@Composable
private fun PastTuneUps(history: List<TuneUp>, onClear: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    MidnightCard {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Past tune-ups", style = MaterialTheme.typography.titleMedium)
                val last = history.first()
                Text(
                    "Last: ${last.deviceName}, ${Format.ago(last.atMs).replaceFirstChar { it.lowercase() }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Chevron(open)
        }
        if (open) {
            Spacer(Modifier.height(10.dp))
            history.forEach { t ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            t.deviceName + if (t.self) " (this ${LocalThisForm.current.noun})" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            Format.ago(t.atMs),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        t.summary(Format::size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            TextButton(onClick = { confirmClear = true }) { Text("Clear history") }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Clear history?") },
            text = { Text("aTuneup forgets past tune-ups, and goes back to rough guesses for how long optimizing takes.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
}

/** An expand arrow that turns smoothly as its section opens. */
@Composable
private fun Chevron(open: Boolean) {
    val reduced = LocalReducedMotion.current
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.standard(reduced), label = "chevron")
    Icon(Icons.Outlined.ExpandMore, if (open) "Close" else "Open", Modifier.rotate(turn))
}

@Composable
private fun Step(number: Int, text: String, last: Boolean = false) {
    Row(Modifier.padding(bottom = if (last) 0.dp else 12.dp)) {
        StepNumber(number)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun PairDialog(host: String, onDismiss: () -> Unit, onPair: (String) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Pair with $host") },
        text = {
            Column {
                Text(
                    "Enter the 6-digit code shown on the other device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { v -> code = v.filter(Char::isDigit).take(6) },
                    singleLine = true,
                    placeholder = { Text("123456") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    textStyle = MaterialTheme.typography.titleLarge.copy(
                        letterSpacing = 6.sp, textAlign = TextAlign.Center, fontFeatureSettings = "tnum"
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onPair(code) }, enabled = code.length == 6) { Text("Pair") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ManualEntry(
    enabled: Boolean,
    onPair: (host: String, port: Int, code: String, serial: String?) -> Unit,
    onConnect: (host: String, port: Int) -> Unit
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    MidnightCard {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Not showing up?", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Type the address from the other device's screen instead.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Chevron(open)
        }
        if (open) {
            Spacer(Modifier.height(14.dp))
            Text(
                "To pair: use the IP address & port and the code from the pairing pop-up. " +
                    "To connect after pairing: use the IP address & port at the top of its Wireless debugging screen and leave the code empty.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = address,
                onValueChange = { address = it.trim() },
                label = { Text("IP address & port") },
                placeholder = { Text("192.168.1.23:37155") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { v -> code = v.filter(Char::isDigit).take(6) },
                label = { Text("Pairing code (only to pair)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            val parsed = parseAddress(address)
            PrimaryButton(
                if (code.isEmpty()) "Connect" else "Pair",
                onClick = {
                    val (host, port) = parsed ?: return@PrimaryButton
                    if (code.isEmpty()) onConnect(host, port) else onPair(host, port, code, null)
                },
                enabled = enabled && parsed != null && (code.isEmpty() || code.length == 6)
            )
        }
    }
}

/** "192.168.1.23:37155" → host and port. */
fun parseAddress(text: String): Pair<String, Int>? {
    val host = text.substringBeforeLast(':', "").trim().removePrefix("[").removeSuffix("]")
    val port = text.substringAfterLast(':', "").trim().toIntOrNull() ?: return null
    if (host.isEmpty() || port !in 1..65535) return null
    return host to port
}
