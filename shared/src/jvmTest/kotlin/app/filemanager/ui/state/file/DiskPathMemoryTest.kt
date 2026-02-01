package app.filemanager.ui.state.file

import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkDriveExtras
import app.filemanager.data.main.network.SmbDriveExtras
import app.filemanager.data.main.share.Share
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.http.client.HttpShareRouteClientManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class DiskPathMemoryTest {
    @Test
    fun buildDiskPathKeyUsesStableIdentifiers() {
        val device = Device(
            id = "dev-1",
            name = "Device",
            pathSeparator = "/",
            host = mutableMapOf("default" to HttpRouteClientManager()),
            type = DeviceType.Android,
            token = "token"
        )
        val share = Share(
            id = "share-1",
            name = "Share",
            pathSeparator = "/",
            clientManager = HttpShareRouteClientManager(),
            type = DeviceType.Android
        )
        val network = Network(
            name = "NAS",
            pathSeparator = "/",
            protocol = "SMB",
            host = "192.168.0.2:445",
            username = "user",
            password = "secret",
            extras = NetworkDriveExtras(
                smb = SmbDriveExtras(
                    share = "public"
                )
            )
        )

        // 本地、设备、分享键包含可识别标识
        assertEquals("local", buildDiskPathKey(Local()))
        assertEquals("device:dev-1", buildDiskPathKey(device))
        assertEquals("share:share-1", buildDiskPathKey(share))
        val networkKey = buildDiskPathKey(network)
        // 网络键不包含密码
        assertEquals("network:SMB:192.168.0.2:445:user:public", networkKey)
        assertFalse(networkKey.contains("secret"))
    }

    @Test
    fun resolveRememberedPathPrefersOverrides() {
        // 显式覆盖优先，其次使用记忆路径；空白视为无效
        assertEquals("/override", resolveRememberedPath("/override", "/remembered"))
        assertEquals("/remembered", resolveRememberedPath("  ", "/remembered"))
        assertNull(resolveRememberedPath(null, "  "))
    }
}
