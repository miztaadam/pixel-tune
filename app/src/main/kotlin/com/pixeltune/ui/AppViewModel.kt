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
import com.pixeltune.tune.Afterwards
import com.pixeltune.tune.Brand
import com.pixeltune.tune.Capabilities
import com.pixeltune.tune.Support
import com.pixeltune.tune.Estimates
import com.pixeltune.tune.Fixes
import com.pixeltune.tune.OptimizeJob
import com.pixeltune.tune.Originals
import com.pixeltune.tune.Probe
import com.pixeltune.tune.Snapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Phase { SETUP, CONNECTING, CONNECTED }

/** How tthe phone reaches the one being tuned. */
enum class Link { USB, WIFI }

/** What's on the end of the USB cable, as far as tthe phone can tell. */
enum class UsbStatus {
    /** Nothing plugged in, or tthe phone isn't the USB host. */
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
    /** Whether caches were cleared this visit, for the checklist. */
    val cachesCleared: Boolean = false,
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
    private val originals = Originals(app)
    private val prefs = app.getSharedPreferences("devices", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(UiState(paired = loadPaired()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** Serials the user disconnected from this visit, so auto-connect doesn't reconnect at once. */
    private val skipAutoConnect = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            discovery.found.collect { found ->
                _state.update { it.copy(found = found) }
                autoConnect(found)
            }
        }
    }

    fun startDiscovery() = discovery.start()
    fun stopDiscovery() = discovery.stop()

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
        if (s.busy == null && phone.deviceName !in skipUsb) connectUsb()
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

    private suspend fun remoteShell(command: String): String =
        if (link == Link.USB) usbAdb.shell(command) else adb.shell(command)

    private val linkConnected: Boolean
        get() = if (link == Link.USB) usbAdb.isConnected else adb.isConnected

    private suspend fun hangUpLink() = if (link == Link.USB) usbAdb.hangUp() else adb.hangUp()

    /** For commands that end the connection: don't wait long for an answer that won't come. */
    private suspend fun lastWords(command: String) {
        withTimeoutOrNull(5_000) { runCatching { remoteShell(command) } }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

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
        if (s.phase != Phase.SETUP || s.busy != null || s.usb != UsbStatus.NOTHING) return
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
                "Disconnected. Optimizing carries on on the phone by itself. ${debuggingName()} stays on " +
                    "until it's turned off there, or you reconnect and tap Finish."
            )
        }
    }

    // ---- Reading ----

    fun refresh() = run("Checking the phone", "Takes a few seconds") { readSnapshot() }

    private suspend fun readSnapshot() {
        val read = Probe.parse(remoteShell(Probe.SCRIPT))
        val snapshot = read.copy(optimize = read.optimize?.copy(readAtMs = System.currentTimeMillis()))
        _state.update {
            it.copy(snapshot = snapshot, canRestoreOriginals = originals.has(snapshot.device.serial))
        }
        if (snapshot.optimize?.state == OptimizeJob.State.RUNNING) watchOptimize()
    }

    /** Reads just the optimization status and stores it. */
    private suspend fun readOptimize(): OptimizeJob? {
        val job = Probe.parseOptimize(remoteShell(Probe.optimizeScript()))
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

    // ---- Fixes ----

    fun setAnimations(scale: Float) = fix("Changing animations", "Instant") { serial, snapshot ->
        originals.saveIfMissing(serial, snapshot.settings)
        checkAllowed(shell(Fixes.setAnimations(scale)), snapshot)
        // Some brands accept the command but quietly ignore it: read it back to be sure.
        val now = shell(Fixes.readAnimations()).lines().filter { it.isNotBlank() }.map { Probe.settingFloat(it) ?: 1f }
        if (now.size == 3 && now.any { it != scale }) throw BlockedByPhone(snapshot.device.brand)
        message(
            when (scale) {
                0f -> "Animations are off."
                1f -> "Animations are back to normal speed."
                else -> "Animations now run at ${scale}× speed."
            }
        )
    }

    fun setAlwaysMaxRefresh(on: Boolean) = fix("Changing refresh rate", "Instant") { serial, snapshot ->
        val settings = snapshot.settings
        if (on) {
            originals.saveIfMissing(serial, settings)
            checkAllowed(shell(Fixes.alwaysMaxRefresh(settings.maxRefreshRate)), snapshot)
            message("The screen now stays at ${settings.maxRefreshRate.toInt()} Hz.")
        } else {
            val saved = originals.get(serial)
            checkAllowed(
                shell(
                    listOf(
                        Fixes.restore("system", Fixes.PEAK, saved?.peak ?: settings.maxRefreshRate),
                        Fixes.restore("system", Fixes.MIN, saved?.min)
                    ).joinToString("; ")
                ),
                snapshot
            )
            message("The screen changes refresh rate on its own again.")
        }
    }

    /**
     * Starts optimizing on the phone, where it runs by itself. Once the phone reports it has started,
     * tthe phone is no longer needed for it.
     */
    fun compileApps() = fix("Starting app optimization", "Takes a few seconds. Stay connected until it says it has started") { _, snapshot ->
        val support = Capabilities.optimize(snapshot)
        if (support !is Support.Available) {
            message((support as? Support.NotNeeded)?.why ?: (support as? Support.Unavailable)?.why ?: "Not available on tthe phone.")
            return@fix
        }
        val out = shell(Fixes.startOptimize())
        if (!out.contains("launched")) error("The phone didn't start it: ${out.trim().take(200)}")
        // Wait for the script to report in, so we only say "you can disconnect" once it's true.
        val job = withTimeoutOrNull(8_000) {
            var job: OptimizeJob? = null
            while (job == null) {
                delay(700)
                job = readOptimize()
            }
            job
        } ?: error("It didn't start on the phone. Try again.")
        val estimate = estimateFor(snapshot)
        log("Optimizing started on the phone")
        if (job.state == OptimizeJob.State.RUNNING) {
            message(
                "Optimizing is running on the phone now: usually ${estimate.text}. You can " +
                    (if (link == Link.USB) "unplug the cable" else "disconnect") + " whenever you like; it carries " +
                    "on by itself. To leave now, tap \"Finish when it's done\" below."
            )
            watchOptimize()
        } else {
            announceOptimizeEnd(job)
        }
    }

    fun clearCaches() = fix("Clearing app caches", "Usually under a minute. Stay connected") { _, before ->
        val out = shell(Fixes.CLEAR_CACHES)
        if (listOf("Unknown command", "usage:", "Error", "Exception").any { out.contains(it, true) }) {
            checkAllowed(out, before)
            message("Tthe phone can't clear every app's cache at once. Its own cleaner app, or Settings → Storage, can.", isError = true)
            return@fix
        }
        readSnapshot()
        val after = _state.value.snapshot ?: return@fix
        val freedKb = after.health.storageFreeKb - before.health.storageFreeKb
        _state.update { it.copy(cachesCleared = true) }
        message(
            if (freedKb > 0) "Cleared ${Format.size(freedKb)} of app caches."
            else "App caches were already small. Nothing much to clear."
        )
    }

    fun restoreOriginals() = fix("Putting settings back", "Instant") { serial, _ ->
        val saved = originals.get(serial) ?: return@fix
        checkAllowed(shell(originals.restoreScript(saved)), _state.value.snapshot ?: return@fix)
        originals.clear(serial)
        message("Animations and refresh rate are back to how they were.")
    }

    fun restart() = run("Restarting the phone", "Takes about a minute on the phone") {
        lastWords(Fixes.RESTART)
        log("Restart sent")
        leave()
        message(
            "The phone is restarting: about a minute. You're done; the changes stay, and debugging is off" +
                (if (link == Link.USB) ", so you can unplug." else ".")
        )
    }

    fun finish() = run("Finishing", "Instant") {
        lastWords(Fixes.TURN_OFF_DEBUGGING)
        log("Debugging turned off")
        leave()
        message(
            "Done. Debugging is off on the phone, and the changes stay." +
                if (link == Link.USB) " You can unplug." else ""
        )
    }

    private fun debuggingName() = if (link == Link.USB) "USB debugging" else "Wireless debugging"

    /**
     * Hands the end over to the other phone: when optimizing finishes there, it turns off wireless
     * debugging (and restarts, if asked) by itself. Tthe phone disconnects straight away.
     */
    fun finishWhenDone(restart: Boolean) = run("Handing over to the phone", "Takes a few seconds") {
        val afterwards = if (restart) Afterwards.RESTART else Afterwards.TURN_OFF
        val snapshot = _state.value.snapshot
        val out = shell(Fixes.whenOptimizeDone(afterwards))
        if (out.contains("already")) {
            // It finished while we were asking: do it now instead.
            lastWords(if (restart) Fixes.RESTART else Fixes.TURN_OFF_DEBUGGING)
            leave()
            message(
                if (restart) "Optimizing had just finished, so the phone is restarting now. You're done."
                else "Optimizing had just finished. Debugging is off on the phone. You're done."
            )
            return@run
        }
        log("The phone will ${if (restart) "restart" else "turn off debugging"} when optimizing finishes")
        val left = snapshot?.let { s ->
            s.optimize?.let { Estimates.remaining(estimateFor(s), it.elapsedSeconds(System.currentTimeMillis())) }
        }
        val usb = link == Link.USB
        leave()
        message(
            "All set" + (if (usb) ": unplug the cable and put your phone away." else ", you can put your phone away.") +
                " The phone finishes optimizing on its own" +
                (left?.let { " (${it.replaceFirstChar(Char::lowercase)})" } ?: "") + ", then " +
                (if (restart) "restarts and turns off debugging." else "turns off debugging.") +
                " It can be used as normal meanwhile."
        )
    }

    /** Hangs up and goes back to the start without reconnecting by itself. */
    private suspend fun leave() {
        _state.value.snapshot?.device?.serial?.let { skipAutoConnect += it }
        watcher?.cancel()
        hangUpLink()
        _state.update {
            it.copy(phase = Phase.SETUP, snapshot = null, cachesCleared = false, usb = if (it.usb == UsbStatus.WAITING_FOR_ALLOW) UsbStatus.READY else it.usb)
        }
    }

    private fun estimateFor(snapshot: Snapshot): Estimates.Minutes = Companion.estimateFor(snapshot)

    // ---- Helpers ----

    private suspend fun shell(command: String): String {
        log("$ $command")
        return remoteShell(command)
    }

    private fun fix(label: String, hint: String?, block: suspend (serial: String, snapshot: Snapshot) -> Unit) = run(label, hint) {
        val snapshot = _state.value.snapshot ?: run { readSnapshot(); _state.value.snapshot } ?: return@run
        block(snapshot.device.serial, snapshot)
        readSnapshot()
    }

    private fun run(label: String, hint: String? = null, block: suspend () -> Unit) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label, busyHint = hint, message = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (t: Throwable) {
                Log.w(TAG, "$label failed", t)
                log("$label failed: ${t.message}")
                message(Errors.explain(label, t), isError = true)
                if (!linkConnected && _state.value.phase == Phase.CONNECTED) {
                    _state.update { it.copy(phase = Phase.SETUP, snapshot = null) }
                }
                if (_state.value.usb == UsbStatus.WAITING_FOR_ALLOW) _state.update { it.copy(usb = UsbStatus.READY) }
            } finally {
                _state.update { it.copy(busy = null, busyHint = null) }
            }
        }
    }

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
        private const val TAG = "PixelTune"

        /** How long optimizing should take on tthe phone. */
        fun estimateFor(snapshot: Snapshot): Estimates.Minutes {
            val ageDays = if (snapshot.device.buildDateUtc > 0)
                (System.currentTimeMillis() / 1000 - snapshot.device.buildDateUtc) / 86_400 else Long.MAX_VALUE
            return Estimates.optimize(snapshot.apps.user, recentUpdate = ageDays < 45)
        }
    }
}
