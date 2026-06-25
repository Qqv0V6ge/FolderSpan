package app.filemanager.service.http

import java.net.Inet6Address
import java.net.NetworkInterface

actual fun getNetworkInterfacesInfo(): List<NetworkInterfaceInfo> {
    val result = mutableListOf<NetworkInterfaceInfo>()
    val interfaces = NetworkInterface.getNetworkInterfaces()
    interfaces.iterator().forEach { nif ->
        val isUp = runCatching { nif.isUp }.getOrDefault(false)
        val isLoopback = runCatching { nif.isLoopback }.getOrDefault(false)

        val ips = mutableListOf<IpAddressInfo>()
        nif.inetAddresses.iterator().forEach { inetAddress ->
            when (inetAddress) {
                is Inet6Address -> {
                    val pure = inetAddress.hostAddress.replace("%.*$".toRegex(), "")
                    ips.add(IpAddressInfo(pure, isIPv6 = true))
                }
                else -> ips.add(IpAddressInfo(inetAddress.hostAddress, isIPv6 = false))
            }
        }
        if (ips.isNotEmpty()) {
            result.add(
                NetworkInterfaceInfo(
                    name = nif.name,
                    displayName = nif.displayName ?: nif.name,
                    isUp = isUp,
                    isLoopback = isLoopback,
                    addresses = ips
                )
            )
        }
    }
    return result
}
