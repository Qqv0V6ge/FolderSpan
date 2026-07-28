package com.folderspan.ui.components.dialog

import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.SocketDevice
import com.folderspan.test.ChineseLocalizationTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DeviceConnectionFailureDialogTest : ChineseLocalizationTest() {
    @Test
    fun savedFingerprintMismatchOffersTrustNewCertificateAction() {
        val dialog = buildHttpDeviceConnectionFailureDialogOrNull(
            testDevice(),
            IllegalStateException("设备 TLS 证书指纹不匹配")
        )

        assertNotNull(dialog)
        assertEquals("信任并连接", dialog.confirmText)
        assertContains(dialog.message, "证书指纹已变更")
        assertContains(dialog.message, "确认这是同一台可信设备")
    }

    @Test
    fun fingerprintMismatchBuildsUserVisibleDialog() {
        val dialog = buildHttpDeviceConnectionFailureDialogOrNull(
            testDevice(),
            IllegalStateException("服务端证书指纹不匹配")
        )

        assertNotNull(dialog)
        assertEquals("设备身份验证失败", dialog.title)
        assertContains(dialog.message, "测试设备")
        assertContains(dialog.message, "127.0.0.1:12040")
        assertContains(dialog.message, "服务端证书指纹不匹配")
        assertContains(dialog.message, "重新扫描")
    }

    @Test
    fun fingerprintMismatchCanBeDetectedFromNestedCause() {
        val dialog = buildHttpDeviceConnectionFailureDialogOrNull(
            testDevice(),
            IllegalStateException("连接失败", IllegalArgumentException("服务端证书指纹不匹配"))
        )

        assertNotNull(dialog)
        assertEquals("设备身份验证失败", dialog.title)
    }

    @Test
    fun genericConnectionFailureDoesNotBuildGlobalDialog() {
        val dialog = buildHttpDeviceConnectionFailureDialogOrNull(
            testDevice(),
            IllegalStateException("Connection timed out")
        )

        assertNull(dialog)
    }

    private fun testDevice(): SocketDevice {
        return SocketDevice(
            id = "device-1",
            name = "测试设备",
            pathSeparator = "/",
            host = "127.0.0.1",
            port = 12040,
            type = DeviceType.JVM,
            httpsPort = 12040,
            tlsFingerprintSha256 = "AA:BB:CC",
        )
    }
}
