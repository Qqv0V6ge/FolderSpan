package app.filemanager.ui.state.main

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.DeviceTransportType
import app.filemanager.service.data.SocketDevice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BrowserWebRtcSocketDeviceSyncTest {
    @Test
    fun browserDiscoveredHttpDeviceIsStoredAsWebRtcOnly() {
        val devices = mutableListOf<SocketDevice>()
        val discovered = SocketDevice(
            id = "device-1",
            name = "Desktop",
            pathSeparator = "/",
            host = "192.168.1.20",
            port = 12040,
            httpsPort = 12040,
            type = DeviceType.JVM,
            transportType = DeviceTransportType.Http,
        )

        val stored = upsertDiscoveredSocketDevice(
            socketDevices = devices,
            device = discovered,
            browserWebRtcTransport = true,
        )

        assertEquals(DeviceTransportType.WebRtc, stored.transportType)
        assertEquals(listOf(DeviceTransportType.WebRtc), devices.map { item -> item.transportType })
    }

    @Test
    fun browserDiscoveredHttpDeviceReplacesExistingHttpRecord() {
        val devices = mutableListOf(
            SocketDevice(
                id = "device-1",
                name = "Desktop",
                pathSeparator = "/",
                host = "192.168.1.20",
                port = 12040,
                httpsPort = 12040,
                type = DeviceType.JVM,
                transportType = DeviceTransportType.Http,
            )
        )
        val discovered = devices.first().withCopy(name = "Desktop Updated")

        upsertDiscoveredSocketDevice(
            socketDevices = devices,
            device = discovered,
            browserWebRtcTransport = true,
        )

        assertEquals(1, devices.size)
        assertEquals(DeviceTransportType.WebRtc, devices.single().transportType)
        assertEquals("Desktop Updated", devices.single().name)
    }

    @Test
    fun nativeDiscoveredHttpDeviceStaysHttp() {
        val devices = mutableListOf<SocketDevice>()
        val discovered = SocketDevice(
            id = "device-1",
            name = "Desktop",
            pathSeparator = "/",
            host = "192.168.1.20",
            port = 12040,
            httpsPort = 12040,
            type = DeviceType.JVM,
            transportType = DeviceTransportType.Http,
        )

        val stored = upsertDiscoveredSocketDevice(
            socketDevices = devices,
            device = discovered,
            browserWebRtcTransport = false,
        )

        assertEquals(DeviceTransportType.Http, stored.transportType)
        assertEquals(listOf(DeviceTransportType.Http), devices.map { item -> item.transportType })
    }

    @Test
    fun browserWebRtcSyncRemovesSameDeviceHttpEntry() {
        val devices = mutableListOf(
            SocketDevice(
                id = "device-1",
                name = "Desktop",
                pathSeparator = "/",
                host = "192.168.1.20",
                port = 12040,
                httpsPort = 12040,
                type = DeviceType.JVM,
                transportType = DeviceTransportType.Http,
            ),
            SocketDevice(
                id = "device-1",
                name = "Desktop",
                pathSeparator = "/",
                host = "192.168.1.20",
                port = 12040,
                type = DeviceType.JVM,
                connectType = ConnectType.Connect,
                transportType = DeviceTransportType.WebRtc,
            ),
        )

        removeHttpDevicesForBrowserWebRtcPeers(
            socketDevices = devices,
            peerIds = setOf("device-1"),
            browserWebRtcTransport = true,
        )

        assertEquals(1, devices.size)
        assertTrue(devices.all { item -> item.transportType == DeviceTransportType.WebRtc })
    }

    @Test
    fun nativeWebRtcSyncKeepsSameDeviceHttpEntry() {
        val devices = mutableListOf(
            SocketDevice(
                id = "device-1",
                name = "Desktop",
                pathSeparator = "/",
                host = "192.168.1.20",
                port = 12040,
                httpsPort = 12040,
                type = DeviceType.JVM,
                transportType = DeviceTransportType.Http,
            ),
            SocketDevice(
                id = "device-1",
                name = "Desktop",
                pathSeparator = "/",
                host = "192.168.1.20",
                port = 12040,
                type = DeviceType.JVM,
                connectType = ConnectType.Connect,
                transportType = DeviceTransportType.WebRtc,
            ),
        )

        removeHttpDevicesForBrowserWebRtcPeers(
            socketDevices = devices,
            peerIds = setOf("device-1"),
            browserWebRtcTransport = false,
        )

        assertEquals(
            listOf(DeviceTransportType.Http, DeviceTransportType.WebRtc),
            devices.map { item -> item.transportType }
        )
    }
}
