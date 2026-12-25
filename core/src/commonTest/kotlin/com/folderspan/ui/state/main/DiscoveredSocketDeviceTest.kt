package com.folderspan.ui.state.main

import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.DeviceDiscoveryStatus
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.session.DeviceSessionClientManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiscoveredSocketDeviceTest {
    @Test
    fun unverifiedBeaconIsVisibleButCannotReplaceVerifiedOrPendingIdentity() {
        val incoming = SocketDevice(
            id = "peer", name = "Unverified", pathSeparator = "/", host = "10.0.0.122",
            type = DeviceType.IOS, discoveryStatus = DeviceDiscoveryStatus.Unverified,
        )
        val devices = mutableListOf<SocketDevice>()
        upsertDiscoveredSocketDevice(devices, incoming)
        assertEquals(incoming, devices.single())
        listOf(
            incoming.withCopy(name = "Verified", discoveryStatus = DeviceDiscoveryStatus.Verified),
            incoming.withCopy(name = "Trusted", discoveryStatus = DeviceDiscoveryStatus.Trusted),
            incoming.withCopy(name = "Pending", connectType = ConnectType.Loading),
        ).forEach { existing ->
            devices[0] = existing
            upsertDiscoveredSocketDevice(devices, incoming.withCopy(host = "10.0.0.99"))
            assertEquals(existing, devices.single())
        }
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
            transportType = DeviceTransportType.Session,
        )

        val stored = upsertDiscoveredSocketDevice(
            socketDevices = devices,
            device = discovered,
        )

        assertEquals(DeviceTransportType.Session, stored.transportType)
        assertEquals(listOf(DeviceTransportType.Session), devices.map { item -> item.transportType })
    }

    @Test
    fun nativeRediscoveryKeepsConnectedSessionClient() {
        val sessionClient = DeviceSessionClientManager()
        val devices = mutableListOf(
            SocketDevice(
                id = "device-1",
                name = "Desktop",
                pathSeparator = "/",
                host = "192.168.1.20",
                port = 12040,
                httpsPort = 12040,
                type = DeviceType.JVM,
                connectType = ConnectType.Connect,
                transportType = DeviceTransportType.Session,
            ).apply { this.sessionClient = sessionClient }
        )
        val discovered = SocketDevice(
            id = "device-1",
            name = "Desktop Updated",
            pathSeparator = "/",
            host = "192.168.1.21",
            port = 12040,
            httpsPort = 12040,
            type = DeviceType.JVM,
            connectType = ConnectType.New,
            transportType = DeviceTransportType.Session,
        )

        upsertDiscoveredSocketDevice(
            socketDevices = devices,
            device = discovered,
        )

        val stored = devices.single()
        assertEquals(ConnectType.Connect, stored.connectType)
        assertEquals("192.168.1.20", stored.host)
        assertEquals(sessionClient, stored.sessionClient)
        assertEquals("Desktop Updated", stored.name)
    }

    @Test
    fun nativeRediscoveryKeepsPendingSessionConnectionLoading() {
        val devices = mutableListOf(
            SocketDevice(
                id = "device-1",
                name = "Desktop",
                pathSeparator = "/",
                host = "192.168.1.20",
                port = 12040,
                httpsPort = 12040,
                type = DeviceType.JVM,
                connectType = ConnectType.Loading,
                transportType = DeviceTransportType.Session,
            )
        )
        val discovered = devices.first().withCopy(
            name = "Desktop Updated",
            host = "192.168.1.21",
            connectType = ConnectType.UnConnect,
        )

        upsertDiscoveredSocketDevice(
            socketDevices = devices,
            device = discovered,
        )

        val stored = devices.single()
        assertEquals(ConnectType.Loading, stored.connectType)
        assertEquals("192.168.1.20", stored.host)
        assertEquals("Desktop Updated", stored.name)
    }

    @Test
    fun nativeRediscoveryRestoresConnectWhenSessionClientSurvivesStaleNewBadge() {
        val sessionClient = DeviceSessionClientManager()
        val devices = mutableListOf(
            SocketDevice(
                id = "device-1",
                name = "Desktop",
                pathSeparator = "/",
                host = "192.168.1.20",
                port = 12040,
                httpsPort = 12040,
                type = DeviceType.JVM,
                connectType = ConnectType.New,
                transportType = DeviceTransportType.Session,
            ).apply { this.sessionClient = sessionClient }
        )
        val discovered = devices.first().withCopy(connectType = ConnectType.New, name = "Desktop")

        upsertDiscoveredSocketDevice(
            socketDevices = devices,
            device = discovered,
        )

        val stored = devices.single()
        assertEquals(ConnectType.Connect, stored.connectType)
        assertEquals(sessionClient, stored.sessionClient)
    }
}
