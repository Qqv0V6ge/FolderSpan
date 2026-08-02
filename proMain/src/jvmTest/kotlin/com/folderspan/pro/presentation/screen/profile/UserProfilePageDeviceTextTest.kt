package com.folderspan.pro.presentation.screen.profile

import com.folderspan.pro.test.ChineseLocalizationTest
import kotlin.test.*

class UserProfilePageDeviceTextTest : ChineseLocalizationTest() {
    @Test
    fun profileContentModeTreatsMissingProfileDuringRefreshAsRequesting() {
        val mode = resolveUserProfileContentMode(
            hasProfile = false,
            hasCheckedProfileCache = true,
            isRefreshingPage = true,
        )

        assertEquals(UserProfileContentMode.Requesting, mode)
    }

    @Test
    fun profileContentModeOnlyFallsBackAfterRefreshFinished() {
        val mode = resolveUserProfileContentMode(
            hasProfile = false,
            hasCheckedProfileCache = true,
            isRefreshingPage = false,
        )

        assertEquals(UserProfileContentMode.Fallback, mode)
    }

    @Test
    fun loginDevicesContentModeShowsLoadingWhenEmptyDevicesAreRefreshing() {
        val mode = resolveLoginDevicesContentMode(
            hasDevices = false,
            isRefreshingPage = true,
            hasPageError = false,
        )

        assertEquals(LoginDevicesContentMode.Loading, mode)
    }

    @Test
    fun loginDevicesContentModeOnlyFallsBackWhenEmptyDevicesFailedAfterRefresh() {
        val mode = resolveLoginDevicesContentMode(
            hasDevices = false,
            isRefreshingPage = false,
            hasPageError = true,
        )

        assertEquals(LoginDevicesContentMode.Fallback, mode)
    }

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

        assertEquals("可复制到这台设备", text)
        assertFalse(text.orEmpty().contains("类型"))
        assertFalse(text.orEmpty().contains("标识"))
        assertFalse(text.orEmpty().contains("device-key"))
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

    @Test
    fun personalSettingsTargetMenuLabelsShowUseOnlyWhenTargetIsNotActive() {
        assertEquals(
            listOf("使用这份设置", "复制到这台设备", "删除这份设置"),
            personalSettingsTargetMenuLabels(isTargetInUse = false),
        )
    }

    @Test
    fun personalSettingsTargetMenuLabelsShowCancelUseOnlyWhenTargetIsActive() {
        assertEquals(
            listOf("恢复这台设备的设置", "复制到这台设备", "删除这份设置"),
            personalSettingsTargetMenuLabels(isTargetInUse = true),
        )
    }

    @Test
    fun settingTargetInUseFallsBackToTargetIdWhenDeviceKeyMissing() {
        val target = SettingTargetViewData(
            id = "target-id",
            name = "Workstation",
            deviceKey = null,
            type = "device",
            subType = "JVM",
            description = null,
        )

        assertTrue(target.isUsingRequestHeader("target-id"))
        assertFalse(target.isUsingRequestHeader("other-target-id"))
        assertFalse(target.isUsingRequestHeader(null))
    }

    @Test
    fun settingTargetRequestHeaderDeviceKeyPrefersDeviceKeyOverTargetId() {
        val target = SettingTargetViewData(
            id = "target-id",
            name = "Workstation",
            deviceKey = "device-key",
            type = "device",
            subType = "JVM",
            description = null,
        )

        assertEquals(
            "device-key",
            target.requestHeaderDeviceKey(),
        )
    }
}
