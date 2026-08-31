package com.folderspan.ui.state.main

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceType
import com.folderspan.notification.DeviceShareRequestAction
import com.folderspan.service.data.SocketDevice
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceShareTransferCoordinatorTest {
    @Test
    fun saveCopiesThroughConnectedDeviceAndDisconnectsWithoutShareHttpBytes() = runTest {
        val connected = connectedDevice()
        val copiedProtocols = mutableListOf<FileProtocol>()
        var disconnected = false
        var shareHttpByteRouteCalls = 0
        val coordinator = DeviceShareTransferCoordinator(
            connectDevice = { connected },
            loadSharedEntries = {
                listOf(file("/shared/report.txt", FileProtocol.Device, connected.id))
            },
            copyEntryToLocal = { device, entry, savePath ->
                assertEquals(connected.id, device.id)
                assertEquals("/downloads", savePath)
                copiedProtocols += entry.protocol
            },
            openDeviceDesk = { _, _ -> error("Save must not open a desk") },
            disconnectDevice = { disconnected = true },
        )

        coordinator.execute(socketDevice(), DeviceShareRequestAction.Save, "/downloads")

        assertEquals(listOf(FileProtocol.Device), copiedProtocols)
        assertEquals(0, shareHttpByteRouteCalls)
        assertTrue(disconnected)
    }

    @Test
    fun viewOpensDeviceDeskAndKeepsConnection() = runTest {
        val connected = connectedDevice()
        var openedProtocol: FileProtocol? = null
        var openedEntries: List<FileSimpleInfo> = emptyList()
        var disconnected = false
        val coordinator = DeviceShareTransferCoordinator(
            connectDevice = { connected },
            loadSharedEntries = { listOf(file("/shared/report.txt", FileProtocol.Device, connected.id)) },
            copyEntryToLocal = { _, _, _ -> error("View must not copy") },
            openDeviceDesk = { _, entries ->
                openedProtocol = FileProtocol.Device
                openedEntries = entries
            },
            disconnectDevice = { disconnected = true },
        )

        coordinator.execute(socketDevice(), DeviceShareRequestAction.View, "")

        assertEquals(FileProtocol.Device, openedProtocol)
        assertEquals(listOf("/shared/report.txt"), openedEntries.map { entry -> entry.path })
        assertFalse(disconnected)
    }

    @Test
    fun failedSaveStillDisconnectsDeviceConnection() = runTest {
        var disconnected = false
        val coordinator = DeviceShareTransferCoordinator(
            connectDevice = { connectedDevice() },
            loadSharedEntries = { listOf(file("/shared/report.txt", FileProtocol.Device, it.id)) },
            copyEntryToLocal = { _, _, _ -> error("copy failed") },
            openDeviceDesk = { _, _ -> },
            disconnectDevice = { disconnected = true },
        )

        val result = runCatching {
            coordinator.execute(socketDevice(), DeviceShareRequestAction.AutoSave, "/downloads")
        }

        assertTrue(result.isFailure)
        assertTrue(disconnected)
    }

    private fun connectedDevice(): Device {
        return Device(
            id = "sender",
            name = "Sender",
            pathSeparator = "/",
            host = mutableMapOf(),
            type = DeviceType.JVM,
            token = "",
        )
    }

    private fun socketDevice(): SocketDevice {
        return SocketDevice(
            id = "sender",
            name = "Sender",
            pathSeparator = "/",
            host = "10.0.0.2",
            port = 12040,
            type = DeviceType.JVM,
            httpsPort = 12040,
            tlsFingerprintSha256 = "AA:BB:CC",
            shareConnectNonce = "share-nonce",
        )
    }

    private fun file(path: String, protocol: FileProtocol, protocolId: String): FileSimpleInfo {
        return FileSimpleInfo(
            name = path.substringAfterLast('/'),
            isDirectory = false,
            isHidden = false,
            path = path,
            mineType = "text/plain",
            size = 1L,
            createdDate = 0L,
            updatedDate = 0L,
            protocol = protocol,
            protocolId = protocolId,
        )
    }
}
