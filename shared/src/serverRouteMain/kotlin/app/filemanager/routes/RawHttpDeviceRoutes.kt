@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class, kotlin.time.ExperimentalTime::class)

package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType.*
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.extensions.parsePath
import app.filemanager.extensions.randomString
import app.filemanager.getSocketDevice
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.*
import app.filemanager.service.http.client.httpsPortOrFallback
import app.filemanager.service.http.client.normalizedTlsFingerprint
import app.filemanager.service.http.server.resolveDiscoveredHttpDeviceHost
import app.filemanager.service.http.tls.TrustedDeviceCertificateStore
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_BUFFER_BYTES
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_RANGE_BYTES
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.operation.HttpTransferStatusHeaders
import app.filemanager.service.operation.HttpTransferStatusProvider
import app.filemanager.service.operation.HttpTransferRuntimeTuning
import app.filemanager.service.path.DevicePathEntries
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.path.buildProtocolPathEntries
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceTokenFingerprint
import app.filemanager.ui.state.file.*
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.theme.getDefaultColorScheme
import app.filemanager.ui.theme.toSerializable
import app.filemanager.utils.*
import app.filemanager.utils.serializer.SocketDeviceSerializer
import kotlinx.coroutines.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime

internal suspend fun RawHttpApiDispatcher.handlePing(request: RawHttpRequest): RawHttpResponse {
    requireProtobuf(request)?.let { return it }
    if (request.header(DISCOVERY_PING_HEADER) != "true") {
        return protobufFailure(403, AuthorityException("无效的发现请求"))
    }
    val device = ProtoBuf.decodeFromByteArray(SocketDeviceSerializer(), request.body)
    val selfDevice = getSocketDevice()
    if (device.id != selfDevice.id) {
        val discoveredDevice = device.withCopy(
            host = resolveDiscoveredHttpDeviceHost(
                advertisedHost = device.host,
                remoteHost = request.remoteHost,
            ),
            httpsPort = device.httpsPortOrFallback()
        )
        LogKit.d(
            "收到设备 HTTPS Ping: id=${device.id}, name=${device.name}, " +
                "host=${discoveredDevice.host}:${discoveredDevice.httpsPort}"
        )
        deviceState.markHttpDeviceSeen(discoveredDevice.id)
        insertUnknownDeviceIfNeeded(discoveredDevice, app.filemanager.service.data.ConnectType.New)
    }
    return rawBytes(
        ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), selfDevice),
        contentType = PROTOBUF_CONTENT_TYPE
    )
}

internal suspend fun RawHttpApiDispatcher.handleDevice(request: RawHttpRequest): RawHttpResponse {
    requireProtobuf(request)?.let { return it }
    return when (request.path) {
        "/api/devices/theme" -> {
            requireAuth(request)?.let { return it }
            val body = request.decodeProtobuf<DeviceThemeRequest>()
            val colorScheme = mainState.currentColorSchemes.value?.let { item ->
                if (body.isDark) item.dark else item.light
            } ?: getDefaultColorScheme(body.isDark)
            protobuf(DeviceThemeResponse(colorScheme.toSerializable()))
        }

        "/api/devices/heartbeat" -> {
            requireAuth(request)?.let { return it }
            request.decodeProtobuf<DeviceHeartbeatRequest>()
            val token = request.authToken()
            val deviceId = token?.let { item -> deviceCertificateState.getDeviceIdByToken(item) }
                ?: return protobufFailure(401, AuthorityException("无效的认证令牌"))
            deviceState.remoteDeviceConnections[deviceId] = Clock.System.now().toEpochMilliseconds()
            protobuf(DeviceHeartbeatResponse(serverTimeMillis = Clock.System.now().toEpochMilliseconds()))
        }

        "/api/devices/connect" -> handleDeviceConnect(request)
        else -> protobufFailure(404, EmptyDataException())
    }
}

