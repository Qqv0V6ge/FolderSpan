package app.filemanager.widget

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DeviceWidgetCommandExecutor {
    suspend fun execute(
        command: DeviceWidgetCommand,
        deviceState: DeviceState,
        fileState: FileState
    ) {
        when (command) {
            DeviceWidgetCommand.Scan -> scan(deviceState)
            is DeviceWidgetCommand.Device -> handleDevice(command, deviceState, fileState)
        }
    }

    private suspend fun scan(deviceState: DeviceState) {
        if (deviceState.loadingDevices.value) return
        deviceState.scanner(
            getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP),
            SettingsUtils.fileShare.getPort(),
            resumeIfPaused = true
        )
    }

    private suspend fun handleDevice(
        command: DeviceWidgetCommand.Device,
        deviceState: DeviceState,
        fileState: FileState
    ) {
        val socketDevice = resolveSocketDevice(deviceState, command.deviceId) ?: return
        when (command.verb) {
            DeviceWidgetVerb.Open -> openDevice(socketDevice, deviceState, fileState)
            DeviceWidgetVerb.Connect -> connectDevice(socketDevice, deviceState, fileState)
            DeviceWidgetVerb.Disconnect -> disconnectDevice(socketDevice, deviceState)
            DeviceWidgetVerb.Cancel -> cancelConnect(socketDevice, deviceState)
            DeviceWidgetVerb.New -> requestNewDevice(socketDevice, deviceState)
        }
    }

    private fun resolveSocketDevice(deviceState: DeviceState, deviceId: String): SocketDevice? {
        val inMemory = deviceState.socketDevices.firstOrNull { item ->  item.id == deviceId }
        if (inMemory != null) return inMemory
        val snapshotDevice = DeviceWidgetSnapshotRepository.read()
            ?.devices
            ?.firstOrNull { item ->  item.id == deviceId }
            ?.toSocketDevice()
        return snapshotDevice
    }

    private suspend fun openDevice(device: SocketDevice, deviceState: DeviceState, fileState: FileState) {
        val target = deviceState.devices.firstOrNull { item ->  item.id == device.id } ?: return
        withContext(Dispatchers.Main) {
            fileState.updateDesk(FileProtocol.Device, target)
        }
    }

    private suspend fun connectDevice(device: SocketDevice, deviceState: DeviceState, fileState: FileState) {
        updateDeviceState(device, deviceState, ConnectType.Loading)
        try {
            deviceState.connect(device)
        } catch (_: Exception) {
            updateDeviceState(device, deviceState, ConnectType.Fail)
            fileState.updateDesk(FileProtocol.Local, Local())
        }
    }

    private suspend fun disconnectDevice(device: SocketDevice, deviceState: DeviceState) {
        withContext(Dispatchers.Main) {
            deviceState.disconnectSocketDevice(device)
        }
        updateDeviceState(device, deviceState, ConnectType.UnConnect)
        withContext(Dispatchers.Main) {
            deviceState.devices.remove(deviceState.devices.firstOrNull { item ->  item.id == device.id })
        }
    }

    private suspend fun cancelConnect(device: SocketDevice, deviceState: DeviceState) {
        withContext(Dispatchers.Main) {
            deviceState.disconnectSocketDevice(device)
        }
        updateDeviceState(device, deviceState, ConnectType.UnConnect)
    }

    private suspend fun requestNewDevice(device: SocketDevice, deviceState: DeviceState) {
        withContext(Dispatchers.Main) {
            deviceState.requestConnectNewDevice(device)
        }
    }

    private suspend fun updateDeviceState(device: SocketDevice, deviceState: DeviceState, connectType: ConnectType) {
        withContext(Dispatchers.Main) {
            deviceState.devices.removeAll { item ->  item.id == device.id }

            if (deviceState.socketDevices.none { item ->  item.id == device.id }) {
                deviceState.socketDevices.add(device)
            }

            val updatedDevices = deviceState.socketDevices.map { item ->
                if (item.id == device.id) item.withCopy(connectType = connectType) else item
            }
            deviceState.socketDevices.clear()
            deviceState.socketDevices.addAll(updatedDevices)
        }
    }
}
