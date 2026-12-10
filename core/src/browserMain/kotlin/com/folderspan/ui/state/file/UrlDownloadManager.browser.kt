package com.folderspan.ui.state.file

import com.folderspan.service.http.clipboard.DEFAULT_DOWNLOAD_CONNECTIONS
import com.folderspan.service.http.clipboard.DownloadRequestOptions
import com.folderspan.service.http.clipboard.MAX_DOWNLOAD_CONNECTIONS

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkProtocol
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.file.DeviceFileClient
import com.folderspan.service.network.StorageContentPlatform
import com.folderspan.service.network.StorageReference
import com.folderspan.service.session.HostDeviceFileClient
import com.folderspan.service.webui.WebUiDeviceDownloadRelay
import com.folderspan.service.webui.WebUiDownloadAction
import com.folderspan.service.webui.WebUiDownloadAdmission
import com.folderspan.service.webui.WebUiDownloadClient
import com.folderspan.service.webui.WebUiDownloadContent
import com.folderspan.service.webui.WebUiDownloadEndpoint
import com.folderspan.service.webui.WebUiDownloadSource
import com.folderspan.service.webui.WebUiDownloadStatus
import com.folderspan.service.webui.WebUiDownloadTarget
import com.folderspan.service.webui.WebUiManagementConnection
import korlibs.crypto.sha256
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import strings.AppStrings

internal actual fun createPlatformUrlDownloadManager(fileState: FileState): UrlDownloadManager? =
    WebUiDownloadClient.current()?.let { BrowserUrlDownloadManager(fileState, it) }

