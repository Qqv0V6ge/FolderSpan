package app.filemanager.service.network

import app.filemanager.data.main.network.*
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkProtocol

actual object NetworkClientFactory {
    actual fun create(network: Network): NetworkClient {
        return when (network.protocol) {
            NetworkProtocol.FTP.name -> FtpNetworkClient(network)
            NetworkProtocol.SFTP.name -> SftpNetworkClient(network)
            NetworkProtocol.SMB.name -> SmbNetworkClient(network)
            NetworkProtocol.WebDav.name -> WebDavNetworkClient(network)
            NetworkProtocol.S3.name -> KtorS3NetworkClient(network)
            else -> UnsupportedNetworkClient("${network.protocol} 暂不支持")
        }
    }
}
