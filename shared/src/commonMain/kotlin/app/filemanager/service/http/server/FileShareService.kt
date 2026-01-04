package app.filemanager.service.http.server

import app.filemanager.service.http.getNetworkInterfacesInfo

enum class SocketClientIPEnum {
    ALL,
    IPV4_UP
}

expect suspend fun startFileShareService()

fun getAllIPAddresses(type: SocketClientIPEnum): List<String> {
    val addresses = mutableListOf<String>()
    val interfaces = getNetworkInterfacesInfo()
    interfaces.forEach { nif ->
        if (type == SocketClientIPEnum.IPV4_UP && (!nif.isUp || nif.isLoopback)) return@forEach
        nif.addresses.forEach { ip ->
            when {
                !ip.isIPv6 -> addresses.add(ip.address)
                type == SocketClientIPEnum.ALL -> addresses.add("[${ip.address}]")
            }
        }
    }
    if (type == SocketClientIPEnum.ALL) {
        addresses.addAll(listOf("[::1]", "[0:0:0:0:0:0:0:0]"))
    }
    return addresses
}
