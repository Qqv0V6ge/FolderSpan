@file:OptIn(ExperimentalSerializationApi::class)

package com.folderspan.routes

import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType.*
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import com.folderspan.extensions.randomString
import com.folderspan.getSocketDevice
import com.folderspan.security.DeviceConnectChallengeFailure
import com.folderspan.security.DeviceConnectChallengeResult
import com.folderspan.security.MINIMUM_NETWORK_SECURITY_VERSION
import com.folderspan.security.resolveSafeAutoAuthorizeRoleId
import com.folderspan.service.data.*
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import com.folderspan.service.http.client.httpsPortOrFallback
import com.folderspan.service.http.client.normalizedTlsFingerprint
import com.folderspan.service.http.server.resolveDiscoveredHttpDeviceHost
import com.folderspan.service.http.tls.DeviceTlsIdentity
import com.folderspan.service.http.tls.TrustedDeviceCertificateStore
import com.folderspan.ui.state.device.DeviceTokenFingerprint
import com.folderspan.ui.theme.getDefaultColorScheme
import com.folderspan.ui.theme.toSerializable
import com.folderspan.utils.*
import com.folderspan.utils.serializer.SocketDeviceSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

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
        deviceState.rememberDiscoveredHttpDevice(discoveredDevice)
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
    if (body.securityVersion < MINIMUM_NETWORK_SECURITY_VERSION) {
        return protobuf(
            DeviceConnectResponse(
                connectType = REJECTED,
                token = "",
                errorMessage = "客户端安全版本过旧，请升级后重新建立 HTTPS 设备连接。",
            )
        ).copy(statusCode = 426, reasonPhrase = "Upgrade Required")
    }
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
            AUTO_CONNECT -> {
                val safeRoleId = resolveHttpAutoAuthorizeRoleId(database, queriedDevice.roleId)
                if (safeRoleId == null) {
                    LogKit.w("自动连接角色权限过宽或无效，转人工确认: id=${device.id}")
                    waitForDeviceApproval(
                        device = device,
                        token = token,
                        roleId = queriedDevice.roleId,
                        fingerprint = requestFingerprint,
                        requestSource = request.remoteHost,
                    )
                } else {
                    approveAutoConnectedDevice(
                        request = request,
                        connectRequest = body,
                        device = device,
                        token = token,
                        roleId = safeRoleId,
                        fingerprint = requestFingerprint
                    )
                }
            }

            APPROVED, REJECTED -> waitForDeviceApproval(
                device = device,
                token = token,
                roleId = queriedDevice.roleId,
                fingerprint = requestFingerprint,
                requestSource = request.remoteHost,
            )
            else -> DeviceConnectResponse(REJECTED, "")
        }
        database.deviceConnectQueries.updateLastConnectionByCategoryAndId(
            device.id,
            DeviceCategory.SERVER
        ).awaitDatabaseReady()
        return protobuf(response)
    }

    if (autoAuthorizeDeviceConnect) {
        val resolvedRoleId = resolveHttpAutoAuthorizeRoleId(database, autoAuthorizeRoleId)
        if (resolvedRoleId != null) {
            val proofResponse = completeProofBackedAutoConnect(
                request = request,
                connectRequest = body,
                device = device,
                token = token,
                roleId = resolvedRoleId,
                fingerprint = requestFingerprint,
                expectedTlsFingerprint = device.normalizedTlsFingerprint(),
            )
            if (proofResponse.connectType != APPROVED) {
                return protobuf(proofResponse)
            }
            database.deviceConnectQueries.upsert(
                id = device.id,
                connectionType = AUTO_CONNECT,
                category = DeviceCategory.SERVER,
                roleId = resolvedRoleId
            ).awaitDatabaseReady()
            return protobuf(proofResponse)
        }
    }

    return protobuf(
        waitForFirstDeviceApproval(
            device = device,
            token = token,
            fingerprint = requestFingerprint,
            requestSource = request.remoteHost,
        )
    )
}

