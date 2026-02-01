package app.filemanager.data.main.network

import app.filemanager.data.main.Network
import app.filemanager.data.main.NetworkProtocol

actual object NetworkClientFactory {
    actual fun create(network: Network): NetworkClient {
        return when (network.protocol) {
            NetworkProtocol.WebDav.name -> WebDavNetworkClient(network)
            else -> UnsupportedNetworkClient("Web 平台暂不支持 ${network.protocol}")
        }
    }
}
