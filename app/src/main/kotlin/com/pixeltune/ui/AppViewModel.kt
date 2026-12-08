package com.pixeltune.ui

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pixeltune.adb.Discovery
import com.pixeltune.adb.FoundService
import com.pixeltune.adb.RemoteAdb
import com.pixeltune.adb.UsbAdb
import com.pixeltune.self.SelfPairService
import com.pixeltune.self.SelfPairing
import com.pixeltune.tune.Afterwards
import com.pixeltune.tune.Brand
import com.pixeltune.tune.Change
import com.pixeltune.tune.Estimates
import com.pixeltune.tune.Fixes
import com.pixeltune.tune.OptimizeJob
import com.pixeltune.tune.Originals
import com.pixeltune.tune.Plan
import com.pixeltune.tune.Probe
import com.pixeltune.tune.Snapshot
import com.pixeltune.tune.StepKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Phase {
    SETUP, CONNECTING,
    /** Connected: showing the health check and the switches. */
    CONNECTED,
    /** Working through the chosen changes. */
    RUNNING,
    /** The summary. */
    DONE
}

enum class StepStatus {
    WAITING, RUNNING,
    /** Done, and confirmed on the phone. */
    DONE,
    FAILED,
    /** Left to the phone, which finishes it by itself. */
    HANDED_OFF,
    SKIPPED
}

data class RunStep(val kind: StepKind, val title: String, val status: StepStatus = StepStatus.WAITING, val detail: String? = null)

data class RunState(
    val steps: List<RunStep>,
    val chosen: Set<Change>,
    val deviceName: String,
    val usb: Boolean,
    /** Tuning this phone itself. */
    val self: Boolean = false,
    /** How long optimizing should take, when it's one of the steps. */
    val estimate: Estimates.Minutes? = null,
    val optimize: OptimizeJob? = null,
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long? = null,
    val finished: Boolean = false,
    val stopping: Boolean = false,
    /** Whether the phones are still connected at the end. */
    val connected: Boolean = true
) {
    val doneCount: Int get() = steps.count { it.status == StepStatus.DONE || it.status == StepStatus.HANDED_OFF }
    val current: RunStep? get() = steps.firstOrNull { it.status == StepStatus.RUNNING }
}

/** How this phone reaches the one being tuned. [SELF]: it's tuning itself, over its own wireless debugging. */
enum class Link { USB, WIFI, SELF }

/** Which phone is being tuned: someone else's, or this one. */
enum class Target { OTHER, SELF }

/** This phone's own wireless debugging, for a self tune-up. */
enum class SelfStatus {
    /** Wireless debugging is off (or there's no Wi-Fi). */
    OFF,
    /** The "Pair device with pairing code" pop-up is open. */
    PAIRING,
    /** Wireless debugging is on and ready to connect. */
    READY
}

/** What's on the end of the USB cable, as far as this phone can tell. */
enum class UsbStatus {
    /** Nothing plugged in, or this phone isn't the USB host. */
    NOTHING,
    /** Something's plugged in, but not a phone with USB debugging on. */
    NO_DEBUGGING,
    READY,
    /** The other phone is showing "Allow USB debugging?". */
    WAITING_FOR_ALLOW
}

data class Message(val text: String, val isError: Boolean = false)

