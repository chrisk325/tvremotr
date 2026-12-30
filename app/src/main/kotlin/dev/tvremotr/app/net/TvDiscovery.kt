package dev.tvremotr.app.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import dev.tvremotr.app.data.DiscoveredTv
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.coroutines.resume
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Finds TVs on the local network through mDNS. */
class TvDiscovery(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)

    /** The TVs currently visible. Scans for as long as the flow is collected. */
    fun tvs(): Flow<List<DiscoveredTv>> = callbackFlow {
        val found = LinkedHashMap<String, DiscoveredTv>()
        val toResolve = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val lost = Channel<String>(Channel.UNLIMITED)

        fun publish() {
            trySend(found.values.toList())
        }

        class Listener : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                toResolve.trySend(service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                lost.trySend(service.serviceName)
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                close()
            }
        }

        publish()
        val listeners = listOf(SERVICE_TYPE, RECEIVER_SERVICE_TYPE).map { type ->
            Listener().also { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, it) }
        }

        // Older Android versions can only resolve one service at a time, so do them in sequence.
        launch {
            for (service in toResolve) {
                val resolved = resolve(service) ?: continue
                val host = resolved.bestAddress()?.hostAddress ?: continue
                val name = service.serviceName
                found[name] = DiscoveredTv(name, name, host, resolved.port)
                publish()
            }
        }
        launch {
            for (name in lost) if (found.remove(name) != null) publish()
        }

        awaitClose { listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } } }
    }

    private suspend fun resolve(service: NsdServiceInfo): NsdServiceInfo? = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            @Suppress("DEPRECATION") // The replacement needs API 34.
            nsd.resolveService(
                service,
                object : NsdManager.ResolveListener {
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        if (continuation.isActive) continuation.resume(info)
                    }

                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                },
            )
        }
    }

    private fun NsdServiceInfo.bestAddress(): InetAddress? {
        val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            hostAddresses
        } else {
            @Suppress("DEPRECATION")
            listOfNotNull(host)
        }
        return addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
    }

    private companion object {
        const val SERVICE_TYPE = "_androidtvremote2._tcp"

        /** Our receiver app on a TV that also has Google's service. */
        const val RECEIVER_SERVICE_TYPE = "_tvremotr._tcp"
        const val RESOLVE_TIMEOUT_MS = 5_000L
    }
}