private class BrowserUrlDownloadManager(
    private val fileState: FileState,
    private val client: WebUiDownloadClient,
) : UrlDownloadManager {
    override val supportsSourceProbe: Boolean get() = client.canSubmitSource && client.supportsSourceProbe

    override suspend fun testConnection(url: String, options: DownloadRequestOptions) =
        client.testConnection(source(url, options.cookie, options.authorization, options.connections, options.headers))

    override val supportsRequestOptions: Boolean get() = client.supportsRequestOptions
    override val maximumConnections: Int get() = client.maximumConnections.coerceIn(1, MAX_DOWNLOAD_CONNECTIONS)
    override val canSubmitSource: Boolean get() = client.canSubmitSource
    override val hasWritableTargets: Boolean
        get() = "local" in client.destinations || fileState.networkState.networks.any(::supportsTarget) ||
            fileState.deviceState.devices.any(::supportsTarget)
    override val supportsConfirmedRanges: Boolean get() = false

    override fun destinationLabel(target: CopyDestination): String =
        if (target.directory.location.protocol == FileProtocol.Local) hostDestinationLabel(client.hostLabel)
        else target.connectionName

    override val tasks = flow {
        while (true) {
            emit(client.list().map { task ->
                val label = when (task.target.endpoint.kind) {
                    "network" -> networkFor(task.target.endpoint.id)?.name ?: AppStrings.message_task_target_network_disconnected
                    "device" -> deviceFor(task.target.endpoint.id)?.name ?: AppStrings.message_task_target_device_disconnected
                    else -> hostDestinationLabel(client.hostLabel)
                }
                task.toItem(label)
            })
            delay(1_500)
        }
    }

    override fun supportsTarget(desk: DiskBase): Boolean = when (desk) {
        is Local -> "local" in client.destinations
        is Network -> client.supportsNetworkDestination(desk.protocol) && desk.menuPermission.paste &&
            (desk.extras.contentEncryption == null ||
                desk.protocol == NetworkProtocol.WebDav.name && desk.extras.contentEncryption?.enabled == true)
        is Device -> "device" in client.destinations && (
            desk.downloadHandle() != null ||
                client.supportsDeviceRelay && desk.transportType == DeviceTransportType.WebRtc
            )
        else -> false
    }

    override fun conflictModes(protocol: FileProtocol): List<DownloadConflictMode> =
        if (client.supportsConflictModes) super.conflictModes(protocol) else listOf(DownloadConflictMode.Ask)

    override suspend fun enqueue(
        url: String,
        fileName: String,
        target: CopyDestination,
        startImmediately: Boolean,
        requestId: String,
        cookie: String,
        authorization: String,
        connections: Int,
        headers: Map<String, String>,
        conflictMode: DownloadConflictMode?,
    ) {
        require(target.unavailableReason == null && target.directory.isDirectory)
        val location = target.directory.location
        require(conflictMode == null || conflictMode in conflictModes(location.protocol))
        val endpoint = when (location.protocol) {
            FileProtocol.Local -> {
                require(supportsTarget(Local()))
                WebUiDownloadEndpoint("local")
            }
            FileProtocol.Network -> {
                val network = fileState.networkState.networks.firstOrNull { it.protocolId == location.protocolId }
                    ?.takeIf(::supportsTarget) ?: error(AppStrings.message_task_target_network_disconnected)
                val directoryId = location.storageReference?.id?.takeIf {
                    it.isNotEmpty() && network.protocol != NetworkProtocol.WebDav.name
                }
                WebUiDownloadEndpoint("network", network.downloadIdentity(), directoryId)
            }
            FileProtocol.Device -> WebUiDownloadEndpoint("device", location.protocolId)
            else -> error(AppStrings.ui_target_endpoint_unavailable)
        }
        val binding = bind(endpoint, location.storageReference)
        client.submit(WebUiDownloadAdmission(
            requestId,
            WebUiDownloadTarget(endpoint, location.path, fileName),
            source(url, cookie, authorization, connections, headers),
            startImmediately,
            binding.handle,
            binding.content,
            conflictMode.takeIf { client.supportsConflictModes },
        ))
    }

    override suspend fun startOrResume(id: String, status: UrlDownloadStatus, keepBoth: Boolean): Boolean {
        val action = when {
            keepBoth -> WebUiDownloadAction.KeepBoth
            status == UrlDownloadStatus.WaitingToStart -> WebUiDownloadAction.Start
            else -> WebUiDownloadAction.Resume
        }
        return control(id, action)
    }

    override suspend fun resolveNameConflict(id: String, mode: DownloadConflictMode): Boolean = when (mode) {
        DownloadConflictMode.KeepBoth -> control(id, WebUiDownloadAction.KeepBoth)
        DownloadConflictMode.Overwrite ->
            client.supportsConflictModes && client.get(id).target.endpoint.kind == "local" &&
                control(id, WebUiDownloadAction.Overwrite)
        DownloadConflictMode.Ask -> false
    }

    override suspend fun pause(id: String) = control(id, WebUiDownloadAction.Pause)

    override suspend fun cancel(id: String) = control(id, WebUiDownloadAction.Cancel)

    override suspend fun restart(id: String) = control(id, WebUiDownloadAction.Restart)

    override suspend fun updateSource(
        id: String, url: String, cookie: String, authorization: String, connections: Int, headers: Map<String, String>,
    ): Boolean {
        client.updateSource(id, source(url, cookie, authorization, connections, headers))
        return true
    }

    private fun source(
        url: String, cookie: String, authorization: String, connections: Int, headers: Map<String, String>,
    ): WebUiDownloadSource {
        val options = DownloadRequestOptions(connections, cookie, authorization, headers)
        val requestedConnections = options.connections.takeUnless { it == DEFAULT_DOWNLOAD_CONNECTIONS }
        check(supportsRequestOptions || (requestedConnections == null && options.headers.isEmpty()))
        check(requestedConnections == null || requestedConnections <= maximumConnections)
        return WebUiDownloadSource(url, options.cookie, options.authorization, requestedConnections, options.headers)
    }

    override suspend fun openLocation(id: String) {
        val task = client.get(id)
        check(task.progress.state == "completed")
        client.requireCurrent()
        when (task.target.endpoint.kind) {
            "local" -> fileState.updateDesk(FileProtocol.Local, Local(), pathOverride = task.target.directory)
            "network" -> {
                val network = networkFor(task.target.endpoint.id)
                    ?: error(AppStrings.message_task_target_network_disconnected)
                fileState.updateDesk(FileProtocol.Network, network, pathOverride = task.target.directory)
            }
            "device" -> {
                val device = deviceFor(task.target.endpoint.id)
                    ?: error(AppStrings.message_task_target_device_disconnected)
                fileState.updateDesk(FileProtocol.Device, device, pathOverride = task.target.directory)
            }
            else -> error(AppStrings.ui_target_endpoint_unavailable)
        }
    }

    private suspend fun control(id: String, action: WebUiDownloadAction): Boolean {
        val binding = when (action) {
            WebUiDownloadAction.Start, WebUiDownloadAction.Resume,
            WebUiDownloadAction.Restart, WebUiDownloadAction.KeepBoth, WebUiDownloadAction.Overwrite -> bind(client.get(id).target.endpoint)
            else -> DestinationBinding()
        }
        client.control(id, action, binding.handle, binding.content)
        return true
    }

    private data class DestinationBinding(val handle: String? = null, val content: WebUiDownloadContent? = null)

    private suspend fun bind(endpoint: WebUiDownloadEndpoint, reference: StorageReference? = null): DestinationBinding {
        client.requireCurrent()
        return when (endpoint.kind) {
            "local" -> DestinationBinding()
            "network" -> {
                check(canSubmitSource)
                val network = networkFor(endpoint.id)?.takeIf(::supportsTarget)
                    ?: error(AppStrings.message_task_target_network_disconnected)
                val config = network.connectionConfig()
                if (config.extras.contentEncryption == null) {
                    DestinationBinding(handle = client.openNetworkDestination(config))
                } else {
                    DestinationBinding(content = StorageContentPlatform.downloadAuthorization(config, reference))
                }
            }
            "device" -> {
                val device = deviceFor(endpoint.id)?.takeIf(::supportsTarget)
                    ?: error(AppStrings.message_task_target_device_disconnected)
                DestinationBinding(handle = device.downloadHandle() ?: relayHandle(device))
            }
            else -> error(AppStrings.ui_target_endpoint_unavailable)
        }
    }

    private fun networkFor(identity: String?): Network? =
        fileState.networkState.networks.firstOrNull { it.downloadIdentity() == identity }

    private fun deviceFor(identity: String?): Device? =
        identity?.let { fileState.deviceState.resolveConnectedDevice(deviceId = it, preferredDevice = null) }

    private suspend fun relayHandle(device: Device): String = deviceRelays.withLock {
        client.requireCurrent()
        if (relaySession !== client.connection) {
            relaySession = client.connection
            relayBindings.clear()
        }
        relayBindings.values.removeAll { !it.relay.isActive }
        val primary = device.files.downloadTransferClient()
        val previous = relayBindings[device.id]
        if (previous?.primary === primary) {
            return@withLock previous.relay.handle
        }
        previous?.relay?.close()
        check(canSubmitSource)
        val carrier = fileState.deviceState.openWebRtcDownloadRelay(device.id)
            ?: error(AppStrings.message_task_target_device_disconnected)
        val relay = WebUiDeviceDownloadRelay.open(client, fileState.mainScope, carrier)
        relayBindings[device.id] = RelayBinding(primary, relay)
        relay.handle
    }

    private data class RelayBinding(val primary: DeviceFileClient, val relay: WebUiDeviceDownloadRelay)

    companion object {
        private val deviceRelays = Mutex()
        private var relaySession: WebUiManagementConnection? = null
        private val relayBindings = mutableMapOf<String, RelayBinding>()
    }
}