internal suspend fun RawHttpApiDispatcher.approveAutoConnectedDevice(
    request: RawHttpRequest,
    connectRequest: DeviceConnectRequest,
    device: SocketDevice,
    token: String,
    roleId: Long,
    fingerprint: DeviceTokenFingerprint,
): DeviceConnectResponse {
    val tlsFingerprint = device.normalizedTlsFingerprint()
    if (tlsFingerprint.isBlank()) {
        LogKit.w("自动连接设备缺少 TLS 指纹，转人工确认: id=${device.id}")
        return waitForDeviceApproval(
            device = device,
            token = token,
            roleId = roleId,
            fingerprint = fingerprint,
            requestSource = request.remoteHost,
        )
    }
    if (!TrustedDeviceCertificateStore.has(device.id)) {
        LogKit.w("自动连接设备缺少已保存 TLS 指纹，转人工确认: id=${device.id}")
        return waitForDeviceApproval(
            device = device,
            token = token,
            roleId = roleId,
            fingerprint = fingerprint,
            requestSource = request.remoteHost,
        )
    }
    if (!TrustedDeviceCertificateStore.verify(device.id, tlsFingerprint)) {
        LogKit.w("自动连接设备 TLS 指纹不匹配，拒绝连接: id=${device.id}")
        return DeviceConnectResponse(REJECTED, "")
    }

    return completeProofBackedAutoConnect(
        request = request,
        connectRequest = connectRequest,
        device = device,
        token = token,
        roleId = roleId,
        fingerprint = fingerprint,
        expectedTlsFingerprint = tlsFingerprint,
    )
}

private suspend fun RawHttpApiDispatcher.completeProofBackedAutoConnect(
    request: RawHttpRequest,
    connectRequest: DeviceConnectRequest,
    device: SocketDevice,
    token: String,
    roleId: Long,
    fingerprint: DeviceTokenFingerprint,
    expectedTlsFingerprint: String,
): DeviceConnectResponse {
    if (expectedTlsFingerprint.isBlank()) {
        LogKit.w("自动连接设备缺少 TLS 指纹，拒绝自动授权: id=${device.id}")
        return DeviceConnectResponse(REJECTED, "")
    }
    val requestBinding = request.remoteHost?.takeIf(String::isNotBlank) ?: "unavailable"
    if (connectRequest.challengeId.isBlank()) {
        val challenge = runCatching {
            deviceConnectChallenges.issue(
                deviceId = device.id,
                expectedFingerprint = expectedTlsFingerprint,
                requestBinding = requestBinding,
            )
        }.getOrElse {
            LogKit.w("无法创建设备自动连接挑战: id=${device.id}")
            return DeviceConnectResponse(REJECTED, "")
        }
        return DeviceConnectResponse(
            connectType = WAITING,
            token = "",
            challengeId = challenge.challengeId,
            challenge = challenge.challenge,
            challengeExpiresAtEpochMillis = challenge.expiresAtEpochMillis,
        )
    }
    val result = deviceConnectChallenges.consume(
        challengeId = connectRequest.challengeId,
        deviceId = device.id,
        claimedFingerprint = expectedTlsFingerprint,
        requestBinding = requestBinding,
        certificate = connectRequest.challengeCertificate,
        signature = connectRequest.challengeSignature,
        verifyProof = DeviceTlsIdentity::verifyChallengeProof,
    )
    if (result !is DeviceConnectChallengeResult.Verified) {
        val reason = when (result) {
            DeviceConnectChallengeFailure.EXPIRED -> "expired"
            DeviceConnectChallengeFailure.OWNER_MISMATCH -> "owner-mismatch"
            DeviceConnectChallengeFailure.FINGERPRINT_MISMATCH -> "fingerprint-mismatch"
            DeviceConnectChallengeFailure.INVALID_PROOF -> "invalid-proof"
            null -> "missing-or-replayed"
        }
        LogKit.w("设备自动连接私钥持有证明被拒绝: id=${device.id}, reason=$reason")
        return DeviceConnectResponse(REJECTED, "")
    }
    val safeRoleId = resolveHttpAutoAuthorizeRoleId(database, roleId)
    if (safeRoleId == null) {
        LogKit.w("自动连接角色在令牌签发前变为不安全，拒绝自动授权: id=${device.id}")
        return DeviceConnectResponse(REJECTED, "")
    }
    insertUnknownDeviceIfNeeded(device, ConnectType.UnConnect)
    issueDeviceToken(device, token, safeRoleId, fingerprint)
    return DeviceConnectResponse(APPROVED, token)
}

internal suspend fun RawHttpApiDispatcher.issueDeviceToken(
    device: SocketDevice,
    token: String,
    roleId: Long,
    fingerprint: DeviceTokenFingerprint,
) {
    deviceCertificateState.setDeviceTokenAndPermission(device.id, token, roleId, fingerprint)
    trustDeviceTlsFingerprint(device)
    deviceState.remoteDeviceConnections[device.id] = Clock.System.now().toEpochMilliseconds()
}

