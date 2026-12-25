package io.sealdrop.app.lan

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import io.sealdrop.app.security.VaultInboxEntry
import io.sealdrop.app.security.VaultPairedTarget
import io.sealdrop.core.crypto.LanBeaconCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.ArrayDeque

data class LanPeerEndpoint(
    val inboxId: String,
    val host: String,
    val port: Int,
    val serviceName: String,
    val lastSeenMs: Long,
)

/**
 * Privacy-preserving LAN discovery using NsdManager (`_sealdrop._tcp.`) with rotating HMAC tags.
 * Zero cleartext PII is broadcast. Strictly API 26 compatible (uses legacy resolveService).
 */
class LanDiscoveryManager(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val lock = Any()
    private val _nearbyDevices = MutableStateFlow<Map<String, LanPeerEndpoint>>(emptyMap())
    val nearbyDevices: StateFlow<Map<String, LanPeerEndpoint>> = _nearbyDevices.asStateFlow()

    private var multicastLock: WifiManager.MulticastLock? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var rotationJob: Job? = null

    private var enabled: Boolean = false
    private var ownInbox: VaultInboxEntry? = null
    private var listenPort: Int? = null
    private var pairedTargets: List<VaultPairedTarget> = emptyList()

    private var advertisedServiceName: String? = null
    private var advertisedBucket: Long? = null
    private var advertisedPort: Int? = null
    private var advertisedFingerprint: String? = null
    private var isDiscovering: Boolean = false

    private val discoveredServices = LinkedHashMap<String, NsdServiceInfo>()
    private val pendingResolves = ArrayDeque<Pair<NsdServiceInfo, String>>()
    private var resolveInFlight: Boolean = false

    fun updateState(
        enabled: Boolean,
        ownInbox: VaultInboxEntry?,
        listenPort: Int?,
        pairedTargets: List<VaultPairedTarget>,
    ) {
        val (shouldRun, pairedChanged) = synchronized(lock) {
            val prevPairedKeys = this.pairedTargets.map { it.inboxId to it.fingerprint }
            val nextPairedKeys = pairedTargets.map { it.inboxId to it.fingerprint }
            this.enabled = enabled
            this.ownInbox = ownInbox
            this.listenPort = listenPort
            this.pairedTargets = pairedTargets
            enabled to (prevPairedKeys != nextPairedKeys)
        }
        if (!shouldRun) {
            stop()
            return
        }
        if (nsdManager == null) return
        ensureRotationLoop()
        if (!isLocalNetworkConnected()) {
            stopDiscoveryAndRegistrationLocked(clearPeers = true)
            return
        }
        acquireMulticastLock()
        ensureDiscovery()
        ensureRegistration()
        if (pairedChanged) {
            pruneUnpairedPeers()
            rematchCachedServices()
        }
    }

    fun stop() {
        rotationJob?.cancel()
        rotationJob = null
        stopDiscoveryAndRegistrationLocked(clearPeers = true)
        releaseMulticastLock()
    }

    private fun stopDiscoveryAndRegistrationLocked(clearPeers: Boolean) {
        val mgr = nsdManager
        val reg = synchronized(lock) {
            discoveredServices.clear()
            pendingResolves.clear()
            resolveInFlight = false
            advertisedServiceName = null
            advertisedBucket = null
            advertisedPort = null
            advertisedFingerprint = null
            val r = registrationListener
            registrationListener = null
            r
        }
        if (mgr != null && reg != null) {
            runCatching { mgr.unregisterService(reg) }
        }
        val disc = synchronized(lock) {
            isDiscovering = false
            val d = discoveryListener
            discoveryListener = null
            d
        }
        if (mgr != null && disc != null) {
            runCatching { mgr.stopServiceDiscovery(disc) }
        }
        if (clearPeers) {
            _nearbyDevices.value = emptyMap()
        }
    }

    private fun acquireMulticastLock() {
        val wm = wifiManager ?: return
        synchronized(lock) {
            if (multicastLock?.isHeld == true) return
            runCatching {
                val ml = multicastLock ?: wm.createMulticastLock("sealdrop_lan_mdns").apply {
                    setReferenceCounted(false)
                }
                multicastLock = ml
                ml.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        synchronized(lock) {
            val ml = multicastLock ?: return
            runCatching {
                if (ml.isHeld) ml.release()
            }
            multicastLock = null
        }
    }

    private fun isLocalNetworkConnected(): Boolean {
        val cm = connectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun ensureRotationLoop() {
        if (rotationJob?.isActive == true) return
        rotationJob = scope.launch {
            while (isActive) {
                delay(ROTATION_CHECK_MS)
                val active = synchronized(lock) { enabled }
                if (!active) break
                if (!isLocalNetworkConnected()) {
                    stopDiscoveryAndRegistrationLocked(clearPeers = true)
                    continue
                }
                acquireMulticastLock()
                ensureDiscovery()
                ensureRegistration()
                pruneStalePeers()
            }
        }
    }

    private fun ensureRegistration() {
        val mgr = nsdManager ?: return
        val nowSec = System.currentTimeMillis() / 1000L
        val currentBucket = LanBeaconCrypto.currentBucket(nowSec)

        val (inbox, port, needsReregister, oldListener) = synchronized(lock) {
            val i = ownInbox
            val p = listenPort
            if (!enabled || i == null || p == null || p !in 1..65_535) {
                val old = registrationListener
                registrationListener = null
                advertisedServiceName = null
                advertisedBucket = null
                advertisedPort = null
                advertisedFingerprint = null
                Quad(null, null, false, old)
            } else if (
                advertisedBucket == currentBucket &&
                advertisedPort == p &&
                advertisedFingerprint == i.fingerprint &&
                registrationListener != null
            ) {
                Quad(i, p, false, null)
            } else {
                val old = registrationListener
                registrationListener = null
                Quad(i, p, true, old)
            }
        }

        if (oldListener != null) {
            runCatching { mgr.unregisterService(oldListener) }
        }
        if (!needsReregister || inbox == null || port == null) return

        val serviceName = LanBeaconCrypto.buildServiceName(inbox.fingerprint, nowSec)
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = LanBeaconCrypto.SERVICE_TYPE
            this.port = port
            runCatching { setAttribute(LanBeaconCrypto.TXT_VERSION_KEY, LanBeaconCrypto.TXT_VERSION_VALUE) }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(registeredInfo: NsdServiceInfo) {
                synchronized(lock) {
                    if (registrationListener === this) {
                        advertisedServiceName = registeredInfo.serviceName
                    }
                }
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                synchronized(lock) {
                    if (registrationListener === this) {
                        registrationListener = null
                        advertisedServiceName = null
                        advertisedBucket = null
                        advertisedPort = null
                        advertisedFingerprint = null
                    }
                }
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        synchronized(lock) {
            if (!enabled) return
            registrationListener = listener
            advertisedServiceName = serviceName
            advertisedBucket = currentBucket
            advertisedPort = port
            advertisedFingerprint = inbox.fingerprint
        }
        runCatching {
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            synchronized(lock) {
                if (registrationListener === listener) {
                    registrationListener = null
                    advertisedServiceName = null
                    advertisedBucket = null
                    advertisedPort = null
                    advertisedFingerprint = null
                }
            }
        }
    }

    private fun ensureDiscovery() {
        val mgr = nsdManager ?: return
        val listener = synchronized(lock) {
            if (!enabled || isDiscovering) return
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    handleServiceFound(serviceInfo)
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    handleServiceLost(serviceInfo)
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    synchronized(lock) {
                        if (discoveryListener === this) {
                            isDiscovering = false
                            discoveryListener = null
                        }
                    }
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    synchronized(lock) {
                        if (discoveryListener === this) {
                            isDiscovering = false
                            discoveryListener = null
                        }
                    }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    synchronized(lock) {
                        if (discoveryListener === this) {
                            isDiscovering = false
                            discoveryListener = null
                        }
                    }
                }
            }
            isDiscovering = true
            discoveryListener = l
            l
        }
        runCatching {
            mgr.discoverServices(LanBeaconCrypto.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            synchronized(lock) {
                if (discoveryListener === listener) {
                    isDiscovering = false
                    discoveryListener = null
                }
            }
        }
    }

    private fun handleServiceFound(serviceInfo: NsdServiceInfo) {
        val type = serviceInfo.serviceType?.lowercase().orEmpty()
        if (!type.contains("_sealdrop._tcp")) return
        val foundName = serviceInfo.serviceName ?: return
        val nowSec = System.currentTimeMillis() / 1000L

        val matchedInboxId = synchronized(lock) {
            if (!enabled) return
            val selfName = advertisedServiceName
            if (selfName != null && foundName.equals(selfName, ignoreCase = true)) return
            val cacheKey = foundName.lowercase()
            if (discoveredServices.size >= MAX_CACHED_SERVICES && cacheKey !in discoveredServices) {
                val oldestKey = discoveredServices.keys.firstOrNull()
                if (oldestKey != null) discoveredServices.remove(oldestKey)
            }
            discoveredServices[cacheKey] = serviceInfo
            pairedTargets.firstOrNull { target ->
                LanBeaconCrypto.matchesServiceName(foundName, target.fingerprint, nowSec)
            }?.inboxId
        } ?: return

        enqueueResolve(serviceInfo, matchedInboxId)
    }

    private fun pruneUnpairedPeers() {
        val nowSec = System.currentTimeMillis() / 1000L
        synchronized(lock) {
            val current = _nearbyDevices.value
            if (current.isEmpty()) return
            val next = current.filter { (inboxId, endpoint) ->
                val target = pairedTargets.firstOrNull { it.inboxId == inboxId } ?: return@filter false
                LanBeaconCrypto.matchesServiceName(endpoint.serviceName, target.fingerprint, nowSec)
            }
            if (next.size != current.size) {
                _nearbyDevices.value = next
            }
        }
    }

    private fun rematchCachedServices() {
        val nowSec = System.currentTimeMillis() / 1000L
        val toResolve = synchronized(lock) {
            if (!enabled || discoveredServices.isEmpty() || pairedTargets.isEmpty()) return
            val selfName = advertisedServiceName
            val existing = _nearbyDevices.value
            buildList {
                for (info in discoveredServices.values) {
                    val name = info.serviceName ?: continue
                    if (selfName != null && name.equals(selfName, ignoreCase = true)) continue
                    val matched = pairedTargets.firstOrNull { target ->
                        LanBeaconCrypto.matchesServiceName(name, target.fingerprint, nowSec)
                    } ?: continue
                    if (existing[matched.inboxId]?.serviceName?.equals(name, ignoreCase = true) == true) continue
                    add(info to matched.inboxId)
                }
            }
        }
        toResolve.forEach { (info, inboxId) -> enqueueResolve(info, inboxId) }
    }

    private fun enqueueResolve(serviceInfo: NsdServiceInfo, inboxId: String) {
        val shouldStart = synchronized(lock) {
            if (!enabled) return
            val name = serviceInfo.serviceName ?: return
            pendingResolves.removeAll { it.first.serviceName.equals(name, ignoreCase = true) }
            pendingResolves.addLast(serviceInfo to inboxId)
            if (resolveInFlight) false else {
                resolveInFlight = true
                true
            }
        }
        if (shouldStart) resolveNext()
    }

    private fun resolveNext() {
        val mgr = nsdManager ?: run {
            synchronized(lock) { resolveInFlight = false }
            return
        }
        val next = synchronized(lock) {
            if (!enabled || pendingResolves.isEmpty()) {
                resolveInFlight = false
                return
            }
            pendingResolves.removeFirst()
        }
        val (serviceInfo, expectedInboxId) = next
        @Suppress("DEPRECATION")
        runCatching {
            mgr.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(failedInfo: NsdServiceInfo, errorCode: Int) {
                        resolveNext()
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        handleServiceResolved(resolved, expectedInboxId)
                        resolveNext()
                    }
                },
            )
        }.onFailure {
            resolveNext()
        }
    }

    private fun handleServiceResolved(resolved: NsdServiceInfo, expectedInboxId: String) {
        val host = resolved.host?.hostAddress?.takeIf { it.isNotBlank() } ?: return
        val port = resolved.port
        if (port !in 1..65_535) return
        val name = resolved.serviceName ?: return
        val nowMs = System.currentTimeMillis()
        val nowSec = nowMs / 1000L

        val stillPaired = synchronized(lock) {
            if (!enabled) return
            val target = pairedTargets.firstOrNull { it.inboxId == expectedInboxId } ?: return
            LanBeaconCrypto.matchesServiceName(name, target.fingerprint, nowSec)
        }
        if (!stillPaired) return

        val endpoint = LanPeerEndpoint(
            inboxId = expectedInboxId,
            host = host,
            port = port,
            serviceName = name,
            lastSeenMs = nowMs,
        )
        synchronized(lock) {
            if (!enabled) return
            _nearbyDevices.value = _nearbyDevices.value + (expectedInboxId to endpoint)
        }
    }

    private fun handleServiceLost(serviceInfo: NsdServiceInfo) {
        val lostName = serviceInfo.serviceName ?: return
        synchronized(lock) {
            discoveredServices.remove(lostName.lowercase())
            val current = _nearbyDevices.value
            val filtered = current.filterValues { !it.serviceName.equals(lostName, ignoreCase = true) }
            if (filtered.size != current.size) {
                _nearbyDevices.value = filtered
            }
        }
    }

    private fun pruneStalePeers() {
        val nowMs = System.currentTimeMillis()
        val nowSec = nowMs / 1000L
        synchronized(lock) {
            val current = _nearbyDevices.value
            if (current.isEmpty()) return
            val next = current.filter { (inboxId, endpoint) ->
                val target = pairedTargets.firstOrNull { it.inboxId == inboxId } ?: return@filter false
                val fresh = (nowMs - endpoint.lastSeenMs) < PEER_STALE_MS
                fresh || LanBeaconCrypto.matchesServiceName(endpoint.serviceName, target.fingerprint, nowSec)
            }
            if (next.size != current.size) {
                _nearbyDevices.value = next
            }
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    companion object {
        private const val ROTATION_CHECK_MS = 60_000L
        private const val PEER_STALE_MS = 10 * 60_000L
        private const val MAX_CACHED_SERVICES = 128
    }
}
