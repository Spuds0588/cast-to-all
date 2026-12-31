package dev.casttoall.app.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Finds Chromecast IP addresses over mDNS (`_googlecast._tcp`) with Android NSD so direct CASTV2
 * sockets can connect to several displays at once. Discovery runs in scan cycles: collect services
 * with discovery, wait for discovery to stop, then resolve each service one at a time (Android
 * allows only one resolve at a time and rejects resolves while discovery is active).
 */
class CastV2Discovery(context: Context) {
    data class Found(
        val id: String,
        val name: String,
        val host: String,
        val port: Int,
        val model: String?,
    )

    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var job: Job? = null
    @Volatile private var found: List<Found> = emptyList()

    fun start() {
        if (nsd == null) {
            AppLog.w("CastV2", "NSD mDNS is not available")
            return
        }
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                try {
                    scanOnce()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w("CastV2", "mDNS scan failed: ${e.javaClass.simpleName}: ${e.message}")
                }
                delay(SCAN_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    fun release() = stop()

    /** Finds the mDNS address for [device], running an extra scan if it is not known yet. */
    suspend fun find(device: CastDevice): Found? {
        findCached(device)?.let { return it }
        if (nsd == null) return null
        mutex.withLock {
            try {
                scanOnceLocked()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("CastV2", "mDNS resolve failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return findCached(device)
    }

    private fun findCached(device: CastDevice): Found? {
        val list = found
        val wanted = normalize(device.name)
        return list.firstOrNull { normalize(it.name) == wanted }
            ?: list.firstOrNull { device.id.isNotBlank() && it.id.equals(device.id, ignoreCase = true) }
    }

    private fun normalize(value: String): String = value.trim().lowercase(Locale.US)

    private suspend fun scanOnce() {
        mutex.withLock { scanOnceLocked() }
    }

    private suspend fun scanOnceLocked() {
        val manager = nsd ?: return
        val serviceInfos = collectServices(manager)
        if (serviceInfos.isEmpty()) return
        val resolved = ArrayList<Found>()
        for (info in serviceInfos) {
            val service = resolveWithRetry(manager, info) ?: continue
            val host = service.host?.hostAddress?.takeIf { it.isNotBlank() } ?: continue
            val port = if (service.port > 0) service.port else DEFAULT_PORT
            val attributes = service.attributes ?: emptyMap()
            val friendlyName = attributes["fn"]?.toString(Charsets.UTF_8)
            val id = attributes["id"]?.toString(Charsets.UTF_8).orEmpty()
            val model = attributes["md"]?.toString(Charsets.UTF_8)
            val name = friendlyName?.takeIf { it.isNotBlank() }
                ?: service.serviceName.substringBefore("._googlecast").takeIf { it.isNotBlank() }
                ?: "Chromecast"
            resolved.add(Found(id, name, host, port, model))
        }
        if (resolved.isEmpty()) return
        val previous = found
        for (device in resolved) {
            val known = previous.any {
                normalize(it.name) == normalize(device.name) && it.host == device.host
            }
            if (!known) AppLog.i("CastV2", "mDNS found ${device.name} at ${device.host}:${device.port}")
        }
        found = resolved
    }

    private suspend fun collectServices(manager: NsdManager): List<NsdServiceInfo> {
        val items = ArrayList<NsdServiceInfo>()
        val stopped = CompletableDeferred<Unit>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                synchronized(items) {
                    if (items.none { it.serviceName == serviceInfo.serviceName }) items.add(serviceInfo)
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(serviceType: String) {
                stopped.complete(Unit)
            }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                AppLog.w("CastV2", "mDNS discovery start failed code=$errorCode")
                stopped.complete(Unit)
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopped.complete(Unit)
            }
        }
        val started = runCatching {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            true
        }.getOrElse {
            AppLog.w("CastV2", "mDNS discovery failed: ${it.javaClass.simpleName}: ${it.message}")
            false
        }
        if (!started) return emptyList()
        delay(DISCOVERY_MS)
        runCatching { manager.stopServiceDiscovery(listener) }
        withTimeoutOrNull(DISCOVERY_STOP_TIMEOUT_MS) { stopped.await() }
        delay(DISCOVERY_SETTLE_MS)
        return synchronized(items) { items.toList() }
    }

    private suspend fun resolveWithRetry(manager: NsdManager, info: NsdServiceInfo): NsdServiceInfo? {
        for (attempt in 0 until RESOLVE_ATTEMPTS) {
            val resolved = resolve(manager, info)
            if (resolved != null) return resolved
            delay(RESOLVE_RETRY_MS)
        }
        return null
    }

    private suspend fun resolve(manager: NsdManager, info: NsdServiceInfo): NsdServiceInfo? =
        withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
            suspendCancellableCoroutine<NsdServiceInfo?> { continuation ->
                val listener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        AppLog.d("CastV2", "mDNS resolve failed ${serviceInfo.serviceName} code=$errorCode")
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        if (continuation.isActive) continuation.resume(serviceInfo)
                    }
                }
                runCatching { manager.resolveService(info, listener) }.onFailure {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }

    companion object {
        private const val SERVICE_TYPE = "_googlecast._tcp."
        private const val DEFAULT_PORT = 8009
        private const val DISCOVERY_MS = 1600L
        private const val DISCOVERY_STOP_TIMEOUT_MS = 700L
        private const val DISCOVERY_SETTLE_MS = 150L
        private const val RESOLVE_TIMEOUT_MS = 2000L
        private const val RESOLVE_ATTEMPTS = 3
        private const val RESOLVE_RETRY_MS = 300L
        private const val SCAN_INTERVAL_MS = 5000L
    }
}