internal fun trustDeviceTlsFingerprint(device: SocketDevice) {
    val tlsFingerprint = device.normalizedTlsFingerprint()
    if (tlsFingerprint.isBlank()) return
    TrustedDeviceCertificateStore.save(device.id, tlsFingerprint)
}

internal suspend fun RawHttpApiDispatcher.waitForDeviceApproval(
    device: SocketDevice,
    token: String,
    roleId: Long,
    fingerprint: DeviceTokenFingerprint,
    requestSource: String?,
): DeviceConnectResponse {
    return withPendingDeviceApproval(requestSource) {
        val requestedAt = Clock.System.now().toEpochMilliseconds()
        val requestId = deviceState.beginConnectionRequest(
            deviceId = device.id,
            requestedAt = requestedAt,
            deviceName = device.name
        ) ?: return@withPendingDeviceApproval DeviceConnectResponse(REJECTED, "")
        try {
            withContext(Dispatchers.Main) {
                if (deviceState.socketDevices.none { item -> item.id == device.id }) {
                    deviceState.socketDevices.add(device.withCopy(connectType = ConnectType.UnConnect))
                }
            }
            runCatching {
                withTimeout((CONNECT_TIMEOUT * 1000).milliseconds) {
                    while (deviceState.connectionRequestStatus(device.id, requestId) == WAITING) {
                        delay(1000.milliseconds)
                    }
                    when (deviceState.connectionRequestStatus(device.id, requestId)) {
                        AUTO_CONNECT, APPROVED -> {
                            issueDeviceToken(device, token, roleId, fingerprint)
                            DeviceConnectResponse(APPROVED, token)
                        }

                        else -> throw Exception("Connection rejected")
                    }
                }
            }.getOrElse {
                DeviceConnectResponse(REJECTED, "")
            }
        } finally {
            deviceState.removeConnectionRequest(device.id, requestId)
        }
    }
}

internal suspend fun RawHttpApiDispatcher.waitForFirstDeviceApproval(
    device: SocketDevice,
    token: String,
    fingerprint: DeviceTokenFingerprint,
    requestSource: String?,
): DeviceConnectResponse {
    return withPendingDeviceApproval(requestSource) {
        insertUnknownDeviceIfNeeded(device, ConnectType.New)
        val requestedAt = Clock.System.now().toEpochMilliseconds()
        val requestId = deviceState.beginConnectionRequest(
            deviceId = device.id,
            requestedAt = requestedAt,
            deviceName = device.name
        ) ?: return@withPendingDeviceApproval DeviceConnectResponse(REJECTED, "")
        try {
            runCatching {
                withTimeout((CONNECT_TIMEOUT * 1000).milliseconds) {
                    while (deviceState.connectionRequestStatus(device.id, requestId) == WAITING) {
                        delay(300.milliseconds)
                    }
                    val roleId = when (deviceState.connectionRequestStatus(device.id, requestId)) {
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
                DeviceConnectResponse(REJECTED, "")
            }
        } finally {
            deviceState.removeConnectionRequest(device.id, requestId)
        }
    }
}

private suspend fun RawHttpApiDispatcher.withPendingDeviceApproval(
    requestSource: String?,
    block: suspend () -> DeviceConnectResponse,
): DeviceConnectResponse {
    if (!deviceConnectPendingApprovals.tryAcquire(requestSource)) {
        LogKit.w(
            "设备连接待审批容量已满，快速拒绝: source=" +
                (requestSource?.take(128) ?: "<unknown>")
        )
        return DeviceConnectResponse(
            connectType = REJECTED,
            token = "",
            errorMessage = "待审批连接请求过多，请稍后重试。",
        )
    }
    return try {
        block()
    } finally {
        withContext(NonCancellable) {
            deviceConnectPendingApprovals.release(requestSource)
        }
    }
}

internal suspend fun RawHttpApiDispatcher.insertUnknownDeviceIfNeeded(
    device: SocketDevice,
    connectType: ConnectType,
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

internal suspend fun resolveHttpAutoAuthorizeRoleId(
    database: FolderSpanDatabase,
    preferredRoleId: Long,
): Long? = database.resolveSafeAutoAuthorizeRoleId(preferredRoleId)
