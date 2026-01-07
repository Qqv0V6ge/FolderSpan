package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.main.DeviceCategory
import app.filemanager.data.main.DeviceConnectType.*
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.randomString
import app.filemanager.getSocketDevice
import app.filemanager.service.data.*
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import app.filemanager.plugins.*
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceTokenFingerprint
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.theme.getDefaultColorScheme
import app.filemanager.ui.theme.toSerializable
import app.filemanager.utils.LogKit
import app.filemanager.utils.serializer.SocketDeviceSerializer
import app.filemanager.utils.executeAsOneOrNullAwait
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.sse.*
import kotlinx.coroutines.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalSerializationApi::class, ExperimentalTime::class)
fun Route.deviceRoutes(): KoinComponent {
    return object : KoinComponent {
        val settings = createSettings()
        private val database by inject<FileManagerDatabase>()
        private val deviceState by inject<DeviceState>()
        private val deviceCertificateState by inject<DeviceCertificateState>()
        private val mainState by inject<app.filemanager.ui.state.main.MainState>()
        private val cleanupScope = CoroutineScope(Dispatchers.Default)

        init {
            // 定期清理令牌/设备，5分钟内无心跳
            cleanupScope.launch {
                while (true) {
                    delay(60_000L)
                    val now = Clock.System.now().toEpochMilliseconds()
                    val staleIds = deviceState.remoteDeviceConnections
                        .filterValues { last -> now - last > 5 * 60 * 1000L }
                        .keys
                        .toList()
                    staleIds.forEach { deviceId ->
                        runCatching { deviceCertificateState.removeDeviceToken(deviceId) }
                        deviceState.remoteDeviceConnections.remove(deviceId)
                    }
                }
            }

            install(ProtobufRequest)

            post("/ping") {
                val device = ProtoBuf.decodeFromByteArray(SocketDeviceSerializer(), call.receive<ByteArray>())
                LogKit.d("收到设备 Ping: id=${device.id}, name=${device.name}, host=${device.host}:${device.port}")
                // 通过ID去重复
                if (deviceState.socketDevices.none { it.id == device.id }) {
                    deviceState.socketDevices.add(
                        device.withCopy(
                            connectType = ConnectType.UnConnect,
                        )
                    )
                }
                call.respondBytes {
                    ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), getSocketDevice())
                }
            }

            route("/api/devices") {
                // 获取设备主题
                route("/theme") {
                    install(AuthRequired)
                    post {
                        try {
                            val request = call.receiveProtobuf<DeviceThemeRequest>()
                            LogKit.d("收到主题请求: isDark=${request.isDark}")

                            // 根据请求的isDark参数返回对应模式的ColorScheme
                            val colorScheme = mainState.currentColorSchemes.value?.let {
                                if (request.isDark) it.dark else it.light
                            } ?: getDefaultColorScheme(request.isDark)

                            val response = DeviceThemeResponse(colorScheme = colorScheme.toSerializable())
                            call.respondProtobuf(response)
                        } catch (e: Exception) {
                            LogKit.e("获取主题失败: ${e.message}", e)
                            call.respond(HttpStatusCode.InternalServerError, "获取主题失败: ${e.message}")
                        }
                    }
                }

                // 心跳（SSE）：用于持续校验 token 是否仍然有效（使用 Ktor SSE）
                route("/heartbeat") {
                    install(AuthRequired)
                    sse {
                        val token = call.getAuthToken()
                        val deviceId = token?.let { deviceCertificateState.getDeviceIdByToken(it) }
                        val fingerprint = deviceId?.let { call.buildDeviceFingerprint(it) }

                        try {
                            while (true) {
                                // token 已失效：通知客户端并关闭连接
                                if (
                                    token.isNullOrEmpty() ||
                                    deviceId.isNullOrEmpty() ||
                                    fingerprint == null ||
                                    !deviceCertificateState.isTokenValid(token, fingerprint)
                                ) {
                                    LogKit.w("SSE 心跳鉴权失败，关闭连接")
                                    send(event = "unauthorized", data = "")
                                    close()
                                    return@sse
                                }

                                // 更新时间戳，表示此设备仍在心跳
                                deviceId?.let { id ->
                                    deviceState.remoteDeviceConnections[id] = Clock.System.now().toEpochMilliseconds()
                                }

                                // 正常心跳
                                send(event = "alive", data = "ok")

                                // 心跳间隔
                                delay(1000L)
                            }
                        } catch (e: Exception) {
                            LogKit.e("SSE 心跳异常: ${e.message}", e)
                            // 发生错误时，清理当前 token 和设备连接
                            token?.let {
                                val deviceId = deviceCertificateState.getDeviceIdByToken(it)
                                deviceCertificateState.removeToken(it)
                                deviceId?.let { id ->
                                    deviceState.remoteDeviceConnections.remove(id)
                                }
                            }
                            // 发送错误并关闭
                            runCatching { send(event = "error", data = e.message ?: "") }
                            close()
                        }
                    }
                }

                post("/connect") {
                    try {
                        // 从请求体获取设备连接请求
                        val request = call.receiveProtobuf<DeviceConnectRequest>()
                        val device = request.device
                        val requestFingerprint = call.buildDeviceFingerprint(device.id)
                        LogKit.i("收到设备连接请求: id=${device.id}, name=${device.name}, host=${device.host}:${device.port}")

                        val queriedDevice = database.deviceConnectQueries
                            .queryByIdAndCategory(device.id, DeviceCategory.SERVER)
                            .executeAsOneOrNullAwait()

                        val randomString = 32.randomString()

                        if (queriedDevice != null) {
                            when (queriedDevice.connectionType) {
                                PERMANENTLY_BANNED -> {
                                    LogKit.w("设备 ${device.id} 被永久封禁，拒绝连接")
                                    call.respondProtobuf(DeviceConnectResponse(REJECTED, ""))
                                    return@post
                                }

                                AUTO_CONNECT -> {
                                    LogKit.i("设备 ${device.id} 自动通过，签发令牌")
                                    deviceCertificateState.setDeviceTokenAndPermission(
                                        device.id,
                                        randomString,
                                        queriedDevice.roleId,
                                        requestFingerprint
                                    )
                                    deviceState.remoteDeviceConnections[device.id] = Clock.System.now().toEpochMilliseconds()
                                    call.respondProtobuf(DeviceConnectResponse(APPROVED, randomString))
                                    return@post
                                }

                                APPROVED, REJECTED -> {
                                    LogKit.d("设备 ${device.id} 待人工确认，进入等待队列")
                                    deviceState.updateConnectionRequest(
                                        deviceId = device.id,
                                        connectionType = WAITING,
                                        requestedAt = Clock.System.now().toEpochMilliseconds(),
                                        deviceName = device.name
                                    )
                                    // 通过ID去重复
                                    if (deviceState.socketDevices.none { it.id == device.id }) {
                                        deviceState.socketDevices.add(
                                            device.withCopy(
                                                connectType = ConnectType.UnConnect,
                                            )
                                        )
                                    }

                                    try {
                                        val result = withTimeout(CONNECT_TIMEOUT * 1000L) {
                                            while (deviceState.connectionRequest[device.id]!!.first == WAITING) {
                                                delay(1000L)
                                            }

                                            when (deviceState.connectionRequest[device.id]!!.first) {
                                                AUTO_CONNECT, APPROVED -> {
                                                    LogKit.i("设备 ${device.id} 已批准，签发令牌")
                                                    deviceCertificateState.setDeviceTokenAndPermission(
                                                        device.id,
                                                        randomString,
                                                        queriedDevice.roleId,
                                                        requestFingerprint
                                                    )
                                                    deviceState.remoteDeviceConnections[device.id] =
                                                        Clock.System.now().toEpochMilliseconds()
                                                    DeviceConnectResponse(APPROVED, randomString)
                                                }

                                                else -> throw Exception("Connection rejected")
                                            }
                                        }
                                        LogKit.d("设备 ${device.id} 连接结果: ${result.connectType}")
                                        call.respondProtobuf(result)
                                    } catch (e: Exception) {
                                        LogKit.w("设备 ${device.id} 连接被拒绝或超时: ${e.message}")
                                        deviceState.removeConnectionRequest(device.id)
                                        call.respondProtobuf(DeviceConnectResponse(REJECTED, ""))
                                    }
                                }

                                else -> {}
                            }
                            database.deviceConnectQueries.updateLastConnectionByCategoryAndId(
                                device.id,
                                DeviceCategory.SERVER
                            ).await()
                        } else {
                            deviceState.updateConnectionRequest(
                                deviceId = device.id,
                                connectionType = WAITING,
                                requestedAt = Clock.System.now().toEpochMilliseconds(),
                                deviceName = device.name
                            )
                            // 通过ID去重复
                            if (deviceState.socketDevices.none { it.id == device.id }) {
                                val deviceData = database.deviceQueries.queryById(device.id).executeAsOneOrNullAwait()
                                if (deviceData == null) {
                                    database.deviceQueries.insert(
                                        id = device.id,
                                        name = device.name,
                                        host = device.host,
                                        port = device.port.toLong(),
                                        type = device.type
                                    ).await()
                                }

                                deviceState.socketDevices.add(
                                    device.withCopy(
                                        connectType = ConnectType.New,
                                    )
                                )
                            }

                            try {
                                val result = withTimeout(CONNECT_TIMEOUT * 1000L) {
                                    while (deviceState.connectionRequest[device.id]!!.first == WAITING) {
                                        delay(300L)
                                    }

                                    val roleId = when (deviceState.connectionRequest[device.id]!!.first) {
                                        AUTO_CONNECT, APPROVED -> {
                                            database.deviceConnectQueries.queryRoleIdByIdAndCategory(
                                                device.id,
                                                DeviceCategory.SERVER,
                                            ).executeAsOneOrNullAwait() ?: -1L
                                        }

                                        else -> throw Exception("Connection rejected")
                                    }

                                    LogKit.i("首次连接的设备 ${device.id} 已批准，签发令牌")
                                    deviceCertificateState.setDeviceTokenAndPermission(
                                        device.id,
                                        randomString,
                                        roleId,
                                        requestFingerprint
                                    )
                                    deviceState.remoteDeviceConnections[device.id] = Clock.System.now().toEpochMilliseconds()
                                    DeviceConnectResponse(APPROVED, randomString)
                                }
                                LogKit.d("设备 ${device.id} 连接结果: ${result.connectType}")
                                call.respondProtobuf(result)
                            } catch (e: Exception) {
                                LogKit.w("设备 ${device.id} 连接被拒绝或超时: ${e.message}")
                                deviceState.removeConnectionRequest(device.id)
                                call.respondProtobuf(DeviceConnectResponse(REJECTED, ""))
                            }
                        }
                    } catch (e: Exception) {
                        LogKit.e("连接过程中发生异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "连接过程中发生错误: ${e.message}")
                    }
                }
            }
        }

        private fun ApplicationCall.buildDeviceFingerprint(deviceId: String): DeviceTokenFingerprint {
            val clientIp = request.headers["X-Forwarded-For"]?.split(",")?.firstOrNull()?.trim()
                ?: request.origin.remoteHost
            val userAgent = request.headers["User-Agent"]
            return DeviceTokenFingerprint(
                deviceId = deviceId,
                clientIp = clientIp,
                userAgent = userAgent
            )
        }
    }
}