internal suspend fun RawHttpApiDispatcher.handleDeviceConnect(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<DeviceConnectRequest>()
    val device = body.device
    val requestFingerprint = request.buildDeviceFingerprint(device.id)
    val autoAuthorizeDeviceConnect = settings.getBoolean(
        SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT,
        false
    )
    val autoAuthorizeRoleId = settings.getLong(SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_ROLE_ID, 2L)
    LogKit.i("收到 HTTPS 设备连接请求: id=${device.id}, name=${device.name}, host=${device.host}:${device.httpsPort}")

    val queriedDevice = database.deviceConnectQueries
        .queryByIdAndCategory(device.id, DeviceCategory.SERVER)
        .executeAsOneOrNullAwait()
    val token = 32.randomString()

    if (queriedDevice != null) {
        val response = when (queriedDevice.connectionType) {
            PERMANENTLY_BANNED -> DeviceConnectResponse(REJECTED, "")
            AUTO_CONNECT -> approveAutoConnectedDevice(
                device = device,
                token = token,
                roleId = queriedDevice.roleId,
                fingerprint = requestFingerprint
            )

            APPROVED, REJECTED -> waitForDeviceApproval(device, token, queriedDevice.roleId, requestFingerprint)
            else -> DeviceConnectResponse(REJECTED, "")
        }
        database.deviceConnectQueries.updateLastConnectionByCategoryAndId(
            device.id,
            DeviceCategory.SERVER
        ).awaitDatabaseReady()
        return protobuf(response)
    }

    if (autoAuthorizeDeviceConnect) {
        val resolvedRoleId = resolveAutoAuthorizeRoleId(autoAuthorizeRoleId)
        if (resolvedRoleId != null) {
            insertUnknownDeviceIfNeeded(device, app.filemanager.service.data.ConnectType.UnConnect)
            database.deviceConnectQueries.upsert(
                id = device.id,
                connectionType = AUTO_CONNECT,
                category = DeviceCategory.SERVER,
                roleId = resolvedRoleId
            ).awaitDatabaseReady()
            issueDeviceToken(device, token, resolvedRoleId, requestFingerprint)
            return protobuf(DeviceConnectResponse(APPROVED, token))
        }
    }

    insertUnknownDeviceIfNeeded(device, app.filemanager.service.data.ConnectType.New)
    return protobuf(waitForFirstDeviceApproval(device, token, requestFingerprint))
}

internal suspend fun RawHttpApiDispatcher.approveAutoConnectedDevice(
    device: SocketDevice,
    token: String,
    roleId: Long,
    fingerprint: DeviceTokenFingerprint,
): DeviceConnectResponse {
    val tlsFingerprint = device.normalizedTlsFingerprint()
    if (tlsFingerprint.isBlank()) {
        LogKit.w("自动连接设备缺少 TLS 指纹，转人工确认: id=${device.id}")
        return waitForDeviceApproval(device, token, roleId, fingerprint)
    }
    if (!TrustedDeviceCertificateStore.has(device.id)) {
        LogKit.w("自动连接设备缺少已保存 TLS 指纹，转人工确认: id=${device.id}")
        return waitForDeviceApproval(device, token, roleId, fingerprint)
    }
    if (!TrustedDeviceCertificateStore.verify(device.id, tlsFingerprint)) {
        LogKit.w("自动连接设备 TLS 指纹不匹配，拒绝连接: id=${device.id}")
        return DeviceConnectResponse(REJECTED, "")
    }

    issueDeviceToken(device, token, roleId, fingerprint)
    return DeviceConnectResponse(APPROVED, token)
}

internal fun RawHttpApiDispatcher.issueDeviceToken(
    device: SocketDevice,
    token: String,
    roleId: Long,
    fingerprint: DeviceTokenFingerprint,
) {
    deviceCertificateState.setDeviceTokenAndPermission(device.id, token, roleId, fingerprint)
    trustDeviceTlsFingerprint(device)
    deviceState.remoteDeviceConnections[device.id] = Clock.System.now().toEpochMilliseconds()
}

internal fun RawHttpApiDispatcher.trustDeviceTlsFingerprint(device: SocketDevice) {
    val tlsFingerprint = device.normalizedTlsFingerprint()
    if (tlsFingerprint.isBlank()) return
    TrustedDeviceCertificateStore.save(device.id, tlsFingerprint)
}

