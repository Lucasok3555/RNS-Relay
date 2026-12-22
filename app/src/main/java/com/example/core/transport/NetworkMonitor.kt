package com.example.core.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.data.model.NetworkMedium
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NetworkStatus(
    val medium: NetworkMedium = NetworkMedium.NONE,
    val label: String = "",
    val isConnected: Boolean = false
)

/**
 * Monitors ANY active Android network medium: Ethernet/cable, Wi-Fi, Cellular, VPN, Bluetooth PAN,
 * or any future transport reported by ConnectivityManager (API 24+).
 */
class NetworkMonitor(
    context: Context,
    private val onNetworkChanged: (NetworkStatus) -> Unit
) {
    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _status = MutableStateFlow(queryCurrentNetwork())
    val status: StateFlow<NetworkStatus> = _status.asStateFlow()

    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { refresh() }
        override fun onLost(network: Network) { refresh() }
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) { refresh() }
    }

    fun start() {
        if (registered) return
        refresh()
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, callback)
            registered = true
        } catch (_: Exception) {
            // Fallback to polling activeNetwork if vendor ROM restricts callbacks
            try {
                connectivityManager.registerDefaultNetworkCallback(callback)
                registered = true
            } catch (_: Exception) {
                registered = false
            }
        }
    }

    fun stop() {
        if (!registered) return
        try {
            connectivityManager.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
            // Ignore duplicate unregister
        } finally {
            registered = false
        }
    }

    fun refresh(): NetworkStatus {
        val next = queryCurrentNetwork()
        val changed = next != _status.value
        _status.value = next
        if (changed) {
            onNetworkChanged(next)
        }
        return next
    }

    fun queryCurrentNetwork(): NetworkStatus {
        return try {
            val active = connectivityManager.activeNetwork
            val caps = active?.let { connectivityManager.getNetworkCapabilities(it) }
            if (caps == null) {
                NetworkStatus(NetworkMedium.NONE, "", false)
            } else {
                val medium = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkMedium.ETHERNET
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkMedium.WIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkMedium.CELLULAR
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkMedium.VPN
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> NetworkMedium.BLUETOOTH
                    else -> NetworkMedium.OTHER
                }
                val label = when (medium) {
                    NetworkMedium.ETHERNET -> "Cabo / Ethernet"
                    NetworkMedium.WIFI -> "Wi-Fi"
                    NetworkMedium.CELLULAR -> "Dados móveis"
                    NetworkMedium.VPN -> "VPN"
                    NetworkMedium.BLUETOOTH -> "Bluetooth PAN"
                    NetworkMedium.OTHER -> "Rede ativa"
                    NetworkMedium.NONE -> ""
                }
                NetworkStatus(medium = medium, label = label, isConnected = true)
            }
        } catch (_: Exception) {
            NetworkStatus(NetworkMedium.NONE, "", false)
        }
    }
}
