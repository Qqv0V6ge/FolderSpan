package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.PluginAuthorizationException
import com.folderspan.plugin.PluginLicenseFailure
import com.folderspan.plugin.PluginRunState
import com.folderspan.plugin.PluginStorageException
import com.folderspan.service.mcp.file.FileEndpointErrorCode
import com.folderspan.service.mcp.file.FileEndpointException
import com.folderspan.ui.components.pagestate.PageViewState
import io.github.skeptick.libres.LibresSettings
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class PluginRuntimeLocalizationTest {
    @Test
    fun pluginPickerShowsLocalizedRecoveryAndKeepsTheOriginalError() {
        val previousLanguage = LibresSettings.languageCode
        try {
            LibresSettings.languageCode = "en"
            val endpointFailure = FileEndpointException(FileEndpointErrorCode.PermissionDenied, "授权目录身份已变化，请重新授权")
            val wireFailure = PluginApiException("permission_denied", "目录未获授权")
            for (failure in listOf(endpointFailure, wireFailure)) {
                val visible = pluginPickerLoadFailure(failure)
                assertContains(visible.message.orEmpty(), "grant directory access again")
                assertSame(failure, visible.cause)
            }
            val ioFailure = FileEndpointException(FileEndpointErrorCode.IoError, "读取文件失败")
            assertEquals(AppStrings.ui_file_loading_failed, pluginPickerLoadFailure(ioFailure).message)

            LibresSettings.languageCode = "zhHans"
            assertContains(pluginPickerLoadFailure(endpointFailure).message.orEmpty(), "重新授权目录访问")
        } finally {
            LibresSettings.languageCode = previousLanguage
        }
    }

    @Test
    fun pluginWindowShowsLocalizedHostErrorsInsteadOfRawDiagnostics() {
        val previousLanguage = LibresSettings.languageCode
        try {
            val raw = "插件认证索引验证失败"
            val failure = PluginStorageException(raw)
            val authorization = PluginAuthorizationException(PluginLicenseFailure.ACCOUNT_REQUIRED)
            val crashed = PluginRunState("crashed", raw)
            LibresSettings.languageCode = "en"
            assertEquals("Sign in with the purchasing account", pluginHostFailureMessage(authorization))
            assertContains(pluginHostFailureMessage(failure), "Open plugin management for storage diagnostics")
            val unavailable = assertIs<PageViewState.Error>(pluginPageViewState(true, raw, null, null, false, false))
            val startup = assertIs<PageViewState.Error>(pluginPageViewState(true, null, null, crashed, false, false))
            assertEquals("Plugin runtime unavailable", unavailable.error.message)
            assertContains(startup.error.message.orEmpty(), "Open plugin management for diagnostics")
            assertEquals(raw, crashed.message)
            assertEquals(raw, failure.message)

            LibresSettings.languageCode = "zhHans"
            assertEquals(AppStrings.plugin_license_account_title, pluginHostFailureMessage(authorization))
            assertContains(pluginHostFailureMessage(failure), "查看存储诊断")
        } finally {
            LibresSettings.languageCode = previousLanguage
        }
    }
}
