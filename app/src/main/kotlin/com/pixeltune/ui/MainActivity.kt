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

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()
    private val needsNetworkPermission = mutableStateOf(false)

    private val requestNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        needsNetworkPermission.value = !granted
        if (granted) vm.startDiscovery()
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

@Composable
private fun Screen(
    state: UiState,
    needsNetworkPermission: Boolean,
    onAllowNetwork: () -> Unit,
    vm: AppViewModel
) {
    AppScaffold {
        state.busy?.let { BusyBanner(it, state.busyHint) }
        state.message?.let { MessageBanner(it, vm::dismissMessage) }
        val snapshot = state.snapshot
        if (state.phase == Phase.CONNECTED && snapshot != null) {
            DashboardContent(
                state, snapshot,
                DashboardActions(
                    refresh = vm::refresh,
                    disconnect = { vm.disconnect() },
                    setAnimations = vm::setAnimations,
                    setAlwaysMaxRefresh = vm::setAlwaysMaxRefresh,
                    compileApps = vm::compileApps,
                    clearCaches = vm::clearCaches,
                    restoreOriginals = vm::restoreOriginals,
                    restart = vm::restart,
                    finish = vm::finish,
                    finishWhenDone = vm::finishWhenDone
                )
            )
        } else {
            SetupContent(
                state = state,
                onPair = vm::pair,
                onConnect = vm::connect,
                onConnectManual = vm::connectManual,
                onConnectUsb = { vm.connectUsb() },
                needsNetworkPermission = needsNetworkPermission,
                onAllowNetwork = onAllowNetwork,
                onWifiOpened = { if (needsNetworkPermission) onAllowNetwork() }
            )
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        content()
        AppsbyAdamSignoff()
    }
}
