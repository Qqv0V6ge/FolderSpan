package app.filemanager.service.data

import app.filemanager.data.main.device.Device
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.service.bookmark.DeviceBookmarkClient
import app.filemanager.service.file.DeviceFileClient
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.PORT
import app.filemanager.service.http.client.HttpShareRouteClientManager
import app.filemanager.service.http.tls.normalizeTlsFingerprintSha256
import app.filemanager.service.path.DevicePathClient
import app.filemanager.utils.serializer.SocketDeviceSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.protobuf.ProtoNumber


@Serializable
enum class ConnectType(type: String) {
    New("New"),
    Connect("Connect"),
    Fail("Fail"),
    UnConnect("UnConnect"),
    Loading("Loading"),
    Rejected("Rejected"),
}

@Serializable
enum class DeviceTransportType(type: String) {
    Http("Http"),
    WebRtc("WebRtc"),
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable(with = SocketDeviceSerializer::class)
data class SocketDevice(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) var name: String,
    @ProtoNumber(3) var pathSeparator: String,
    @ProtoNumber(4) var host: String = "",
    @ProtoNumber(5) var port: Int = PORT,
    @ProtoNumber(6) val type: DeviceType,
    @ProtoNumber(7) var connectType: ConnectType = ConnectType.New,
    @ProtoNumber(8) val transportType: DeviceTransportType = DeviceTransportType.Http,
    @ProtoNumber(9) var httpsPort: Int = port,
    @ProtoNumber(10) var tlsFingerprintSha256: String = "",
    @Transient
    var token: String = "",
    @Transient
    var shareConnectNonce: String = "",
) {
    @Transient
    var httpClient: HttpRouteClientManager? = null

    val stableKey: String
        get() = "$id:${transportType.name}"

    fun matchesRecord(other: SocketDevice): Boolean {
        return id == other.id && transportType == other.transportType
    }

    fun toDevice(
        includeHost: Boolean = true,
        pathClient: DevicePathClient? = httpClient?.pathRouteClient,
        bookmarkClient: DeviceBookmarkClient? = httpClient?.bookmarkRouteClient,
        fileClient: DeviceFileClient? = httpClient?.fileRouteClient,
    ): Device {
        return Device(
            id = id,
            name = name,
            pathSeparator = pathSeparator,
            host = if (includeHost && httpClient != null) mutableMapOf(host to httpClient!!) else mutableMapOf(),
            type = type,
            token = token,
            pathClient = pathClient,
            bookmarkClient = bookmarkClient,
            fileClient = fileClient,
        )
    }

    fun toShare(client: HttpShareRouteClientManager): Share {
        return Share(
            id = id,
            name = name,
            pathSeparator = pathSeparator,
            protocol = ShareProtocol.Remote,
            type = type,
            clientManager = client,
        )
    }

    fun withCopy(
        id: String = this.id,
        name: String = this.name,
        pathSeparator: String = this.pathSeparator,
        host: String = this.host,
        port: Int = this.port,
        type: DeviceType = this.type,
        connectType: ConnectType = this.connectType,
        transportType: DeviceTransportType = this.transportType,
        httpsPort: Int = this.httpsPort,
        tlsFingerprintSha256: String = this.tlsFingerprintSha256,
        token: String = this.token,
        shareConnectNonce: String = this.shareConnectNonce,
        httpClient: HttpRouteClientManager? = this.httpClient
    ): SocketDevice {
        return SocketDevice(
            id = id,
            name = name,
            pathSeparator = pathSeparator,
            host = host,
            port = port,
            type = type,
            connectType = connectType,
            transportType = transportType,
            httpsPort = httpsPort,
            tlsFingerprintSha256 = normalizeTlsFingerprintSha256(tlsFingerprintSha256),
            token = token,
            shareConnectNonce = shareConnectNonce,
        ).apply {
            this.httpClient = httpClient
        }
    }

    fun hasActiveConnection(): Boolean {
        return when (transportType) {
            DeviceTransportType.Http -> httpClient != null
            DeviceTransportType.WebRtc -> connectType == ConnectType.Connect || connectType == ConnectType.Loading
        }
    }
}
