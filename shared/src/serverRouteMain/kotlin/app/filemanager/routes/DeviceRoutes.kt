package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType.*
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.randomString
import app.filemanager.getSocketDevice
import app.filemanager.plugins.*
import app.filemanager.service.data.*
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceTokenFingerprint
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.theme.getDefaultColorScheme
import app.filemanager.ui.theme.toSerializable
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import app.filemanager.utils.executeAsListAwait
import app.filemanager.utils.executeAsOneOrNullAwait
import app.filemanager.utils.serializer.SocketDeviceSerializer
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalSerializationApi::class, ExperimentalTime::class)
fun Route.deviceRoutes(): KoinComponent {
    return object : KoinComponent {
        val settings = createSettings()
        private val database by inject<FileManagerDatabase>()
        private val deviceState by inject<DeviceState>()
        private val deviceCertificateState by inject<DeviceCertificateState>()
        private val mainState by inject<MainState>()
        private val cleanupScope = CoroutineScope(Dispatchers.Default)

        init {
            // 定期清理令牌/设备，5分钟内无心跳
            cleanupScope.launch {
                while (true) {
                    delay(60_000.milliseconds)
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
                val selfDevice = getSocketDevice()
                if (device.id == selfDevice.id) {
                    // 忽略自身 Ping，确保本机不会进入设备列表。
                    call.respondBytes { ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), selfDevice) }
                    return@post
                }
                LogKit.d("收到设备 Ping: id=${device.id}, name=${device.name}, host=${device.host}:${device.port}")
                // 通过ID去重复
                if (deviceState.socketDevices.none { item -> item.id == device.id }) {
                    val localConnect = database.deviceConnectQueries
                        .queryByIdAndCategory(device.id, DeviceCategory.CLIENT)
                        .executeAsOneOrNullAwait()
                    val initialConnectType = when (localConnect?.connectionType) {
                        null -> ConnectType.New
                        else -> ConnectType.UnConnect
                    }
                    deviceState.socketDevices.add(
                        device.withCopy(
                            connectType = initialConnectType,
                        )
                    )
                }
                call.respondBytes {
                    ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), selfDevice)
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
                            val colorScheme = mainState.currentColorSchemes.value?.let { item ->
                                if (request.isDark) item.dark else item.light
                            } ?: getDefaultColorScheme(request.isDark)

                            val response = DeviceThemeResponse(colorScheme = colorScheme.toSerializable())
                            call.respondProtobuf(response)
                        } catch (e: Exception) {
                            LogKit.e("获取主题失败: ${e.message}", e)
                            call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                        }
                    }
                }

                // 心跳（轮询）：用于持续校验 token 是否仍然有效
                route("/heartbeat") {
                    install(AuthRequired)
                    post {
                        try {
                            call.receiveProtobuf<DeviceHeartbeatRequest>()
                            val token = call.getAuthToken()
                            val deviceId = token?.let { item -> deviceCertificateState.getDeviceIdByToken(item) }
                            if (deviceId.isNullOrEmpty()) {
                                LogKit.w("心跳鉴权失败：未找到令牌所属设备")
                                call.respondProtobufFailure(
                                    HttpStatusCode.Unauthorized,
                                    Exception("无效的认证令牌")
                                )
                                return@post
                            }

                            deviceState.remoteDeviceConnections[deviceId] = Clock.System.now().toEpochMilliseconds()
                            val response = DeviceHeartbeatResponse(
                                serverTimeMillis = Clock.System.now().toEpochMilliseconds()
                            )
                            call.respondProtobuf(response)
                        } catch (e: Exception) {
                            LogKit.e("心跳处理失败: ${e.message}", e)
                            call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                        }
                    }
                }

                post("/connect") {
                    try {
                        // 从请求体获取设备连接请求
                        val request = call.receiveProtobuf<DeviceConnectRequest>()
                        val device = request.device
                        val requestFingerprint = call.buildDeviceFingerprint(device.id)
                        val autoAuthorizeDeviceConnect = settings.getBoolean(
                            SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT,
                            false
                        )
                        val autoAuthorizeRoleId = settings.getLong(
                            SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_ROLE_ID,
                            2L
                        )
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
                                    deviceState.remoteDeviceConnections[device.id] =
                                        Clock.System.now().toEpochMilliseconds()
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
                                    if (deviceState.socketDevices.none { item -> item.id == device.id }) {
                                        deviceState.socketDevices.add(
                                            device.withCopy(
                                                connectType = ConnectType.UnConnect,
                                            )
                                        )
                                    }

                                    try {
                                        val result = withTimeout((CONNECT_TIMEOUT * 1000).milliseconds) {
                                            while (deviceState.connectionRequest[device.id]!!.first == WAITING) {
                                                delay(1000.milliseconds)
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
                            if (autoAuthorizeDeviceConnect) {
                                val resolvedRoleId = resolveAutoAuthorizeRoleId(autoAuthorizeRoleId)
                                if (resolvedRoleId != null) {
                                    if (deviceState.socketDevices.none { item -> item.id == device.id }) {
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
                                                connectType = ConnectType.UnConnect,
                                            )
                                        )
                                    }

                                    database.deviceConnectQueries.insert(
                                        device.id,
                                        AUTO_CONNECT,
                                        DeviceCategory.SERVER,
                                        resolvedRoleId
                                    ).await()
                                    deviceCertificateState.setDeviceTokenAndPermission(
                                        device.id,
                                        randomString,
                                        resolvedRoleId,
                                        requestFingerprint
                                    )
                                    deviceState.remoteDeviceConnections[device.id] =
                                        Clock.System.now().toEpochMilliseconds()
                                    LogKit.i(
                                        "设备 ${device.id} 已按设置自动授权，角色ID=$resolvedRoleId"
                                    )
                                    call.respondProtobuf(DeviceConnectResponse(APPROVED, randomString))
                                    return@post
                                }
                                LogKit.w("设备 ${device.id} 自动授权失败：未找到可用角色，回退人工确认")
                            }

                            deviceState.updateConnectionRequest(
                                deviceId = device.id,
                                connectionType = WAITING,
                                requestedAt = Clock.System.now().toEpochMilliseconds(),
                                deviceName = device.name
                            )
                            // 通过ID去重复
                            if (deviceState.socketDevices.none { item -> item.id == device.id }) {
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
                                val result = withTimeout((CONNECT_TIMEOUT * 1000).milliseconds) {
                                    while (deviceState.connectionRequest[device.id]!!.first == WAITING) {
                                        delay(300.milliseconds)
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
                                    deviceState.remoteDeviceConnections[device.id] =
                                        Clock.System.now().toEpochMilliseconds()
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
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }
            }
        }

        private fun ApplicationCall.buildDeviceFingerprint(deviceId: String): DeviceTokenFingerprint {
            val clientIp = request.headers["X-Forwarded-For"]?.split(",")?.firstOrNull()?.trim()
            val userAgent = request.headers["User-Agent"]
            return DeviceTokenFingerprint(
                deviceId = deviceId,
                clientIp = clientIp,
                userAgent = userAgent
            )
        }

        private suspend fun resolveAutoAuthorizeRoleId(preferredRoleId: Long): Long? {
            if (database.deviceRoleQueries.selectById(preferredRoleId).executeAsOneOrNullAwait() != null) {
                return preferredRoleId
            }
            if (preferredRoleId != 2L && database.deviceRoleQueries.selectById(2L).executeAsOneOrNullAwait() != null) {
                return 2L
            }
            return database.deviceRoleQueries.selectAll().executeAsListAwait().firstOrNull()?.id
        }
    }
}