internal suspend fun RawHttpApiDispatcher.waitForDeviceApproval(
    device: SocketDevice,
    token: String,
    roleId: Long,
    fingerprint: DeviceTokenFingerprint,
): DeviceConnectResponse {
    deviceState.updateConnectionRequest(
        deviceId = device.id,
        connectionType = WAITING,
        requestedAt = Clock.System.now().toEpochMilliseconds(),
        deviceName = device.name
    )
    withContext(Dispatchers.Main) {
        if (deviceState.socketDevices.none { item -> item.id == device.id }) {
            deviceState.socketDevices.add(device.withCopy(connectType = app.filemanager.service.data.ConnectType.UnConnect))
        }
    }
    return runCatching {
        withTimeout((CONNECT_TIMEOUT * 1000).milliseconds) {
            while (deviceState.connectionRequest[device.id]!!.first == WAITING) {
                delay(1000.milliseconds)
            }
            when (deviceState.connectionRequest[device.id]!!.first) {
                AUTO_CONNECT, APPROVED -> {
                    issueDeviceToken(device, token, roleId, fingerprint)
                    DeviceConnectResponse(APPROVED, token)
                }

                else -> throw Exception("Connection rejected")
            }
        }
    }.getOrElse {
        deviceState.removeConnectionRequest(device.id)
        DeviceConnectResponse(REJECTED, "")
    }
}

internal suspend fun RawHttpApiDispatcher.waitForFirstDeviceApproval(
    device: SocketDevice,
    token: String,
    fingerprint: DeviceTokenFingerprint,
): DeviceConnectResponse {
    deviceState.updateConnectionRequest(
        deviceId = device.id,
        connectionType = WAITING,
        requestedAt = Clock.System.now().toEpochMilliseconds(),
        deviceName = device.name
    )
    return runCatching {
        withTimeout((CONNECT_TIMEOUT * 1000).milliseconds) {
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
            issueDeviceToken(device, token, roleId, fingerprint)
            DeviceConnectResponse(APPROVED, token)
        }
    }.getOrElse {
        deviceState.removeConnectionRequest(device.id)
        DeviceConnectResponse(REJECTED, "")
    }
}

internal suspend fun RawHttpApiDispatcher.insertUnknownDeviceIfNeeded(
    device: SocketDevice,
    connectType: app.filemanager.service.data.ConnectType,
) {
    withContext(Dispatchers.Main) {
        val index = deviceState.socketDevices.indexOfFirst { item -> item.id == device.id }
        if (index == -1) {
            deviceState.socketDevices.add(device.withCopy(connectType = connectType))
        } else {
            val existing = deviceState.socketDevices[index]
            if (!existing.hasActiveConnection()) {
                deviceState.socketDevices[index] = device.withCopy(connectType = existing.connectType)
            }
        }
    }
    val deviceData = database.deviceQueries.queryById(device.id).executeAsOneOrNullAwait()
    if (deviceData == null) {
        database.deviceQueries.insert(
            id = device.id,
            name = device.name,
            host = device.host,
            port = device.httpsPort.toLong(),
            type = device.type
        ).awaitDatabaseReady()
    } else {
        if (
            deviceData.host != device.host ||
            deviceData.port != device.httpsPort.toLong() ||
            deviceData.type != device.type
        ) {
            database.deviceQueries.updateEndpointById(
                host = device.host,
                port = device.httpsPort.toLong(),
                type = device.type,
                id = device.id,
            ).awaitDatabaseReady()
            SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
        }
        if (deviceData.name != device.name && deviceData.hasRemarks == false) {
            database.deviceQueries.updateNameAndTypeById(device.name, device.type, device.id)
                .awaitDatabaseReady()
            SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
        }
    }
}

internal suspend fun RawHttpApiDispatcher.resolveAutoAuthorizeRoleId(preferredRoleId: Long): Long? {
    if (database.deviceRoleQueries.selectById(preferredRoleId).executeAsOneOrNullAwait() != null) {
        return preferredRoleId
    }
    if (preferredRoleId != 2L && database.deviceRoleQueries.selectById(2L).executeAsOneOrNullAwait() != null) {
        return 2L
    }
    return database.deviceRoleQueries.selectAll().executeAsListAwait().firstOrNull()?.id
}
