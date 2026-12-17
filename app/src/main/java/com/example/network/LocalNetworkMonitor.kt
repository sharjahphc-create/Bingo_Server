package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.domain.model.NetworkInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Monitors local Wi-Fi and Android Hotspot network interfaces to determine
 * the LAN IPv4 address reachable by player browsers.
 */
class LocalNetworkMonitor(context: Context) {
    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _networkInfo = MutableStateFlow(detectCurrentNetwork())
    val networkInfo: StateFlow<NetworkInfo> = _networkInfo.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()
    }

    init {
        runCatching {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            connectivityManager?.registerNetworkCallback(request, callback)
        }
    }

    fun refresh() {
        _networkInfo.value = detectCurrentNetwork()
    }

    fun detectCurrentNetwork(): NetworkInfo {
        val candidates = mutableListOf<InterfaceCandidate>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val hostAddress = addr.hostAddress ?: continue
                        val score = scoreInterface(name, hostAddress)
                        if (score > 0) {
                            candidates.add(
                                InterfaceCandidate(
                                    ip = hostAddress,
                                    interfaceName = iface.name,
                                    transportLabel = classifyTransport(name),
                                    priority = score
                                )
                            )
                        }
                    }
                }
            }
        }

        val best = candidates.maxByOrNull { it.priority }
        return if (best != null) {
            NetworkInfo(
                ipAddress = best.ip,
                transportLabel = best.transportLabel,
                isAvailable = true,
                interfaceName = best.interfaceName
            )
        } else {
            NetworkInfo(
                ipAddress = null,
                transportLabel = "Offline",
                isAvailable = false,
                interfaceName = null
            )
        }
    }

    private data class InterfaceCandidate(
        val ip: String,
        val interfaceName: String,
        val transportLabel: String,
        val priority: Int
    )

    companion object {
        internal fun isPrivateLanIp(ip: String): Boolean {
            if (ip.startsWith("192.168.") || ip.startsWith("10.")) return true
            if (ip.startsWith("172.")) {
                val secondOctet = ip.split(".").getOrNull(1)?.toIntOrNull() ?: return false
                return secondOctet in 16..31
            }
            return false
        }

        internal fun classifyTransport(interfaceName: String): String {
            val lower = interfaceName.lowercase()
            return when {
                lower.startsWith("ap") || lower.startsWith("swlan") || lower.startsWith("softap") -> "Android Hotspot"
                lower.startsWith("wlan") || lower.startsWith("wifi") -> "Wi-Fi LAN"
                lower.startsWith("eth") -> "Ethernet LAN"
                lower.startsWith("rndis") || lower.startsWith("usb") -> "Tethered LAN"
                else -> "Local Network"
            }
        }

        internal fun scoreInterface(interfaceName: String, ip: String): Int {
            val lower = interfaceName.lowercase()
            // Ignore cellular/VPN/tunnel interfaces
            if (lower.startsWith("rmnet") || lower.startsWith("ccmni") ||
                lower.startsWith("tun") || lower.startsWith("ppp") || lower.startsWith("dummy")
            ) {
                return 0
            }
            val baseScore = when {
                lower.startsWith("wlan") || lower.startsWith("wifi") -> 100
                lower.startsWith("ap") || lower.startsWith("swlan") || lower.startsWith("softap") -> 95
                lower.startsWith("eth") -> 90
                lower.startsWith("rndis") -> 75
                else -> 50
            }
            val lanBonus = if (isPrivateLanIp(ip)) 20 else 0
            return baseScore + lanBonus
        }
    }
}