data class UiState(
    val phase: Phase = Phase.SETUP,
    val target: Target = Target.OTHER,
    val self: SelfStatus = SelfStatus.OFF,
    /** The pairing pop-up's port, while it's open. */
    val selfPairingPort: Int? = null,
    /** Whether this phone has paired with itself before. */
    val selfPaired: Boolean = false,
    val link: Link = Link.USB,
    val usb: UsbStatus = UsbStatus.NOTHING,
    /** The plugged-in phone's name, e.g. "Pixel 8 Pro". */
    val usbName: String? = null,
    /** Its maker as USB reports it, e.g. "samsung", to pick the right instructions. */
    val usbMaker: String? = null,
    val found: List<FoundService> = emptyList(),
    /** Serial numbers of phones paired with before. */
    val paired: Set<String> = emptySet(),
    val snapshot: Snapshot? = null,
    /** Label of the action running now, or null. */
    val busy: String? = null,
    /** How long the running action usually takes, and whether to stay connected. */
    val busyHint: String? = null,
    val run: RunState? = null,
    val message: Message? = null,
    val log: List<String> = emptyList(),
    val canRestoreOriginals: Boolean = false
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val adb by lazy { RemoteAdb.get(app) }
    private val usbAdb by lazy { UsbAdb.get(app) }
    private var usbWatcher: Job? = null

    /** USB devices the user finished with while still plugged in: no auto-reconnect until unplugged. */
    private val skipUsb = mutableSetOf<String>()
    private val discovery = Discovery(app)
    private val selfDiscovery = Discovery(app, ownOnly = true)
    private val originals = Originals(app)
    private val prefs = app.getSharedPreferences("devices", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(UiState(paired = loadPaired(), selfPaired = SelfPairing.isPaired(app)))
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** Serials the user disconnected from this visit, so auto-connect doesn't reconnect at once. */
    private val skipAutoConnect = mutableSetOf<String>()

    /** Set once the user leaves a self tune-up, so it doesn't reconnect straight away. */
    private var skipSelf = false

    init {
        viewModelScope.launch {
            selfDiscovery.found.collect { found ->
                val pairing = found.firstOrNull { it.kind == FoundService.Kind.PAIRING }
                val connect = found.firstOrNull { it.kind == FoundService.Kind.CONNECT }
                _state.update {
                    it.copy(
                        self = when {
                            pairing != null -> SelfStatus.PAIRING
                            connect != null -> SelfStatus.READY
                            else -> SelfStatus.OFF
                        },
                        selfPairingPort = pairing?.port
                    )
                }
                if (connect == null) skipSelf = false
                autoConnectSelf(connect)
            }
        }
        viewModelScope.launch {
            discovery.found.collect { found ->
                _state.update { it.copy(found = found) }
                autoConnect(found)
            }
        }
    }

    fun startDiscovery() {
        discovery.start()
        selfDiscovery.start()
        // The pairing notification may have paired while the app was away.
        val paired = SelfPairing.isPaired(getApplication())
        _state.update { it.copy(selfPaired = paired) }
        if (paired) autoConnectSelf(selfDiscovery.found.value.firstOrNull { it.kind == FoundService.Kind.CONNECT })
    }

    fun stopDiscovery() {
        discovery.stop()
        selfDiscovery.stop()
    }

    fun setTarget(target: Target) {
        _state.update { it.copy(target = target, message = null) }
        if (target == Target.SELF) {
            autoConnectSelf(selfDiscovery.found.value.firstOrNull { it.kind == FoundService.Kind.CONNECT })
        }
    }

    // ---- Tuning this phone ----

    /** Starts the background helper that takes the pairing code in a notification. */
    fun startSelfPairing() {
        SelfPairService.start(getApplication())
    }

    /** The in-app way: the code typed here, with Settings open beside it in split screen. */
    fun pairSelf(code: String) = run("Pairing", "Takes a few seconds") {
        val port = _state.value.selfPairingPort ?: error("The pairing pop-up closed. Open it again.")
        adb.pairWith(Discovery.LOCALHOST, port, code)
        SelfPairing.setPaired(getApplication(), true)
        _state.update { it.copy(selfPaired = true) }
        log("Paired with this phone")
        SelfPairService.stop(getApplication())
        val connect = withTimeoutOrNull(10_000) {
            var match: FoundService? = null
            while (match == null) {
                match = selfDiscovery.found.value.firstOrNull { it.kind == FoundService.Kind.CONNECT }
                if (match == null) delay(300)
            }
            match
        }
        if (connect != null) connectSelfNow(connect)
        else message("Paired. Close the pairing pop-up; this phone connects by itself.")
    }

    /** Connects to this phone now, e.g. after disconnecting from it. */
    fun connectSelf() {
        val connect = selfDiscovery.found.value.firstOrNull { it.kind == FoundService.Kind.CONNECT } ?: return
        run(CONNECTING_SELF, CONNECTING_SELF_HINT) { connectSelfNow(connect) }
    }

    private fun autoConnectSelf(connect: FoundService?) {
        val s = _state.value
        if (connect == null || s.target != Target.SELF || !s.selfPaired || skipSelf) return
        if (s.phase != Phase.SETUP || s.busy != null) return
        run(CONNECTING_SELF, CONNECTING_SELF_HINT) { connectSelfNow(connect) }
    }

    /**
     * Connects to this phone's own Wireless debugging: at 127.0.0.1 first, then at its own Wi-Fi
     * address, which some phones need. Each try, and the health check after, has a time limit, so
     * a phone that stops answering ends in a message instead of an endless spinner.
     */
    private suspend fun connectSelfNow(connect: FoundService) {
        skipSelf = true
        stage(CONNECTING_SELF, CONNECTING_SELF_HINT)
        _state.update { it.copy(phase = Phase.CONNECTING) }
        val hosts = listOfNotNull(Discovery.LOCALHOST, connect.ownAddress).distinct()
        var failure: Throwable? = null
        for (host in hosts) {
            log("Connecting to this phone at $host:${connect.port}")
            failure = try {
                if (adb.connectTo(host, connect.port)) null else IOException("it refused the connection")
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                t
            }
            if (failure == null) break
            log("No connection at $host: ${failure.message}")
            if (needsPairing(failure)) break
        }
        if (failure != null) {
            _state.update { it.copy(phase = Phase.SETUP) }
            if (needsPairing(failure)) {
                // Paired before, but Android has forgotten it (e.g. "Forget all" in Wireless debugging).
                SelfPairing.setPaired(getApplication(), false)
                _state.update { it.copy(selfPaired = false) }
            }
            throw failure
        }
        link = Link.SELF
        log("Connected to this phone")
        _state.update { it.copy(phase = Phase.CONNECTED, link = Link.SELF) }
        stage(READING_SELF, "Takes a few seconds")
        try {
            readSnapshot()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            adb.hangUp()
            _state.update { it.copy(phase = Phase.SETUP, snapshot = null) }
            throw t
        }
    }

    private fun needsPairing(t: Throwable) =
        t is io.github.muntashirakon.adb.AdbPairingRequiredException || t.message?.contains("pair", true) == true

    /** Watches the USB port while the app is on screen. */
    fun startUsb() {
        if (usbWatcher?.isActive == true) return
        usbWatcher = viewModelScope.launch {
            while (true) {
                checkUsb()
                delay(1_000)
            }
        }
    }

    fun stopUsb() {
        usbWatcher?.cancel()
    }

    private fun checkUsb() {
        val s = _state.value
        if (s.phase != Phase.SETUP) return
        val phone = runCatching { usbAdb.findPhone() }.getOrNull()
        if (phone == null) {
            skipUsb.clear()
            val status = if (runCatching { usbAdb.anythingPlugged() }.getOrDefault(false)) UsbStatus.NO_DEBUGGING else UsbStatus.NOTHING
            _state.update { it.copy(usb = status, usbName = null) }
            return
        }
        if (s.usb != UsbStatus.WAITING_FOR_ALLOW) {
            _state.update {
                it.copy(usb = UsbStatus.READY, usbName = phone.productName ?: "The phone", usbMaker = phone.manufacturerName)
            }
        }
        if (s.busy == null && s.target == Target.OTHER && phone.deviceName !in skipUsb) connectUsb()
    }

    fun connectUsb() = run("Connecting over USB", "Takes a few seconds") {
        val device = usbAdb.findPhone() ?: error("No phone with USB debugging on is plugged in.")
        // Whatever happens, don't keep retrying this one by ourselves until it's unplugged.
        skipUsb += device.deviceName
        if (!usbAdb.requestPermission(device)) {
            throw UsbPermissionDenied()
        }
        _state.update { it.copy(phase = Phase.CONNECTING) }
        try {
            usbAdb.connect(device) {
                _state.update {
                    it.copy(
                        usb = UsbStatus.WAITING_FOR_ALLOW,
                        busy = "Waiting for Allow on the other phone",
                        busyHint = "On the other phone: tick \"Always allow from this computer\", then tap Allow. Unlock it first if it's locked"
                    )
                }
            }
        } catch (t: Throwable) {
            _state.update { it.copy(phase = Phase.SETUP, usb = UsbStatus.READY) }
            throw t
        }
        link = Link.USB
        log("Connected over USB to ${device.productName ?: device.deviceName}")
        _state.update { it.copy(phase = Phase.CONNECTED, link = Link.USB, usb = UsbStatus.READY) }
        readSnapshot()
    }

    class UsbPermissionDenied : Exception("USB permission denied")

    /** The phone refused a settings change: some brands need an extra Developer options switch. */
    class BlockedByPhone(val brand: Brand) : Exception(brand.blockedFix)

    /** Throws [BlockedByPhone] if a settings command was refused. */
    private fun checkAllowed(output: String, snapshot: Snapshot) {
        val refused = listOf("SecurityException", "Permission Denial", "permission denied", "not allowed")
        if (refused.any { output.contains(it, ignoreCase = true) }) {
            log("Refused: ${output.lineSequence().firstOrNull { l -> refused.any { l.contains(it, true) } }?.trim()}")
            throw BlockedByPhone(snapshot.device.brand)
        }
    }

    private var link = Link.USB

    private suspend fun remoteShell(command: String, timeoutMs: Long? = null): String =
        if (link == Link.USB) usbAdb.shell(command) else adb.shell(command, timeoutMs)

    private val linkConnected: Boolean
        get() = if (link == Link.USB) usbAdb.isConnected else adb.isConnected

    private suspend fun hangUpLink() = if (link == Link.USB) usbAdb.hangUp() else adb.hangUp()

    /** For commands that end the connection: don't wait long for an answer that won't come. */
    private suspend fun lastWords(command: String) {
        withTimeoutOrNull(5_000) { runCatching { remoteShell(command) } }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** A note from outside the view model, e.g. about a permission. */
    fun notice(text: String) = message(text)

    // ---- Pairing and connecting ----

    fun pair(host: String, port: Int, code: String, serial: String?) = run("Pairing", "Takes a few seconds") {
        adb.pairWith(host, port, code)
        serial?.let(::rememberPaired)
        log("Paired with $host")
        // The phone keeps advertising its connect service; wait briefly for discovery to see it.
        val connect = withTimeoutOrNull(10_000) {
            var match: FoundService? = null
            while (match == null) {
                match = _state.value.found.firstOrNull {
                    it.kind == FoundService.Kind.CONNECT && (it.host == host || (serial != null && it.serial == serial))
                }
                if (match == null) delay(300)
            }
            match
        }
        if (connect != null) {
            connectNow(connect.host, connect.port, connect.serial)
        } else {
            message("Paired. Now enter the IP address and port shown on its Wireless debugging screen to connect.")
        }
    }

    fun connect(service: FoundService) = run("Connecting", "Takes a few seconds") {
        connectNow(service.host, service.port, service.serial)
    }

    fun connectManual(host: String, port: Int) = run("Connecting", "Takes a few seconds") { connectNow(host, port, null) }

    private suspend fun connectNow(host: String, port: Int, serial: String?) {
        _state.update { it.copy(phase = Phase.CONNECTING) }
        try {
            if (!adb.connectTo(host, port)) error("The phone refused the connection.")
            link = Link.WIFI
        } catch (t: Throwable) {
            _state.update { it.copy(phase = Phase.SETUP) }
            throw t
        }
        log("Connected to $host:$port")
        serial?.let(::rememberPaired)
        prefs.edit().putString("last_host", host).apply()
        _state.update { it.copy(phase = Phase.CONNECTED, link = Link.WIFI) }
        readSnapshot()
    }

    private fun autoConnect(found: List<FoundService>) {
        val s = _state.value
        if (s.phase != Phase.SETUP || s.busy != null || s.usb != UsbStatus.NOTHING || s.target != Target.OTHER) return
        val target = found.firstOrNull {
            it.kind == FoundService.Kind.CONNECT && it.serial != null &&
                it.serial in s.paired && it.serial !in skipAutoConnect
        } ?: return
        connect(target)
    }

    fun disconnect() = viewModelScope.launch {
        val running = _state.value.snapshot?.optimize?.state == OptimizeJob.State.RUNNING
        leave()
        if (running) {
            message(
                "Disconnected. Optimizing carries on on the phone by itself. ${debuggingName()} stays " +
                    "on until it's turned off in Developer options there."
            )
        }
    }

    // ---- Reading ----

    fun refresh() = run("Checking the phone", "Takes a few seconds") { readSnapshot() }

    private suspend fun readSnapshot() {
        var read = Probe.parse(if (link == Link.USB) remoteShell(Probe.SCRIPT) else readInParts())
        if (link == Link.SELF) {
            // On this phone, Android can say exactly what the screen supports.
            localMaxRefresh()?.let { hz -> read = read.copy(settings = read.settings.copy(maxRefreshRate = hz)) }
        }
        val snapshot = read.copy(optimize = read.optimize?.copy(readAtMs = System.currentTimeMillis()))
        _state.update {
            it.copy(snapshot = snapshot, canRestoreOriginals = originals.has(snapshot.device.serial))
        }
        if (snapshot.optimize?.state == OptimizeJob.State.RUNNING) watchOptimize()
    }

    /**
     * Over wireless debugging: checks the phone runs commands at all, then reads the health check a
     * part at a time, with the part shown on the busy banner. A part the phone doesn't answer is
     * left out instead of stalling the rest; two in a row means the phone has stopped answering.
     */
    private suspend fun readInParts(): String {
        val label = _state.value.busy
        label?.let { stage(it, "Testing the connection") }
        log("Commands run with ${adb.findCommandService()}")
        val out = StringBuilder()
        val skipped = mutableListOf<String>()
        var stalledInARow = 0
        Probe.PARTS.forEachIndexed { i, part ->
            label?.let { stage(it, "Reading ${part.label.lowercase()} (${i + 1} of ${Probe.PARTS.size})") }
            try {
                out.append(adb.shell(part.command, PART_TIMEOUT_MS, hangUpOnTimeout = false)).append('\n')
                stalledInARow = 0
            } catch (e: RemoteAdb.NoAnswer) {
                log("No answer reading ${part.label}")
                skipped += part.label
                if (++stalledInARow == 2) throw StoppedAnswering(skipped)
            }
        }
        if (skipped.isNotEmpty()) {
            message("This phone didn't answer part of the health check, so it's left out: ${skipped.joinToString().lowercase()}.")
        }
        return out.toString()
    }

    /** The phone ran a test command but stopped answering part-way through the health check. */
    class StoppedAnswering(val parts: List<String>) :
        java.io.IOException("stopped answering at ${parts.joinToString().lowercase()}")

    /** The fastest refresh rate this phone's own screen offers, from its display modes. */
    private fun localMaxRefresh(): Float? = runCatching {
        val display = getApplication<Application>().getSystemService(android.hardware.display.DisplayManager::class.java)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY)
        display.supportedModes.maxOf { it.refreshRate }.takeIf { it in 30f..240f }
    }.getOrNull()

    /** Reads just the optimization status and stores it. */
    private suspend fun readOptimize(): OptimizeJob? {
        val job = Probe.parseOptimize(remoteShell(Probe.optimizeScript(), PROBE_TIMEOUT_MS))
            ?.copy(readAtMs = System.currentTimeMillis())
        _state.update { s -> s.copy(snapshot = s.snapshot?.copy(optimize = job)) }
        return job
    }

    private var watcher: Job? = null

    /** While optimizing runs and we're still connected, checks on it every few seconds. */
    private fun watchOptimize() {
        if (watcher?.isActive == true) return
        watcher = viewModelScope.launch {
            while (_state.value.phase == Phase.CONNECTED) {
                delay(10_000)
                if (_state.value.phase != Phase.CONNECTED) break
                if (_state.value.busy != null) continue
                val job = try {
                    readOptimize()
                } catch (t: Throwable) {
                    Log.w(TAG, "Optimize check failed", t)
                    if (!linkConnected) {
                        leave()
                        message(
                            if (link == Link.USB) "The cable came out. That's fine: optimizing carries on on the phone by itself."
                            else "Lost the connection to the phone. That's fine: optimizing carries on there by itself."
                        )
                        break
                    }
                    continue
                }
                if (job == null || job.state != OptimizeJob.State.RUNNING) {
                    if (job != null) announceOptimizeEnd(job)
                    runCatching { readSnapshot() }
                    break
                }
            }
        }
    }

    private fun announceOptimizeEnd(job: OptimizeJob) {
        val took = Estimates.elapsed(job.elapsedSeconds(System.currentTimeMillis()))
        when (job.state) {
            OptimizeJob.State.FINISHED -> {
                log("Optimizing finished in $took")
                message("Apps are optimized (took $took). They should open and scroll more smoothly.")
            }
            OptimizeJob.State.CUT_OFF -> {
                log("Optimizing stopped without finishing")
                message(
                    "Optimizing stopped before it finished, probably because the phone restarted. Run it again: " +
                        "it skips the apps that are already done.",
                    isError = true
                )
            }
            OptimizeJob.State.RUNNING -> Unit
        }
    }

    // ---- Plan ----

    fun restoreOriginals() = run("Putting settings back", "Instant") {
        val snapshot = _state.value.snapshot ?: return@run
        val serial = snapshot.device.serial
        val saved = originals.get(serial) ?: return@run
        checkAllowed(shell(originals.restoreScript(saved)), snapshot)
        originals.clear(serial)
        readSnapshot()
        message("Animations and refresh rate are back to how they were.")
    }

    // ---- Running the plan ----

    private var runJob: Job? = null
    @Volatile private var stopRequested = false

    /** What a step ended as, with the line shown under it. */
    private data class Outcome(val status: StepStatus, val detail: String)

    /** The phones stopped talking partway through a step. */
    private class Disconnected : Exception("Disconnected")

    /**
     * Runs each chosen change in turn. Every change is read back from the phone before the next
     * one starts, so a tick means it really took effect.
     */
    fun start(chosen: Set<Change>) {
        val snapshot = _state.value.snapshot ?: return
        if (runJob?.isActive == true || _state.value.busy != null) return
        val kinds = Plan.steps(chosen)
        if (kinds.isEmpty()) return
        stopRequested = false
        watcher?.cancel()
        _state.update {
            it.copy(
                phase = Phase.RUNNING,
                message = null,
                run = RunState(
                    steps = kinds.map { k -> RunStep(k, Plan.stepTitle(k, snapshot, chosen, self = link == Link.SELF)) },
                    chosen = chosen,
                    deviceName = snapshot.device.displayName,
                    usb = link == Link.USB,
                    self = link == Link.SELF,
                    estimate = if (StepKind.OPTIMIZE in kinds) Plan.estimate(snapshot) else null,
                    startedAtMs = System.currentTimeMillis()
                )
            )
        }
        log("Started: ${kinds.joinToString { it.name.lowercase() }}")
        runJob = viewModelScope.launch {
            var connected = true
            for (kind in kinds) {
                val current = _state.value.run?.steps?.first { it.kind == kind } ?: break
                if (current.status != StepStatus.WAITING) continue
                if (stopRequested) {
                    skipRest("Not done: you stopped before it")
                    break
                }
                setStep(kind, StepStatus.RUNNING, null)
                val outcome = try {
                    runStep(kind, snapshot, chosen)
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    Log.w(TAG, "$kind failed", t)
                    log("$kind failed: ${t.message}")
                    if (t is Disconnected || !linkConnected) {
                        connected = false
                        Outcome(StepStatus.FAILED, "The phones were disconnected before it finished.")
                    } else Outcome(StepStatus.FAILED, explainStep(kind, t))
                }
                setStep(kind, outcome.status, outcome.detail)
                if (outcome.status == StepStatus.HANDED_OFF) {
                    // Optimizing carries on on the phone, and does the finish itself.
                    handOffRest()
                    connected = false
                    break
                }
                if (kind == StepKind.FINISH) connected = false
                if (!connected) {
                    skipRest("Not done: the phones were disconnected")
                    break
                }
            }
            endRun(connected && linkConnected)
        }
    }

    /** Stops after the current step. While optimizing, leaves the phone to finish by itself. */
    fun stop() {
        stopRequested = true
        _state.update { it.copy(run = it.run?.copy(stopping = true)) }
    }

    private suspend fun runStep(kind: StepKind, snapshot: Snapshot, chosen: Set<Change>): Outcome = when (kind) {
        StepKind.ANIMATIONS -> {
            originals.saveIfMissing(snapshot.device.serial, snapshot.settings)
            checkAllowed(shell(Fixes.setAnimations(FAST)), snapshot)
            val now = shell(Fixes.readAnimations()).lines().filter { it.isNotBlank() }.map { Probe.settingFloat(it) ?: 1f }
            // Some brands accept the command but quietly ignore it: only a read-back counts.
            if (now.size != 3 || now.any { it != FAST }) throw BlockedByPhone(snapshot.device.brand)
            Outcome(StepStatus.DONE, "Checked: windows, transitions and animations all run at 0.5×.")
        }
        StepKind.REFRESH -> {
            val hz = snapshot.settings.maxRefreshRate
            originals.saveIfMissing(snapshot.device.serial, snapshot.settings)
            checkAllowed(shell(Fixes.alwaysMaxRefresh(hz)), snapshot)
            val now = shell(Fixes.readRefresh()).lines().filter { it.isNotBlank() }.map { Probe.settingFloat(it) ?: 0f }
            if (now.size != 2 || now.any { it < hz - 0.5f }) {
                Outcome(StepStatus.FAILED, "The phone didn't keep the setting. Its own Display settings may have a refresh rate option instead.")
            } else Outcome(StepStatus.DONE, "Checked: the screen now stays at ${hz.toInt()} Hz.")
        }
        StepKind.CACHES -> {
            val before = freeSpaceKb()
            val out = shell(Fixes.CLEAR_CACHES)
            if (listOf("Unknown command", "usage:", "Error", "Exception").any { out.contains(it, true) }) {
                checkAllowed(out, snapshot)
                Outcome(StepStatus.FAILED, "This phone can't clear every app's cache at once. Its cleaner app, or Settings → Storage, can.")
            } else {
                val freed = freeSpaceKb() - before
                Outcome(
                    StepStatus.DONE,
                    if (freed > 10 * 1024) "Checked: freed ${Format.size(freed)}." else "Checked: caches were already small, so there was little to free."
                )
            }
        }
        StepKind.OPTIMIZE -> optimize(snapshot, chosen)
        StepKind.FINISH -> finishUp(Change.RESTART in chosen, phoneIsDoingIt = false)
    }

    private suspend fun optimize(snapshot: Snapshot, chosen: Set<Change>): Outcome {
        val afterwards = Plan.afterwards(chosen)
        var job = if (snapshot.optimize?.state == OptimizeJob.State.RUNNING) {
            // Already running from an earlier visit: just tell it what to do when it's done.
            if (shell(Fixes.whenOptimizeDone(afterwards, wirelessOnly = link == Link.SELF)).contains("already")) readOptimize() else snapshot.optimize
        } else {
            val out = shell(Fixes.startOptimize(afterwards = afterwards, wirelessOnly = link == Link.SELF))
            if (!out.contains("launched")) error("The phone didn't start it: ${out.trim().take(200)}")
            withTimeoutOrNull(20_000) {
                var started: OptimizeJob? = null
                while (started == null) {
                    delay(700)
                    started = readOptimize()
                }
                started
            } ?: error("It didn't start on the phone.")
        }
        log("Optimizing running on the phone")
        while (true) {
            val j = job ?: error("Lost track of it on the phone.")
            _state.update { it.copy(run = it.run?.copy(optimize = j)) }
            when (j.state) {
                OptimizeJob.State.FINISHED -> {
                    val took = Estimates.elapsed(j.elapsedSeconds(System.currentTimeMillis()))
                    log("Optimizing finished in $took")
                    if (afterwards != Afterwards.NOTHING) {
                        // The phone finishes up by itself a few seconds after this: watch for it.
                        val finish = _state.value.run?.steps?.firstOrNull { it.kind == StepKind.FINISH }
                        if (finish != null) {
                            setStep(StepKind.OPTIMIZE, StepStatus.DONE, "Checked: finished on the phone in $took.")
                            setStep(StepKind.FINISH, StepStatus.RUNNING, null)
                            val result = finishUp(afterwards == Afterwards.RESTART, phoneIsDoingIt = true)
                            setStep(StepKind.FINISH, result.status, result.detail)
                        }
                    }
                    return Outcome(StepStatus.DONE, "Checked: finished on the phone in $took.")
                }
                OptimizeJob.State.CUT_OFF -> return Outcome(
                    StepStatus.FAILED,
                    "It stopped before finishing, probably because the phone restarted. Running it again skips the apps already done."
                )
                OptimizeJob.State.RUNNING -> Unit
            }
            if (stopRequested) return handedOff(j)
            // Check every few seconds, but notice a stop request straight away.
            repeat(10) { if (!stopRequested) delay(500) }
            if (stopRequested) return handedOff(j)
            job = try {
                readOptimize()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (!linkConnected) return handedOff(j, unplugged = true)
                j
            }
        }
    }

    private fun handedOff(job: OptimizeJob, unplugged: Boolean = false): Outcome {
        log(if (unplugged) "Disconnected while optimizing: it carries on on the phone" else "Left optimizing to the phone")
        val left = _state.value.run?.estimate?.let { Estimates.remaining(it, job.elapsedSeconds(System.currentTimeMillis())) }
        return Outcome(
            StepStatus.HANDED_OFF,
            "Carrying on by itself on the phone." + (left?.let { " $it." } ?: "")
        )
    }

    /**
     * Restarts or turns debugging off, then confirms it by the connection closing. With
     * [phoneIsDoingIt], the phone does it itself after optimizing, and this only watches.
     */
    private suspend fun finishUp(restart: Boolean, phoneIsDoingIt: Boolean): Outcome {
        val self = link == Link.SELF
        if (!phoneIsDoingIt) {
            log(if (restart) "Restarting" else "Turning off debugging")
            if (self && restart) {
                // This app goes down with the restart, so say so first.
                setStep(StepKind.FINISH, StepStatus.DONE, "Restarting now. aTuneup closes with it; the changes stay.")
            }
            lastWords(Fixes.finish(restart, wirelessOnly = self))
        }
        // The phone stops answering once debugging is off: that's the confirmation.
        val closed = withTimeoutOrNull(if (phoneIsDoingIt) 30_000 else 10_000) {
            while (stillAnswers()) delay(1_000)
            true
        } ?: false
        if (!closed && phoneIsDoingIt) {
            // It didn't do it by itself in time: do it now.
            lastWords(Fixes.finish(restart, wirelessOnly = self))
            if (stillAnswers()) return notClosed()
        } else if (!closed) return notClosed()
        runCatching { hangUpLink() }
        return Outcome(
            StepStatus.DONE,
            when {
                restart -> "Checked: it's restarting now (about a minute), with debugging off."
                self -> "Checked: wireless debugging is off."
                else -> "Checked: debugging is off, and the phone has let go of the connection."
            }
        )
    }

    private fun notClosed() = Outcome(
        StepStatus.FAILED,
        "The phone still allows debugging. Turn it off on the phone in Developer options."
    )

    private suspend fun stillAnswers(): Boolean =
        linkConnected && withTimeoutOrNull(3_000) { runCatching { remoteShell("echo ok").contains("ok") }.getOrDefault(false) } == true

    private suspend fun freeSpaceKb(): Long =
        Probe.parseDf(shell("df -k /data 2>/dev/null || df /data").lines()).second

    private fun explainStep(kind: StepKind, t: Throwable): String = when {
        t is BlockedByPhone -> t.brand.blockedFix
        kind == StepKind.OPTIMIZE -> "It didn't start on the phone (${t.message ?: t.javaClass.simpleName})."
        else -> t.message ?: "It didn't work (${t.javaClass.simpleName})."
    }

    private fun setStep(kind: StepKind, status: StepStatus, detail: String?) = _state.update { s ->
        s.copy(run = s.run?.copy(steps = s.run.steps.map { if (it.kind == kind) it.copy(status = status, detail = detail) else it }))
    }

    private fun skipRest(why: String) = _state.update { s ->
        s.copy(run = s.run?.copy(steps = s.run.steps.map { if (it.status == StepStatus.WAITING) it.copy(status = StepStatus.SKIPPED, detail = why) else it }))
    }

    /** After a hand-off, the phone does the finish itself once optimizing is done. */
    private fun handOffRest() = _state.update { s ->
        val restart = s.run?.chosen?.contains(Change.RESTART) == true
        s.copy(run = s.run?.copy(steps = s.run.steps.map {
            when {
                it.status != StepStatus.WAITING -> it
                it.kind == StepKind.FINISH -> it.copy(
                    status = StepStatus.HANDED_OFF,
                    detail = if (restart) "The phone restarts by itself once optimizing is done." else "The phone turns it off by itself once optimizing is done."
                )
                else -> it.copy(status = StepStatus.SKIPPED, detail = "Not done")
            }
        }))
    }

    private suspend fun endRun(stillConnected: Boolean) {
        if (link == Link.SELF) skipSelf = true
        if (!stillConnected) {
            _state.value.snapshot?.device?.serial?.let { skipAutoConnect += it }
            runCatching { hangUpLink() }
        }
        log("Finished")
        _state.update {
            it.copy(
                phase = Phase.DONE,
                run = it.run?.copy(finished = true, connected = stillConnected, stopping = false, finishedAtMs = System.currentTimeMillis())
            )
        }
    }

    /** From the summary: back to the start, ready for another phone. */
    fun tuneAnother() = viewModelScope.launch {
        if (_state.value.run?.connected == true) leave()
        _state.update { it.copy(phase = Phase.SETUP, run = null, snapshot = null, message = null) }
    }

    private fun debuggingName() = if (link == Link.USB) "USB debugging" else "Wireless debugging"

    /** Hangs up and goes back to the start without reconnecting by itself. */
    private suspend fun leave() {
        _state.value.snapshot?.device?.serial?.let { skipAutoConnect += it }
        if (link == Link.SELF) skipSelf = true
        watcher?.cancel()
        hangUpLink()
        _state.update {
            it.copy(phase = Phase.SETUP, snapshot = null, run = null, usb = if (it.usb == UsbStatus.WAITING_FOR_ALLOW) UsbStatus.READY else it.usb)
        }
    }

    // ---- Helpers ----

    private suspend fun shell(command: String): String {
        log("$ $command")
        return remoteShell(command)
    }

    private fun run(label: String, hint: String? = null, block: suspend () -> Unit) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label, busyHint = hint, message = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (t: Throwable) {
                // The stage it got to, e.g. reading the health check after connecting.
                val stage = _state.value.busy ?: label
                Log.w(TAG, "$stage failed", t)
                log("$stage failed: ${t.message}")
                message(Errors.explain(stage, t), isError = true)
                if (!linkConnected && _state.value.phase == Phase.CONNECTED) {
                    _state.update { it.copy(phase = Phase.SETUP, snapshot = null) }
                }
                if (_state.value.usb == UsbStatus.WAITING_FOR_ALLOW) _state.update { it.copy(usb = UsbStatus.READY) }
            } finally {
                _state.update { it.copy(busy = null, busyHint = null) }
            }
        }
    }

    /** Moves the busy banner on to the next part of a longer job. */
    private fun stage(label: String, hint: String? = null) =
        _state.update { it.copy(busy = label, busyHint = hint) }

    private fun message(text: String, isError: Boolean = false) =
        _state.update { it.copy(message = Message(text, isError)) }

    private fun log(line: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _state.update { it.copy(log = (it.log + "$time  $line").takeLast(60)) }
    }

    private fun loadPaired(): Set<String> = prefs.getStringSet("paired", emptySet()).orEmpty().toSet()

    private fun rememberPaired(serial: String) {
        val next = loadPaired() + serial
        prefs.edit().putStringSet("paired", next).apply()
        _state.update { it.copy(paired = next) }
    }

    companion object {
        private const val TAG = "aTuneup"

        const val CONNECTING_SELF = "Connecting to this phone"
        private const val CONNECTING_SELF_HINT = "Takes a few seconds"
        const val READING_SELF = "Checking this phone's health"

        /** The health check answers in a few seconds; this allows for a slow phone or network. */
        private const val PROBE_TIMEOUT_MS = 45_000L

        /** One part of the health check, e.g. the battery: normally well under a second. */
        private const val PART_TIMEOUT_MS = 15_000L

        /** The animation speed aTuneup sets: twice as fast, still smooth. */
        const val FAST = 0.5f
    }
}
