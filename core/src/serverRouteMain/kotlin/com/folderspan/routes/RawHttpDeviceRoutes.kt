@file:OptIn(ExperimentalSerializationApi::class)

package com.folderspan.routes

import com.folderspan.service.account.ACCOUNT_DEVICE_CHALLENGE_HEADER
import com.folderspan.service.account.ACCOUNT_DEVICE_CONNECT_PURPOSE
import com.folderspan.service.account.ACCOUNT_DEVICE_DISCOVERY_PURPOSE
import com.folderspan.service.account.AccountDeviceLanDecision
import com.folderspan.service.account.AccountDeviceProofContext
import com.folderspan.service.account.AccountDeviceProofVerification
import com.folderspan.service.account.accountDeviceSha256
import com.folderspan.service.account.createAccountDeviceProof
import com.folderspan.service.account.resolveAccountDevicePreferredRoleId
import com.folderspan.service.account.resolveAccountDeviceLanDecision
import com.folderspan.service.account.toHeaders
import com.folderspan.service.account.verifyAccountDeviceProof

import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType.*
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import com.folderspan.extensions.randomString
import com.folderspan.getSocketDevice
import com.folderspan.service.data.*
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import com.folderspan.service.http.client.httpsPortOrFallback
import com.folderspan.service.http.client.normalizedTlsFingerprint
import com.folderspan.service.http.server.resolveDiscoveredHttpDeviceHost
import com.folderspan.service.http.tls.TrustedDeviceCertificateStore
import com.folderspan.ui.state.device.DeviceTokenFingerprint
import com.folderspan.ui.theme.getDefaultColorScheme
import com.folderspan.ui.theme.toSerializable
import com.folderspan.utils.*
import com.folderspan.utils.serializer.SocketDeviceSerializer
import kotlinx.coroutines.Dispatchers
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
        deviceState.markHttpDeviceSeen(discoveredDevice.id)
        insertUnknownDeviceIfNeeded(discoveredDevice, ConnectType.New)
    }
    val responseBody = ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), selfDevice)
    val challenge = request.header(ACCOUNT_DEVICE_CHALLENGE_HEADER).orEmpty()
    val proof = challenge.takeIf(String::isNotBlank)?.let {
        createAccountDeviceProof(
            AccountDeviceProofContext(
                purpose = ACCOUNT_DEVICE_DISCOVERY_PURPOSE,
                signerDeviceKey = selfDevice.id,
                targetDeviceKey = device.id,
                targetPath = "/ping",
                nonce = challenge,
                issuedAtEpochSeconds = Clock.System.now().epochSeconds,
                payloadSha256 = responseBody.accountDeviceSha256(),
            )
        )
    }
    return rawBytes(
        responseBody,
        contentType = PROTOBUF_CONTENT_TYPE,
        headers = commonHeaders() + proof?.toHeaders().orEmpty(),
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
            deviceState.markRemoteDeviceConnected(deviceId)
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

    if (queriedDevice?.connectionType == PERMANENTLY_BANNED) {
        return protobuf(DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD))
    }

    val accountFeatureEnabled = settings.getBoolean(
        SettingsUtils.KEY_FILE_SHARE_ACCOUNT_DEVICE_AUTO_CONNECT_ENABLED,
        false,
    )
    val trustSnapshot = accountDeviceTrustRegistry.state.value
    val nowEpochMillis = Clock.System.now().toEpochMilliseconds()
    val accountProof = body.accountDeviceProof
    if (body.authorizationMode == DeviceConnectAuthorizationMode.UNSPECIFIED) {
        LogKit.w("拒绝设备连接：请求缺少授权模式")
        return protobuf(DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD))
    }
    val accountAuthorizationRequested =
        body.authorizationMode == DeviceConnectAuthorizationMode.ACCOUNT_DEVICE
    if (accountAuthorizationRequested != (accountProof != null)) {
        LogKit.w("拒绝设备连接：授权模式与账号设备证明不一致")
        return protobuf(DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD))
    }
    val proofVerification = if (!accountAuthorizationRequested || !accountFeatureEnabled) {
        AccountDeviceProofVerification.Missing
    } else {
        val verifiedAccountProof = accountProof
            ?: return protobuf(DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD))
        val unsignedBody = body.copy(accountDeviceProof = null)
        verifyAccountDeviceProof(
            proof = verifiedAccountProof,
            snapshot = trustSnapshot,
            context = AccountDeviceProofContext(
                purpose = ACCOUNT_DEVICE_CONNECT_PURPOSE,
                signerDeviceKey = device.id,
                targetDeviceKey = getSocketDevice().id,
                targetPath = "/api/devices/connect",
                nonce = verifiedAccountProof.nonce,
                issuedAtEpochSeconds = verifiedAccountProof.issuedAtEpochSeconds,
                payloadSha256 = ProtoBufCodec.encode(unsignedBody).accountDeviceSha256(),
            ),
            nowEpochMillis = nowEpochMillis,
            replayCache = accountDeviceNonceReplayCache,
        )
    }
    val accountDecision = if (accountAuthorizationRequested) {
        resolveAccountDeviceLanDecision(
            featureEnabled = accountFeatureEnabled,
            snapshot = trustSnapshot,
            nowEpochMillis = nowEpochMillis,
            deviceKey = device.id,
            proofVerification = proofVerification,
            permanentlyRejected = false,
            connectedOrConnecting = false,
        )
    } else {
        AccountDeviceLanDecision.DeferToExistingFlow
    }

    if (accountAuthorizationRequested && accountDecision != AccountDeviceLanDecision.AutoConnect) {
        LogKit.w("拒绝账号设备连接：身份证明校验未通过，类别=${proofVerification.name}")
        return protobuf(DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD))
    }

    if (
        accountDecision == AccountDeviceLanDecision.AutoConnect &&
        queriedDevice?.connectionType != AUTO_CONNECT
    ) {
        val roleId = resolveAutoAuthorizeRoleId(
            resolveAccountDevicePreferredRoleId(queriedDevice?.roleId)
        )
        if (roleId == null) {
            LogKit.w("拒绝账号设备连接：没有可用的最小权限角色")
            return protobuf(DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD))
        }
        insertUnknownDeviceIfNeeded(device, ConnectType.UnConnect)
        issueDeviceToken(device, token, roleId, requestFingerprint)
        deviceState.markAccountDeviceAutoAuthorized(device.id)
        if (queriedDevice != null) {
            database.deviceConnectQueries.updateLastConnectionByCategoryAndId(
                device.id,
                DeviceCategory.SERVER,
            ).awaitDatabaseReady()
        }
        return protobuf(
            DeviceConnectResponse(
                connectType = APPROVED,
                token = token,
                authorizationMode = DeviceConnectAuthorizationMode.ACCOUNT_DEVICE,
            )
        )
    }

    if (queriedDevice != null) {
        val response = when (queriedDevice.connectionType) {
            PERMANENTLY_BANNED -> DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD)
            AUTO_CONNECT -> approveAutoConnectedDevice(
                device = device,
                token = token,
                roleId = queriedDevice.roleId,
                fingerprint = requestFingerprint
            )

            APPROVED, REJECTED -> waitForDeviceApproval(device, token, queriedDevice.roleId, requestFingerprint)
            else -> DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD)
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
            insertUnknownDeviceIfNeeded(device, ConnectType.UnConnect)
            database.deviceConnectQueries.upsert(
                id = device.id,
                connectionType = AUTO_CONNECT,
                category = DeviceCategory.SERVER,
                roleId = resolvedRoleId
            ).awaitDatabaseReady()
            issueDeviceToken(device, token, resolvedRoleId, requestFingerprint)
            return protobuf(DeviceConnectResponse(APPROVED, token, DeviceConnectAuthorizationMode.STANDARD))
        }
    }

    insertUnknownDeviceIfNeeded(device, ConnectType.New)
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
        return DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD)
    }

    issueDeviceToken(device, token, roleId, fingerprint)
    return DeviceConnectResponse(APPROVED, token, DeviceConnectAuthorizationMode.STANDARD)
}

