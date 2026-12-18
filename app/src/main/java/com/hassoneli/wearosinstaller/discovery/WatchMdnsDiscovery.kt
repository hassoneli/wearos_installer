package com.hassoneli.wearosinstaller.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Live mDNS/NSD discovery for remote Wear OS ADB services on the local Wi-Fi network.
 *
 * Unlike libadb-android's built-in AdbMdns (which filters exclusively for localhost/phone IPs),
 * this scanner explicitly excludes the phone's own IPs and tracks all 3 ADB service types
 * simultaneously so random pairing and connect ports on Wear OS 4/5 appear automatically.
 */
class WatchMdnsDiscovery(context: Context) {

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val lock = Any()
    private val executor = Executors.newSingleThreadExecutor()

    private val discoveredMap = ConcurrentHashMap<String, DiscoveredService>()
    private val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val api34Callbacks = ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()

    // Serialized resolve queue for API < 34 where NsdManager allows only one resolve at a time.
    private val resolveQueue = ArrayDeque<Pair<AdbServiceKind, NsdServiceInfo>>()
    private var resolveInFlight = false

    private var multicastLock: WifiManager.MulticastLock? = null
    private var running = false

    private val _watches = MutableStateFlow<List<DiscoveredWatch>>(emptyList())
    val watches: StateFlow<List<DiscoveredWatch>> = _watches.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    fun start() {
        synchronized(lock) {
            if (running) return
            running = true
            _isScanning.value = true
            acquireMulticastLock()

            for (kind in AdbServiceKind.entries) {
                val listener = createDiscoveryListener(kind)
                activeListeners.add(listener)
                runCatching {
                    nsdManager.discoverServices(
                        kind.serviceType,
                        NsdManager.PROTOCOL_DNS_SD,
                        listener,
                    )
                }.onFailure { err ->
                    Log.w(TAG, "Failed to start discovery for ${kind.serviceType}", err)
                }
            }
        }
    }

    fun restart() {
        stop()
        discoveredMap.clear()
        emitWatches()
        start()
    }

