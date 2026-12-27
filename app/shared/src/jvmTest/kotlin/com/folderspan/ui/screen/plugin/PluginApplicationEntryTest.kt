package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.PluginWindowTarget
import com.folderspan.localization.AppLanguageMode
import com.folderspan.plugin.*
import com.folderspan.pluginApplicationEntries
import com.folderspan.pluginCommandKeys
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.utils.SettingsUtils
import io.github.skeptick.libres.LibresSettings
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonNull
import org.koin.compose.KoinContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginApplicationEntryTest {
    @Test
    fun signedEntriesOpenTheirOwnPageAndOnlyAnEnabledShortcutDispatches() = runDesktopComposeUiTest {
        val oldLanguage = LibresSettings.languageCode
        val consent = SettingsUtils.welcomeAgreementAccepted.value
        val settings = createInMemorySettings(SettingsUtils.KEY_APPEARANCE_LANGUAGE to AppLanguageMode.English.name)
        SettingsUtils.init(settings)
        SettingsUtils.setWelcomeAgreementAccepted(true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = PluginRepository(PluginTestBlobStore(), { true }, {})
        val runtime = PluginRuntimeManager(repository, scope, { _, _, _ -> JsonNull }, {})
        val app = koinApplication { modules(module {
            single { SettingsState(settings) }
            single { repository }
            single { runtime }
        }) }
        val installed = "org.example.bindings"
        val opened = ConcurrentLinkedQueue<PluginWindowTarget>()
        val previous = PluginWindowLaunchDispatcher.openOverride
        PluginWindowLaunchDispatcher.openOverride = { opened.add(it) }
        fun pressShortcut() {
            onNodeWithTag("window").requestFocus().performKeyInput {
                keyDown(Key.CtrlLeft)
                keyDown(Key.ShiftLeft)
                pressKey(Key.Two)
                keyUp(Key.ShiftLeft)
                keyUp(Key.CtrlLeft)
            }
        }
        try {
            runBlocking {
                assertTrue(repository.install(Files.readAllBytes(Path.of(System.getProperty("folderspan.appEntriesFixture")))))
                runtime.initialize()
            }
            setContent {
                KoinContext(app.koin) {
                    MaterialTheme {
                        Column(pluginCommandKeys().testTag("window").focusable()) {
                            for (point in listOf("navigation.items", "settings.pages", "commands", "shortcuts")) {
                                for (entry in pluginApplicationEntries(point)) {
                                    TextButton(onClick = entry.onClick) { Text(entry.title) }
                                }
                            }
                        }
                    }
                }
            }
            onNodeWithText("Focus viewer").assertDoesNotExist()
            pressShortcut()
            onNodeWithText("Sidebar viewer").performClick()
            onNodeWithText("Viewer settings").performClick()
            assertEquals(2, opened.size)
            assertEquals(0L, runtime.states.value[installed]?.generation ?: 0L)
            onNodeWithText("Find command").performClick()
            waitUntil(timeoutMillis = 10_000) { opened.size == 3 }
            fun edit(target: String, change: PluginTargetEdit) = runBlocking {
                val plugin = repository.plugins.value.getValue(installed)
                repository.editTarget(plugin, plugin.manifest.contributes.targets.single { it.id == target }, change)
            }
            edit("hotkey", PluginTargetEdit.Show)
            waitForIdle()
            onNodeWithText("Focus viewer").assertExists()
            pressShortcut()
            waitUntil(timeoutMillis = 10_000) { opened.size == 4 }
            edit("hotkey", PluginTargetEdit.Hide)
            edit("nav", PluginTargetEdit.Hide)
            waitForIdle()
            onNodeWithText("Sidebar viewer").assertDoesNotExist()
            onNodeWithText("Viewer settings").assertExists()
            onNodeWithText("Focus viewer").assertDoesNotExist()
            pressShortcut()
            waitForIdle()
            assertEquals(List(4) { PluginWindowTarget(installed, "preview") }, opened.toList())
        } finally {
            PluginWindowLaunchDispatcher.openOverride = previous
            runBlocking { runtime.close() }
            scope.cancel()
            app.close()
            SettingsUtils.setWelcomeAgreementAccepted(consent)
            LibresSettings.languageCode = oldLanguage
        }
    }
}
