package com.pixeltune.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors

/** A wireless-debugging service another phone advertises on the Wi-Fi network. */
data class FoundService(
    val kind: Kind,
    /** mDNS name, e.g. "adb-1A2B3C4D5E-AbCdEf": the middle part is the phone's serial number. */
    val name: String,
    val host: String,
    val port: Int,
    /** For this phone's own services: its address on the Wi-Fi, to try if 127.0.0.1 doesn't work. */
    val ownAddress: String? = null
) {
    enum class Kind { PAIRING, CONNECT }

    val serial: String? get() = Regex("^adb-([^-]+)-").find(name)?.groupValues?.get(1)
}

/**
 * Finds other phones with wireless debugging on, over mDNS. Android advertises
 * `_adb-tls-pairing._tcp` while its "Pair device with pairing code" screen is open and
 * `_adb-tls-connect._tcp` whenever wireless debugging is on.
 *
 * Normally this phone's own services are ignored. With [ownOnly], only this phone's own are kept,
 * reached at 127.0.0.1, for tuning this phone itself.
 */
class Discovery(context: Context, private val ownOnly: Boolean = false) {
    private val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
    private val executor = Executors.newSingleThreadExecutor()
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val infoCallbacks = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private val _found = MutableStateFlow<List<FoundService>>(emptyList())
    val found: StateFlow<List<FoundService>> = _found.asStateFlow()

    fun start() {
        if (listeners.isNotEmpty()) return
        for (type in listOf(PAIRING_TYPE, CONNECT_TYPE)) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "Discovery of $serviceType failed: $errorCode")
                }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onServiceFound(info: NsdServiceInfo) = resolve(info)
                override fun onServiceLost(info: NsdServiceInfo) {
                    val kind = kindOf(info.serviceType) ?: return
                    _found.update { list -> list.filterNot { it.kind == kind && it.name == info.serviceName } }
                    if (Build.VERSION.SDK_INT >= 34) {
                        infoCallbacks.remove(key(info))?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
                    }
                }
            }
            listeners += listener
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stop() {
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        listeners.clear()
        if (Build.VERSION.SDK_INT >= 34) {
            infoCallbacks.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        }
        infoCallbacks.clear()
        synchronized(resolveQueue) {
            resolveQueue.clear()
            resolving = false
        }
        _found.value = emptyList()
    }

    private fun resolve(info: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= 34) {
            if (infoCallbacks.containsKey(key(info))) return
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                override fun onServiceUpdated(updated: NsdServiceInfo) = publish(updated, updated.hostAddresses)
                override fun onServiceLost() = Unit
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            infoCallbacks[key(info)] = callback
            nsd.registerServiceInfoCallback(info, executor, callback)
        } else {
            // Before Android 14 only one resolve can run at a time.
            synchronized(resolveQueue) {
                resolveQueue.addLast(info)
                if (resolving) return
                resolving = true
            }
            resolveNext()
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val next = synchronized(resolveQueue) {
            resolveQueue.removeFirstOrNull().also { if (it == null) resolving = false }
        } ?: return
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = resolveNext()
            override fun onServiceResolved(info: NsdServiceInfo) {
                publish(info, listOfNotNull(info.host))
                resolveNext()
            }
        })
    }

    private fun publish(info: NsdServiceInfo, addresses: List<InetAddress>) {
        val kind = kindOf(info.serviceType) ?: return
        val own = ownAddresses()
        var ownAddress: String? = null
        val host = if (ownOnly) {
            val mine = addresses.filter { it.hostAddress?.substringBefore('%') in own }
                .sortedBy { if (it is Inet4Address) 0 else 1 }
            if (mine.isEmpty()) return
            ownAddress = mine.first().hostAddress?.substringBefore('%')
            LOCALHOST
        } else {
            val address = addresses.filter { it.hostAddress?.substringBefore('%') !in own }
                .sortedBy { if (it is Inet4Address) 0 else 1 }
                .firstOrNull() ?: return
            address.hostAddress?.substringBefore('%') ?: return
        }
        val service = FoundService(kind, info.serviceName, host, info.port, ownAddress)
        _found.update { list ->
            list.filterNot { it.kind == kind && it.name == service.name } + service
        }
    }

    private fun kindOf(type: String?): FoundService.Kind? = when {
        type == null -> null
        type.contains("adb-tls-pairing") -> FoundService.Kind.PAIRING
        type.contains("adb-tls-connect") -> FoundService.Kind.CONNECT
        else -> null
    }

    private fun key(info: NsdServiceInfo) = "${info.serviceType}/${info.serviceName}"

    private fun ownAddresses(): Set<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .mapNotNull { it.hostAddress?.substringBefore('%') }
            .toSet()
    }.getOrDefault(emptySet())

    companion object {
        private const val TAG = "aTuneupDiscovery"
        /** This phone's own adbd, as seen from an app on it. */
        const val LOCALHOST = "127.0.0.1"
        const val PAIRING_TYPE = "_adb-tls-pairing._tcp"
        const val CONNECT_TYPE = "_adb-tls-connect._tcp"
    }
}