private fun Network.downloadIdentity(): String = protocolId.encodeToByteArray().sha256().hexLower

private fun Device.downloadHandle(): String? =
    runCatching { (files.downloadTransferClient() as? HostDeviceFileClient)?.downloadHostHandle }.getOrNull()

private fun hostDestinationLabel(hostLabel: String): String =
    AppStrings.download_manager_runtime_destination.format(arg0 = hostLabel)

private fun WebUiDownloadStatus.toItem(destinationLabel: String): UrlDownloadItem {
    val status = when (progress.state) {
        "waiting_to_start" -> UrlDownloadStatus.WaitingToStart
        "queued" -> UrlDownloadStatus.Queued
        "downloading" -> UrlDownloadStatus.Running
        "paused" -> UrlDownloadStatus.Paused
        "needs_source" -> UrlDownloadStatus.NeedsSource
        "needs_restart" -> UrlDownloadStatus.NeedsRestart
        "ready_to_deliver", "needs_destination" -> UrlDownloadStatus.NeedsDestination
        "publishing" -> UrlDownloadStatus.Publishing
        "needs_verification" -> UrlDownloadStatus.NeedsVerification
        "completed" -> UrlDownloadStatus.Completed
        "cancelled" -> UrlDownloadStatus.Cancelled
        else -> error("Unknown Runtime download state")
    }
    val phase = when (status) {
        UrlDownloadStatus.NeedsDestination, UrlDownloadStatus.Publishing, UrlDownloadStatus.NeedsVerification,
        UrlDownloadStatus.Completed -> UrlDownloadPhase.Delivery
        else -> UrlDownloadPhase.Download
    }
    val protocol = when (target.endpoint.kind) {
        "local" -> FileProtocol.Local
        "device" -> FileProtocol.Device
        "network" -> FileProtocol.Network
        else -> error("Unknown Runtime download destination")
    }
    return UrlDownloadItem(
        id, target.fileName, target.directory, destinationLabel, protocol, phase, status,
        progress = confirmedBytes?.takeIf { phase == UrlDownloadPhase.Download }?.let {
            UrlDownloadTransferProgress(it, totalBytes, sourceConnections = null)
        },
        nameConflict = destinationIssue == "name_conflict",
    )
}