internal suspend fun RawHttpApiDispatcher.issueDeviceToken(
    device: SocketDevice,
    token: String,
    roleId: Long,
    fingerprint: DeviceTokenFingerprint,
) {
    deviceState.registerRemoteDeviceConnection(device.id, token, roleId, fingerprint)
    trustDeviceTlsFingerprint(device)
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
): DeviceConnectResponse {
    deviceState.updateConnectionRequest(
        deviceId = device.id,
        connectionType = WAITING,
        requestedAt = Clock.System.now().toEpochMilliseconds(),
        deviceName = device.name
    )
    withContext(Dispatchers.Main) {
        if (deviceState.socketDevices.none { item -> item.id == device.id }) {
            deviceState.socketDevices.add(device.withCopy(connectType = ConnectType.UnConnect))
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
                    DeviceConnectResponse(APPROVED, token, DeviceConnectAuthorizationMode.STANDARD)
                }

                else -> throw Exception("Connection rejected")
            }
        }
    }.getOrElse {
        deviceState.removeConnectionRequest(device.id)
        DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD)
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
            DeviceConnectResponse(APPROVED, token, DeviceConnectAuthorizationMode.STANDARD)
        }
    }.getOrElse {
        deviceState.removeConnectionRequest(device.id)
        DeviceConnectResponse(REJECTED, "", DeviceConnectAuthorizationMode.STANDARD)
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

internal suspend fun RawHttpApiDispatcher.resolveAutoAuthorizeRoleId(preferredRoleId: Long): Long? {
    if (database.deviceRoleQueries.selectById(preferredRoleId).executeAsOneOrNullAwait() != null) {
        return preferredRoleId
    }
    if (preferredRoleId != 2L && database.deviceRoleQueries.selectById(2L).executeAsOneOrNullAwait() != null) {
        return 2L
    }
    return database.deviceRoleQueries.selectAll().executeAsListAwait().firstOrNull()?.id
}
