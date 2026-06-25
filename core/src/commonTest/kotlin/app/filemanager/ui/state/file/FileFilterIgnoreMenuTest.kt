package app.filemanager.ui.state.file

import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkProtocol
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.service.http.client.HttpShareRouteClientManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileFilterIgnoreMenuTest {
    @Test
    fun currentDirectoryIgnoreFileCreatesMenuItem() {
        val items = buildIgnoreFileMenuItems(configuredIgnoreFiles = emptyList()) { fileName ->
            fileName == ".gitignore"
        }

        assertEquals(listOf(".gitignore"), items.map { item -> item.fileName })
        assertTrue(items.single().exists)
        assertFalse(items.single().enabled)
    }

    @Test
    fun configuredIgnoreFileCreatesEnabledMenuItemWhenFileIsMissing() {
        val items = buildIgnoreFileMenuItems(configuredIgnoreFiles = listOf(".gitignore")) {
            false
        }

        assertEquals(listOf(".gitignore"), items.map { item -> item.fileName })
        assertFalse(items.single().exists)
        assertTrue(items.single().enabled)
    }

    @Test
    fun ignoreMenuSupportsFileOperationSourceProtocols() {
        assertTrue(supportsIgnoreFileUi(Local(pathSeparator = "/")))
        assertTrue(
            supportsIgnoreFileUi(
                Device(
                    id = "device",
                    name = "Device",
                    pathSeparator = "/",
                    host = mutableMapOf(),
                    type = DeviceType.JVM,
                    token = "",
                )
            )
        )
        assertTrue(
            supportsIgnoreFileUi(
                Share(
                    id = "share",
                    name = "Share",
                    pathSeparator = "/",
                    clientManager = HttpShareRouteClientManager(),
                    protocol = ShareProtocol.Remote,
                    type = DeviceType.JVM,
                )
            )
        )
        assertTrue(
            supportsIgnoreFileUi(
                Network(
                    name = "Network",
                    pathSeparator = "/",
                    protocol = NetworkProtocol.SMB.name,
                    host = "localhost",
                    username = "",
                    password = "",
                )
            )
        )
    }
}