    fun stop() {
        synchronized(lock) {
            if (!running) return
            running = false
            _isScanning.value = false

            for (listener in activeListeners) {
                runCatching { nsdManager.stopServiceDiscovery(listener) }
            }
            activeListeners.clear()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                for (cb in api34Callbacks.values) {
                    runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
                }
                api34Callbacks.clear()
            }

            resolveQueue.clear()
            resolveInFlight = false
            releaseMulticastLock()
        }
    }

    private fun acquireMulticastLock() {
        runCatching {
            val existing = multicastLock
            if (existing != null && existing.isHeld) return
            val created = wifiManager?.createMulticastLock("WearOSInstallerMdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = created
        }.onFailure {
            Log.w(TAG, "Could not acquire Wi-Fi multicast lock", it)
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            multicastLock?.let {
                if (it.isHeld) it.release()
            }
        }
        multicastLock = null
    }

    private fun createDiscoveryListener(kind: AdbServiceKind): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                Log.w(TAG, "Start discovery failed for $serviceType: code=$errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {
                Log.w(TAG, "Stop discovery failed for $serviceType: code=$errorCode")
            }

            override fun onDiscoveryStarted(serviceType: String?) {
                Log.d(TAG, "Discovery started for $serviceType")
            }

            override fun onDiscoveryStopped(serviceType: String?) {
                Log.d(TAG, "Discovery stopped for $serviceType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!running) return
                val key = serviceKey(kind, serviceInfo.serviceName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    registerApi34Callback(kind, key, serviceInfo)
                } else {
                    enqueueLegacyResolve(kind, serviceInfo)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val key = serviceKey(kind, serviceInfo.serviceName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    api34Callbacks.remove(key)?.let { cb ->
                        runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
                    }
                }
                if (discoveredMap.remove(key) != null) {
                    emitWatches()
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerApi34Callback(
        kind: AdbServiceKind,
        key: String,
        serviceInfo: NsdServiceInfo,
    ) {
        if (api34Callbacks.containsKey(key)) return
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                api34Callbacks.remove(key)
                Log.w(TAG, "ServiceInfoCallback registration failed ($key): code=$errorCode")
            }

            override fun onServiceUpdated(updated: NsdServiceInfo) {
                if (!running) return
                val preferredAddress = pickPreferredAddress(updated.hostAddresses) ?: return
                handleResolvedAddress(kind, updated.serviceName, preferredAddress, updated.port)
            }

            override fun onServiceLost() {
                if (discoveredMap.remove(key) != null) {
                    emitWatches()
                }
            }

            override fun onServiceInfoCallbackUnregistered() {
                api34Callbacks.remove(key)
            }
        }

        api34Callbacks[key] = callback
        runCatching {
            nsdManager.registerServiceInfoCallback(serviceInfo, executor, callback)
        }.onFailure { err ->
            api34Callbacks.remove(key)
            Log.w(TAG, "registerServiceInfoCallback error for $key", err)
        }
    }

    @Suppress("DEPRECATION")
    private fun enqueueLegacyResolve(kind: AdbServiceKind, serviceInfo: NsdServiceInfo) {
        synchronized(lock) {
            if (!running) return
            resolveQueue.addLast(kind to serviceInfo)
            drainLegacyResolveQueueLocked()
        }
    }

    @Suppress("DEPRECATION")
    private fun drainLegacyResolveQueueLocked() {
        if (!running || resolveInFlight || resolveQueue.isEmpty()) return
        val (kind, info) = resolveQueue.removeFirst()
        resolveInFlight = true
        runCatching {
            nsdManager.resolveService(
                info,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        Log.w(TAG, "Resolve failed for ${serviceInfo.serviceName}: code=$errorCode")
                        synchronized(lock) {
                            resolveInFlight = false
                            drainLegacyResolveQueueLocked()
                        }
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val hostAddr = resolved.host
                        if (hostAddr != null) {
                            handleResolvedAddress(kind, resolved.serviceName, hostAddr, resolved.port)
                        }
                        synchronized(lock) {
                            resolveInFlight = false
                            drainLegacyResolveQueueLocked()
                        }
                    }
                },
            )
        }.onFailure { err ->
            Log.w(TAG, "resolveService exception", err)
            resolveInFlight = false
            drainLegacyResolveQueueLocked()
        }
    }

    private fun handleResolvedAddress(
        kind: AdbServiceKind,
        serviceName: String,
        address: InetAddress,
        port: Int,
    ) {
        if (port !in 1..65535) return
        val host = address.hostAddress?.substringBefore('%') ?: return
        if (isLocalPhoneAddress(host)) {
            // Ignore this phone's own wireless debugging daemon so users only see remote watches
            return
        }
        val key = serviceKey(kind, serviceName)
        discoveredMap[key] = DiscoveredService(
            serviceName = serviceName,
            kind = kind,
            host = host,
            port = port,
            discoveredAtMs = System.currentTimeMillis(),
        )
        emitWatches()
    }

    private fun pickPreferredAddress(addresses: List<InetAddress>): InetAddress? {
        if (addresses.isEmpty()) return null
        return addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?: addresses.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?: addresses.firstOrNull { !it.isLoopbackAddress }
    }

    private fun isLocalPhoneAddress(candidateHost: String): Boolean {
        if (candidateHost == "127.0.0.1" || candidateHost == "::1") return true
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement().hostAddress?.substringBefore('%')
                    if (addr == candidateHost) return true
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun emitWatches() {
        _watches.value = WatchDiscoveryGrouping.groupByHost(discoveredMap.values)
    }

    private fun serviceKey(kind: AdbServiceKind, serviceName: String): String =
        "${kind.name}:$serviceName"

    companion object {
        private const val TAG = "WatchMdnsDiscovery"
    }
}
