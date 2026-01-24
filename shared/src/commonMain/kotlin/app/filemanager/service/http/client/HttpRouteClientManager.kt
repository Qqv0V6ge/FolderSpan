package app.filemanager.service.http.client

import app.filemanager.data.main.DeviceConnectType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.getSocketDevice
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.DeviceConnectRequest
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.plugins.CloseOnUnauthorized
import app.filemanager.ui.state.main.DeviceState
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.protobuf.*
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class HttpRouteClientManager : KoinComponent {
    private val deviceState by inject<DeviceState>()
    private val database by inject<FileManagerDatabase>()

    internal val requestRegistry = HttpClientRequestRegistry()

    lateinit var deviceRouteClient: DeviceRouteClient
    lateinit var bookmarkRouteClient: BookmarkRouteClient
    lateinit var fileRouteClient: FileRouteClient
    lateinit var pathRouteClient: PathRouteClient

    // 共享的 HttpClient 实例
    @OptIn(ExperimentalSerializationApi::class)
    private fun createHttpClient(
        baseUrl: String,
        token: String = "",
        onCancelConnect: (() -> Unit)? = null,
    ): HttpClient {
        return createNoProxyHttpClient {
            install(ContentNegotiation) {
                protobuf()
            }

            // 当服务端返回 401 时，立刻终止本次请求，并关闭 HttpRouteClientManager
            install(CloseOnUnauthorized) {
                onUnauthorized = onCancelConnect
            }

            defaultRequest {
                url(baseUrl)
                contentType(ContentType.Application.ProtoBuf)
                accept(ContentType.Application.ProtoBuf)
                if (token.isNotEmpty()) {
                    header("Authorization", "Bearer $token")
                }
            }
        }
    }

    private lateinit var sharedHttpClient: HttpClient

    // 外部取消连接/鉴权失效回调
    private var cancelConnectCallback: (() -> Unit)? = null

    // 提供给外部设置的回调方法（例如 UI 通知或清理逻辑）
    fun onCancelConnect(callback: () -> Unit): HttpRouteClientManager {
        cancelConnectCallback = callback
        return this
    }

    // 内部触发的回调封装：先执行外部回调，再进行默认清理
    private fun handleCancelConnect() {
        try {
            cancelConnectCallback?.invoke()
        } catch (_: Exception) {
            // 忽略外部回调抛出的异常，继续执行默认清理
        } finally {
            // 默认清理：更新设备连接状态并关闭客户端
            val index = deviceState.socketDevices.indexOfFirst { item ->  item.httpClient == this }
            if (index >= 0) {
                val socketDevice = deviceState.socketDevices[index]
                // 从已连接列表移除
                deviceState.devices.removeAll { item ->  item.id == socketDevice.id }
                // 更新为未连接状态并清空 token 与 httpClient 引用
                deviceState.socketDevices[index] = socketDevice.withCopy(
                    connectType = ConnectType.UnConnect,
                    token = "",
                    httpClient = null,
                )
            }
            // 关闭共享 HttpClient
            runCatching { sharedHttpClient.close() }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun connect(connectDevice: SocketDevice) {
        val baseUrl = "http://${connectDevice.host.replace("[", "").replace("]", "")}:${connectDevice.port}"

        // 先获取认证令牌
        val tempClient = createHttpClient(baseUrl)
        val tempDeviceClient = DeviceRouteClient(tempClient, this)
        val result = tempDeviceClient.connectDevice(DeviceConnectRequest(getSocketDevice()))
        tempClient.close()

        if (result.isFailure) {
            throw result.exceptionOrNull()!!
        }

        // 一次性创建带鉴权的 HttpClient
        sharedHttpClient = createHttpClient(baseUrl, result.getOrThrow().token) {
            handleCancelConnect()
        }

        val socketDevice = connectDevice.withCopy(
            connectType = if (result.getOrThrow().connectType == DeviceConnectType.APPROVED)
                ConnectType.Connect
            else
                ConnectType.Fail,
            token = result.getOrThrow().token,
            httpClient = this,
        )
        val index = deviceState.socketDevices.indexOfFirst { item ->  item.id == connectDevice.id }
        if (index >= 0) {
            deviceState.socketDevices[index] = socketDevice
        } else {
            deviceState.socketDevices.add(socketDevice)
        }
        if (socketDevice.connectType == ConnectType.Connect) {
            deviceState.devices.add(socketDevice.toDevice())
        }

        // 初始化使用带鉴权 HttpClient 的路由客户端
        deviceRouteClient = DeviceRouteClient(sharedHttpClient, this)
        bookmarkRouteClient = BookmarkRouteClient(sharedHttpClient, this)
        fileRouteClient = FileRouteClient(sharedHttpClient, this)
        pathRouteClient = PathRouteClient(sharedHttpClient, this)
    }

    fun disconnect(): Boolean {
        // 通知外部取消（用于清理 UI 状态、停止心跳等）
        runCatching { cancelConnectCallback?.invoke() }
        // 关闭共享的 HttpClient
        sharedHttpClient.close()
        return true
    }

    suspend fun cancelRequest(requestId: String, reason: String = "取消请求"): Boolean {
        return requestRegistry.cancelRequest(requestId, reason)
    }

    suspend fun cancelBatch(batchId: String, reason: String = "取消请求批次"): Int {
        return requestRegistry.cancelBatch(batchId, reason)
    }

    suspend fun cancelAllRequests(reason: String = "取消所有请求"): Int {
        return requestRegistry.cancelAll(reason)
    }

    companion object {
        // 10 minutes in seconds
        const val CONNECT_TIMEOUT = 600

        const val PORT = 12040

        /**
         * 表示最大分片长度的常量，用于定义在数据传输过程中每个分片的最大长度。
         * 此值用于确保分片在网络传输时的稳定性和效率，避免超出可接受的大小限制。
         * 常量默认为 1024 * 1024 !MB。
         */
        // 增大分片长度以降低请求开销、提升吞吐（按需再调大/调小）
        const val MAX_LENGTH = 1024 * 1024 // 1MB 最大分片长度
    }
}
