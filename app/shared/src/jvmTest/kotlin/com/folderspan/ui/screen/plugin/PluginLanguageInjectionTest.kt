package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.di.appModule
import com.folderspan.localization.AppLanguageMode
import com.folderspan.plugin.PluginBlobStore
import com.folderspan.plugin.PluginDevelopmentManager
import com.folderspan.plugin.PluginEndpointApi
import com.folderspan.plugin.PluginFileApi
import com.folderspan.plugin.PluginHostApi
import com.folderspan.plugin.PluginRuntimeManager
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.utils.SettingsUtils.KEY_APPEARANCE_LANGUAGE
import com.russhwolf.settings.Settings
import io.github.skeptick.libres.LibresSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import org.koin.compose.KoinContext
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class PluginLanguageInjectionTest {
    @Test
    fun applicationBindingsResolvePluginServicesAndUiFollowsSettingsLanguage() = runDesktopComposeUiTest {
        val previousLanguage = LibresSettings.languageCode
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val application = koinApplication {
            modules(appModule() + module {
                single<Settings> { createInMemorySettings(KEY_APPEARANCE_LANGUAGE to AppLanguageMode.English.name) }
                single<PluginBlobStore> { PluginTestBlobStore() }
                single { PluginFileApi(FileEndpointResolver()) { _, _, _, _, _ -> JsonNull } }
                single { PluginEndpointApi() }
                single(named("pluginScope")) { scope }
            })
        }
        var runtime: PluginRuntimeManager? = null
        var development: PluginDevelopmentManager? = null
        try {
            val settings = application.koin.get<SettingsState>()
            application.koin.get<PluginHostApi>()
            runtime = application.koin.get<PluginRuntimeManager>()
            development = application.koin.get<PluginDevelopmentManager>()
            runBlocking { runtime.initialize(); development.initialize() }
            setContent {
                KoinContext(application.koin) { BasicText(currentPluginLanguage()) }
            }
            onNodeWithText("en").assertIsDisplayed()
            runOnIdle { settings.setAppLanguageMode(AppLanguageMode.SimplifiedChinese) }
            onNodeWithText("zh-Hans").assertIsDisplayed()
            runOnIdle { settings.setAppLanguageMode(AppLanguageMode.English) }
            onNodeWithText("en").assertIsDisplayed()
        } finally {
            runBlocking { development?.close(); runtime?.close() }
            scope.cancel()
            application.close()
            LibresSettings.languageCode = previousLanguage
        }
    }
}
