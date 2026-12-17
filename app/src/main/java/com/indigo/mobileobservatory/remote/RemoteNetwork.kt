package com.indigo.mobileobservatory.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

internal data class RemoteNetworkAddress(val interfaceName: String, val host: String)

internal object RemoteNetwork {
    fun addresses(context: Context): List<RemoteNetworkAddress> {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val linkAddresses = linkedMapOf<String, RemoteNetworkAddress>()
        @Suppress("DEPRECATION")
        connectivity?.allNetworks?.forEach { network ->
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return@forEach
            if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            ) return@forEach
            val links = connectivity.getLinkProperties(network) ?: return@forEach
            links.linkAddresses.mapNotNull { it.address }
                .filterIsInstance<Inet4Address>()
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .forEach addressLoop@ { address ->
                    val host = address.hostAddress ?: return@addressLoop
                    linkAddresses[host] = RemoteNetworkAddress(links.interfaceName.orEmpty(), host)
                }
        }

        val interfaces = runCatching { Collections.list(NetworkInterface.getNetworkInterfaces()) }
            .getOrDefault(emptyList())
        interfaces.forEach interfaceLoop@ { network ->
            val name = network.name.orEmpty()
            if (name.none { it.isLetterOrDigit() } ||
                listOf("wlan", "ap", "soft", "swlan", "eth", "rndis").none {
                    name.startsWith(it, ignoreCase = true)
                }
            ) return@interfaceLoop
            Collections.list(network.inetAddresses)
                .filterIsInstance<Inet4Address>()
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .mapNotNull { address -> address.hostAddress?.let { RemoteNetworkAddress(name, it) } }
                .forEach { address -> linkAddresses[address.host] = address }
        }
        return linkAddresses.values.toList()
    }
}

internal fun remoteUrl(host: String, port: Int, path: String = "/"): String =
    "http://$host:$port/${path.removePrefix("/")}"

internal fun preferredRemoteHost(
    addresses: List<RemoteNetworkAddress>,
    preferHotspot: Boolean = true
): String? {
    fun first(predicate: (RemoteNetworkAddress) -> Boolean) = addresses.firstOrNull(predicate)?.host
    val hotspot = first {
        it.interfaceName.startsWith("ap", ignoreCase = true) ||
            it.interfaceName.startsWith("soft", ignoreCase = true) ||
            it.interfaceName.startsWith("swlan", ignoreCase = true)
    }
    val lan = first {
        it.interfaceName.startsWith("wlan", ignoreCase = true) ||
            it.interfaceName.startsWith("eth", ignoreCase = true) ||
            it.interfaceName.startsWith("rndis", ignoreCase = true)
    }
    return if (preferHotspot) hotspot ?: lan ?: addresses.firstOrNull()?.host
    else lan ?: hotspot ?: addresses.firstOrNull()?.host
}
