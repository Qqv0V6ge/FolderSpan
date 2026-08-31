package com.folderspan.ui.state.main

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.Device
import com.folderspan.notification.DeviceShareRequestAction
import com.folderspan.service.data.SocketDevice

internal class DeviceShareTransferCoordinator(
    private val connectDevice: suspend (SocketDevice) -> Device,
    private val loadSharedEntries: suspend (Device) -> List<FileSimpleInfo>,
    private val copyEntryToLocal: suspend (Device, FileSimpleInfo, String) -> Unit,
    private val openDeviceDesk: (Device, List<FileSimpleInfo>) -> Unit,
    private val disconnectDevice: (Device) -> Unit,
) {
    suspend fun execute(
        device: SocketDevice,
        action: DeviceShareRequestAction,
        savePath: String,
    ) {
        require(action != DeviceShareRequestAction.Reject && action != DeviceShareRequestAction.AutoReject)
        val connectedDevice = connectDevice(device)
        if (action == DeviceShareRequestAction.View) {
            openDeviceDesk(connectedDevice, loadSharedEntries(connectedDevice))
            return
        }

        try {
            loadSharedEntries(connectedDevice).forEach { entry ->
                copyEntryToLocal(connectedDevice, entry, savePath)
            }
        } finally {
            disconnectDevice(connectedDevice)
        }
    }
}
