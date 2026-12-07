package com.pixeltune.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
                Screen(
                    state = state,
                    needsNetworkPermission = needsNetworkPermission.value,
                    onAllowNetwork = { requestNetwork.launch(LOCAL_NETWORK) },
                    onStartSelfPairing = ::startSelfPairing,
                    vm = vm
                )
            }
        }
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

    private companion object {
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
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
    AppScaffold {
        Reveal(state.busy != null) {
            Column(Modifier.padding(bottom = 12.dp)) { BusyBanner(state.busy.orEmpty(), state.busyHint) }
        }
        Reveal(state.message != null) {
            state.message?.let { Column(Modifier.padding(bottom = 12.dp)) { MessageBanner(it, vm::dismissMessage) } }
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
                        Screen.DONE -> run?.let { r -> DoneContent(r, snapshot?.let(Plan::tips).orEmpty(), vm::tuneAnother) }
                        Screen.RUN -> run?.let { r -> RunContent(r, vm::stop) }
                        Screen.PLAN -> snapshot?.let { s ->
                            PlanContent(
                                state, s,
                                onStart = vm::start,
                                onDisconnect = { vm.disconnect() },
                                onUndo = vm::restoreOriginals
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
                            onConnectSelf = vm::connectSelf
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AppScaffold(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        content()
        Spacer(Modifier.height(20.dp))
        AppsbyAdamSignoff()
    }
}
