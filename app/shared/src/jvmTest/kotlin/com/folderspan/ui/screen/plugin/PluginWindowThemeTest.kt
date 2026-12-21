package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.localization.AppLanguageMode
import com.folderspan.test.createInMemorySettings
import com.folderspan.FolderSpanAppTheme
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.settings.SettingsState
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class PluginWindowThemeTest {
    @Test
    fun pluginWindowReceivesLanguageChangesWithoutReopeningThePage() {
        val settings = SettingsState(createInMemorySettings())
        val initial = settings.appLanguageMode.value
        val application = koinApplication {
            modules(module {
                single { MainState() }
                single { settings }
            })
        }
        var openings = 0
        var language = ""
        try {
            settings.setAppLanguageMode(AppLanguageMode.SimplifiedChinese)
            runComposeUiTest {
                setContent {
                    KoinIsolatedContext(application) {
                        FolderSpanAppTheme(recreateOnLanguageChange = false) {
                            remember { ++openings }
                            val current = currentPluginLanguage()
                            SideEffect { language = current }
                        }
                    }
                }
                runOnIdle {
                    assertEquals("zh-Hans", language)
                    settings.setAppLanguageMode(AppLanguageMode.English)
                }
                runOnIdle {
                    assertEquals("en", language)
                    settings.setAppLanguageMode(AppLanguageMode.SimplifiedChinese)
                }
                runOnIdle {
                    assertEquals("zh-Hans", language)
                    assertEquals(1, openings)
                }
            }
        } finally {
            settings.setAppLanguageMode(initial)
            application.close()
        }
    }
}
