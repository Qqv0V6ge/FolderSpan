package app.filemanager.ui.state.file

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.share.SYSTEM_SHARE_DESK_ID
import kotlin.test.Test
import kotlin.test.assertEquals

class FileStateCopyRouteTest {

    @Test
    fun remoteShareToLocalUsesShareRoute() {
        val route = resolveCopyRoute(
            srcProtocol = FileProtocol.Share,
            destProtocol = FileProtocol.Local,
            srcProtocolId = "remote-share-id"
        )

        assertEquals(CopyRoute.ShareToLocal, route)
    }

    @Test
    fun networkToLocalUsesNetworkRoute() {
        val route = resolveCopyRoute(
            srcProtocol = FileProtocol.Network,
            destProtocol = FileProtocol.Local,
            srcProtocolId = "smb://test"
        )

        assertEquals(CopyRoute.NetworkToLocal, route)
    }

    @Test
    fun networkToDeviceUsesStagingRoute() {
        val route = resolveCopyRoute(
            srcProtocol = FileProtocol.Network,
            destProtocol = FileProtocol.Device,
            srcProtocolId = "smb://test"
        )

        assertEquals(CopyRoute.NetworkToDevice, route)
    }

    @Test
    fun deviceToNetworkUsesStagingRoute() {
        val route = resolveCopyRoute(
            srcProtocol = FileProtocol.Device,
            destProtocol = FileProtocol.Network,
            srcProtocolId = "device-id"
        )

        assertEquals(CopyRoute.DeviceToNetwork, route)
    }

    @Test
    fun networkToNetworkUsesStagingRoute() {
        val route = resolveCopyRoute(
            srcProtocol = FileProtocol.Network,
            destProtocol = FileProtocol.Network,
            srcProtocolId = "smb://source"
        )

        assertEquals(CopyRoute.NetworkToNetwork, route)
    }

    @Test
    fun systemShareToLocalUsesSystemShareRoute() {
        val route = resolveCopyRoute(
            srcProtocol = FileProtocol.Share,
            destProtocol = FileProtocol.Local,
            srcProtocolId = SYSTEM_SHARE_DESK_ID
        )

        assertEquals(CopyRoute.SystemShareToLocal, route)
    }
}
