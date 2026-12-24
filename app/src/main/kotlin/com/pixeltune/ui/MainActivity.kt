package com.pixeltune.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixeltune.remind.Reminder
import com.pixeltune.tune.ManualTip
import com.pixeltune.tune.Plan

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()
    private val needsNetworkPermission = mutableStateOf(false)

    private val requestNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        needsNetworkPermission.value = !granted
        if (granted) vm.startDiscovery()
    }

    /** Asked for just before pairing this phone with itself: the code is typed into a notification. */
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        beginSelfPairing()
    }

    private fun startSelfPairing() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else beginSelfPairing()
    }

    private fun beginSelfPairing() {
        val canNotify = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (canNotify) {
            vm.startSelfPairing()
            openDeveloperOptions(this)
        } else {
            vm.notice(
                "Without notifications, type the code into aTuneup instead: open Settings and aTuneup side by side " +
                    "in split screen, then tap Pair device with pairing code."
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent {
            PixelTuneTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                CompositionLocalProvider(LocalThisForm provides ThisDevice.form(this)) {
                    Screen(
                        state = state,
                        needsNetworkPermission = needsNetworkPermission.value,
                        onAllowNetwork = { requestNetwork.launch(LOCAL_NETWORK) },
                        onStartSelfPairing = ::startSelfPairing,
                        onReminder = ::setReminder,
                        vm = vm
                    )
                }
            }
        }
        if (savedInstanceState == null) handleShortcut(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.startUsb()
        if (hasNetworkPermission()) {
            vm.startDiscovery()
        } else {
            // Only needed for Wi-Fi: asked for when someone opens "Use Wi-Fi instead".
            needsNetworkPermission.value = true
        }
    }

    override fun onStop() {
        vm.stopDiscovery()
        vm.stopUsb()
        super.onStop()
    }

    /** Android 17 asks before an app may reach other devices on the Wi-Fi. */
    private fun hasNetworkPermission(): Boolean =
        Build.VERSION.SDK_INT < 37 ||
            ContextCompat.checkSelfPermission(this, LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    /** Opened from the Quick Settings tile or the monthly reminder: tune this phone. */
    private fun handleShortcut(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_TUNE_SELF, false) == true) {
            intent.removeExtra(EXTRA_TUNE_SELF)
            vm.tuneSelfFromShortcut()
            if (needsNetworkPermission.value) requestNetwork.launch(LOCAL_NETWORK)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcut(intent)
    }

    /** Turning the monthly reminder on asks for notifications first, where Android needs that. */
    private val requestReminderNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.setReminder(granted)
        if (!granted) vm.notice("The reminder needs notifications. Allow them for aTuneup in Settings to use it.")
    }

    private fun setReminder(on: Boolean) {
        if (on && !Reminder.canNotify(this) && Build.VERSION.SDK_INT >= 33) {
            requestReminderNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else vm.setReminder(on)
    }

    companion object {
        /** Intent extra: open ready to tune this phone. */
        const val EXTRA_TUNE_SELF = "com.pixeltune.TUNE_SELF"
        private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}

/** Which screen is showing; each one slides in with its own entrance. */
private enum class Screen { SETUP, PLAN, RUN, DONE }

@Composable
private fun Screen(
    state: UiState,
    needsNetworkPermission: Boolean,
    onAllowNetwork: () -> Unit,
    onStartSelfPairing: () -> Unit,
    onReminder: (Boolean) -> Unit,
    vm: AppViewModel
) {
    val snapshot = state.snapshot
    val run = state.run
    val screen = when {
        state.phase == Phase.DONE && run != null -> Screen.DONE
        state.phase == Phase.RUNNING && run != null -> Screen.RUN
        state.phase == Phase.CONNECTED && snapshot != null -> Screen.PLAN
        else -> Screen.SETUP
    }
    val reduced = LocalReducedMotion.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val onCopyDetails = { copyDetails(context, vm.details()) }
    val onTip: (ManualTip) -> Unit = { tip ->
        tip.shortcut?.let { shortcut ->
            if (state.link == Link.SELF) {
                runCatching { context.startActivity(android.content.Intent(shortcut.action)) }
                    .onFailure { vm.openOnPhone(shortcut) }
            } else vm.openOnPhone(shortcut)
        }
    }
    AppScaffold {
        Reveal(state.busy != null) {
            Column(Modifier.padding(bottom = 12.dp)) { BusyBanner(state.busy.orEmpty(), state.busyHint) }
        }
        Reveal(state.message != null) {
            state.message?.let { Column(Modifier.padding(bottom = 12.dp)) { MessageBanner(it, vm::dismissMessage, onCopyDetails) } }
        }
        AnimatedContent(
            targetState = screen,
            transitionSpec = {
                if (reduced) fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                else (fadeIn(tween(320, delayMillis = 80)) + slideInVertically(Motion.sheet(reduced)) { it / 12 }) togetherWith
                    fadeOut(tween(160))
            },
            label = "screen"
        ) { target ->
            ProvideEntrance(target) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (target) {
                        Screen.DONE -> run?.let { r ->
                            DoneContent(
                                r, snapshot?.let(Plan::tips).orEmpty(), vm::tuneAnother, onCopyDetails, onTip,
                                reminderOn = state.reminderOn, onReminder = onReminder
                            )
                        }
                        Screen.RUN -> run?.let { r -> RunContent(r, vm::stop) }
                        Screen.PLAN -> snapshot?.let { s ->
                            PlanContent(
                                state, s,
                                onStart = vm::start,
                                onDisconnect = { vm.disconnect() },
                                onUndo = vm::restoreOriginals,
                                onTip = onTip
                            )
                        }
                        Screen.SETUP -> SetupContent(
                            state = state,
                            onPair = vm::pair,
                            onConnect = vm::connect,
                            onConnectManual = vm::connectManual,
                            onConnectUsb = { vm.connectUsb() },
                            needsNetworkPermission = needsNetworkPermission,
                            onAllowNetwork = onAllowNetwork,
                            onWifiOpened = { if (needsNetworkPermission) onAllowNetwork() },
                            onTarget = { t ->
                                vm.setTarget(t)
                                if (t == Target.SELF && needsNetworkPermission) onAllowNetwork()
                            },
                            onStartSelfPairing = onStartSelfPairing,
                            onPairSelf = { vm.pairSelf(it) },
                            onConnectSelf = vm::connectSelf,
                            onClearHistory = vm::clearHistory,
                            onReminder = onReminder
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AppScaffold(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val wide = maxWidth >= WideFrom
        CompositionLocalProvider(LocalWide provides wide) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = if (wide) 24.dp else 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(Modifier.widthIn(max = if (wide) TwoColumnWidth else OneColumnWidth).fillMaxWidth()) {
                    content()
                    Spacer(Modifier.height(20.dp))
                    AppsbyAdamSignoff()
                }
            }
        }
    }
}
