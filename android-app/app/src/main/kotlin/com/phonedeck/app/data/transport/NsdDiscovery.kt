package com.phonedeck.app.data.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DiscoveredMac(
    val name: String,
    val host: String,
    val port: Int,
    val isUsb: Boolean = false
) {
    val endpointKey: String get() = "$host:$port"
}

/**
 * Discovers PhoneDeck macOS daemons advertising `_phonedeck._tcp.` on local Wi-Fi via Android NsdManager.
 */
class NsdDiscovery(context: Context) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private val _discovered = MutableStateFlow<List<DiscoveredMac>>(emptyList())
    val discovered: StateFlow<List<DiscoveredMac>> = _discovered.asStateFlow()

    private var activeListener: NsdManager.DiscoveryListener? = null
    private val serviceCallbacks = mutableMapOf<String, NsdManager.ServiceInfoCallback>()

    fun start() {
        val manager = nsdManager ?: return
        if (activeListener != null) return

        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stop()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                activeListener = null
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) {
                activeListener = null
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveService(manager, serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val lostName = serviceInfo.serviceName
                _discovered.update { list -> list.filterNot { it.name == lostName } }
            }
        }
        activeListener = listener
        runCatching {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stop() {
        val manager = nsdManager ?: return
        activeListener?.let { listener ->
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        activeListener = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            serviceCallbacks.values.forEach { cb ->
                runCatching { manager.unregisterServiceInfoCallback(cb) }
            }
            serviceCallbacks.clear()
        }
    }

    private fun resolveService(manager: NsdManager, serviceInfo: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val key = serviceInfo.serviceName
            if (serviceCallbacks.containsKey(key)) return
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                override fun onServiceUpdated(info: NsdServiceInfo) {
                    val host = info.hostAddresses.firstOrNull { it.address.size == 4 }?.hostAddress
                        ?: info.hostAddresses.firstOrNull()?.hostAddress
                        ?: return
                    upsert(DiscoveredMac(name = info.serviceName, host = host, port = info.port))
                }
                override fun onServiceLost() {
                    _discovered.update { list -> list.filterNot { it.name == key } }
                }
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            serviceCallbacks[key] = callback
            runCatching {
                manager.registerServiceInfoCallback(serviceInfo, callbackExecutor, callback)
            }
        } else {
            @Suppress("DEPRECATION")
            manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress ?: return
                    upsert(DiscoveredMac(name = info.serviceName, host = host, port = info.port))
                }
            })
        }
    }

    private fun upsert(mac: DiscoveredMac) {
        _discovered.update { current ->
            val filtered = current.filterNot { it.name == mac.name || it.endpointKey == mac.endpointKey }
            filtered + mac
        }
    }

    companion object {
        private const val SERVICE_TYPE = "_phonedeck._tcp."
    }
}
