package app.filemanager.pro.presentation.screen.profile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class UserProfilePageDeviceTextTest {
    @Test
    fun loginDeviceSupportingTextOnlyShowsLoginTime() {
        val text = loginDeviceSupportingText(
            UserDeviceViewData(
                id = 1L,
                deviceType = "Android",
                deviceName = "Work Phone",
                deviceKey = "device-key",
                createdAt = 0L,
            ),
        )

        assertEquals("登录时间：未知", text)
        assertFalse(text.contains("类型"))
        assertFalse(text.contains("标识"))
        assertFalse(text.contains("创建时间"))
    }

    @Test
    fun settingTargetSupportingTextDoesNotShowType() {
        val text = settingTargetSupportingText(
            SettingTargetViewData(
                id = "target-id",
                name = "Workstation",
                deviceKey = "device-key",
                type = "device",
                subType = "JVM",
                description = null,
            ),
        )

        assertEquals("标识：device-key", text)
        assertFalse(text.orEmpty().contains("类型"))
    }

    @Test
    fun settingTargetSupportingTextDoesNotShowTargetId() {
        val text = settingTargetSupportingText(
            SettingTargetViewData(
                id = "target-id",
                name = "Workstation",
                deviceKey = null,
                type = "device",
                subType = "JVM",
                description = null,
            ),
        )

        assertNull(text)
    }
}
