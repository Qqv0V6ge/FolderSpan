package app.filemanager.data.main.network

import app.filemanager.data.main.Network

actual object NetworkClientFactory {
    actual fun create(network: Network): NetworkClient {
        return UnsupportedNetworkClient("Web 平台暂不支持 ${network.protocol}")
    }
}
