package app.filemanager.pro.presentation.screen.profile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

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
}
