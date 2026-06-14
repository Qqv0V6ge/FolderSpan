package app.filemanager.ui.state.file

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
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

    @Test
    fun browserWebRtcMultiZipPlanUsesSingleArchiveAndUniqueRootNames() {
        val plan = buildWebRtcBrowserMultiZipPlan(
            sources = listOf(
                file("/remote/a.txt", "a.txt"),
                file("/other/a.txt", "a.txt"),
            ),
        )

        assertEquals("downloads.zip", plan.fileName)
        assertEquals(listOf("a.txt", "a(2).txt"), plan.roots.map { root -> root.zipRootName })
    }

    private fun file(path: String, name: String): FileSimpleInfo =
        FileSimpleInfo(
            name = name,
            isDirectory = false,
            isHidden = false,
            path = path,
            mineType = "text/plain",
            size = 1L,
            createdDate = 0L,
            updatedDate = 0L,
        )
}
