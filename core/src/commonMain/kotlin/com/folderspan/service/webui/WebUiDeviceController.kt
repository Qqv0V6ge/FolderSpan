package com.folderspan.service.webui

import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.notification.DeviceConnectActionResult
import com.folderspan.notification.handleDeviceConnectRequest
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.data.ConnectType
import com.folderspan.service.http.server.SocketClientIPEnum
import com.folderspan.service.http.server.getAllIPAddresses
import com.folderspan.service.http.tls.DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import com.folderspan.service.http.tls.SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import com.folderspan.service.http.tls.containsMessage
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.executeAsListAwait
import com.folderspan.utils.executeAsOneOrNullAwait
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import strings.AppStrings

class WebUiDeviceController(
    private val state: DeviceState,
    private val database: FolderSpanDatabase,
) {
    private val decisionMutex = Mutex()

    suspend fun snapshot(): WebUiDevicesSnapshot {
        val roles = database.deviceRoleQueries.selectAll().executeAsListAwait()
            .map { WebUiDeviceRole(it.id, it.name) }
        val addresses = getAllIPAddresses(SocketClientIPEnum.ALL)
        return withContext(Dispatchers.Main) {
            WebUiDevicesSnapshot(
                discovered = state.socketDevices.map { it.publicCopy() },
                requests = state.connectionRequest.mapNotNull { (id, request) ->
                    if (request.first != DeviceConnectType.WAITING) return@mapNotNull null
                    state.socketDevices.firstOrNull { it.id == id }?.let {
                        WebUiDeviceRequest(it.publicCopy(), request.second)
                    }
                },
                roles = roles,
                localAddresses = addresses,
                port = SettingsUtils.fileShare.getPort(),
                failureDevice = state.httpDeviceConnectionFailure.value?.device?.publicCopy(),
                failureMessage = state.httpDeviceConnectionFailure.value?.error?.let { error ->
                    when {
                        error.containsMessage(DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE) -> DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
                        error.containsMessage(SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE) -> SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
                        else -> AppStrings.ui_connection_failed
                    }
                }.orEmpty(),
            )
        }
    }

    suspend fun apply(intent: WebUiIntent) = withContext(Dispatchers.Main) {
        when (intent.type) {
            WebUiIntentType.ConnectDevice -> {
                if (intent.deviceHost.isNotBlank()) {
                    val host = intent.deviceHost.trim().removeSurrounding("[", "]")
                    require(host.length <= 253 && host.matches(Regex("[a-zA-Z0-9.:%_-]+"))) { "invalid device address" }
                    require(intent.devicePort in 1..65535) { "invalid device port" }
                    state.connectDeviceByAddress(host, intent.devicePort, background = true)
                        ?: error("device was not found")
                } else {
                    val device = findDevice(intent)
                    if (device.hasActiveConnection()) return@withContext
                    if (device.connectType == ConnectType.New || intent.autoConnect) {
                        state.confirmNewDeviceConnection(device, intent.autoConnect)
                    } else {
                        state.updateSocketDeviceConnectType(device, ConnectType.Loading)
                        state.connectInBackground(device)
                    }
                }
            }
            WebUiIntentType.DisconnectDevice -> state.disconnectSocketDevice(findDevice(intent))
            WebUiIntentType.DecideDeviceRequest -> decisionMutex.withLock {
                val request = state.connectionRequest[intent.deviceId]
                require(request?.first == DeviceConnectType.WAITING && request.second == intent.requestedAt) {
                    "device request has expired"
                }
                val decision = DeviceConnectType.entries.firstOrNull { it.name == intent.deviceDecision }
                require(decision in setOf(DeviceConnectType.APPROVED, DeviceConnectType.AUTO_CONNECT, DeviceConnectType.REJECTED, DeviceConnectType.PERMANENTLY_BANNED)) {
                    "invalid device decision"
                }
                if (decision == DeviceConnectType.REJECTED) {
                    state.updateConnectionRequest(intent.deviceId, decision, request.second)
                } else {
                    if (decision != DeviceConnectType.PERMANENTLY_BANNED) {
                        require(database.deviceRoleQueries.selectById(intent.roleId).executeAsOneOrNullAwait() != null) {
                            "device role was not found"
                        }
                    }
                    val result = handleDeviceConnectRequest(findDevice(intent), requireNotNull(decision), database, state, intent.roleId)
                    check(result == DeviceConnectActionResult.Completed) { "device role is required" }
                }
            }
            WebUiIntentType.DismissDeviceFailure, WebUiIntentType.TrustDeviceCertificate -> {
                val failure = state.httpDeviceConnectionFailure.value ?: return@withContext
                require(failure.device.id == intent.deviceId && failure.device.tlsFingerprintSha256 == intent.deviceFingerprint) {
                    "device connection failure has changed"
                }
                if (intent.type == WebUiIntentType.TrustDeviceCertificate) {
                    state.trustHttpDeviceConnectionFailureNewCertificateAndConnect()
                } else {
                    state.consumeHttpDeviceConnectionFailure()
                }
            }
            else -> error("unsupported device intent")
        }
        Unit
    }

    suspend fun roots(deviceId: String) = withContext(Dispatchers.Main) {
        val device = state.resolveConnectedDevice(deviceId) ?: error("device is disconnected")
        device.paths.getRootPaths().getOrThrow()
    }

    fun pathSeparator(deviceId: String): String =
        state.socketDevices.firstOrNull { it.id == deviceId }?.pathSeparator ?: error("device was not found")

    private fun findDevice(intent: WebUiIntent): SocketDevice =
        state.socketDevices.firstOrNull { it.id == intent.deviceId && it.transportType == intent.deviceTransport }
            ?: error("device was not found")
}

private fun SocketDevice.publicCopy(): SocketDevice = copy(token = "", shareConnectNonce = "")
