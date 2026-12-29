package dev.tvremotr.app.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.util.concurrent.ConcurrentHashMap
import javax.net.SocketFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks the phone's Wi-Fi/Ethernet networks. Sockets are opened on those explicitly, because
 * Android would otherwise route over mobile data when the Wi-Fi has no internet access.
 */
class LanNetwork(context: Context) {
    private val networks: MutableSet<Network> = ConcurrentHashMap.newKeySet()

    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> = _available.asStateFlow()

    init {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        for (transport in listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET)) {
            val request = NetworkRequest.Builder()
                .addTransportType(transport)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivity.registerNetworkCallback(request, Tracker())
        }
    }

    private inner class Tracker : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            networks += network
            _available.value = true
        }

        override fun onLost(network: Network) {
            networks -= network
            _available.value = networks.isNotEmpty()
        }
    }

    /** Falls back to the default route, which covers a TV connected to this phone's own hotspot. */
    fun socketFactories(): List<SocketFactory> = networks.map { it.socketFactory } + SocketFactory.getDefault()
}
