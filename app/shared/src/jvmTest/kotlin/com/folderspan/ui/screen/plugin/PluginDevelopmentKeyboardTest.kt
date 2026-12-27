package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.localization.AppLanguageMode
import com.folderspan.plugin.PluginConsentController
import com.folderspan.plugin.PluginConsentRequest
import com.folderspan.plugin.PluginManifest
import com.folderspan.plugin.PluginLicensing
import com.folderspan.plugin.PluginDevelopmentProject
import com.folderspan.plugin.PluginDevelopmentStatus
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.theme.getDefaultColorScheme
import com.folderspan.utils.SettingsUtils.KEY_APPEARANCE_LANGUAGE
import io.github.skeptick.libres.LibresSettings
import kotlinx.coroutines.*
import org.koin.compose.KoinContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginDevelopmentKeyboardTest {
    @Test
    fun chineseAndEnglishConnectionStatesKeepKeyboardActionsAndRawErrors() {
        val previous = LibresSettings.languageCode
        try {
            for (language in listOf("en", "zhHans")) {
                LibresSettings.languageCode = language
                runComposeUiTest {
                    var status by mutableStateOf(PluginDevelopmentStatus("connected", 7))
                    var reloads = 0
                    val manifest = PluginManifest(1, "org.example.raw-identity", "原始名称 Raw name", "1.2.3", 1, "main.js", licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0")
                    setContent { MaterialTheme { Box(Modifier.size(760.dp, 1100.dp)) {
                        PluginDevelopmentContent(true, listOf(PluginDevelopmentProject("raw-project", "https://development.example", manifest, status)),
                            emptyMap(), "", false, remember { SnackbarHostState() }, onBack = {}, onLink = {}, onPair = {},
                            onOpen = {}, onReload = { reloads++ }, onRestart = {}, onReset = {},
                            onRevoke = { status = status.copy(phase = "revoked") }, cloudConfigured = true)
                    } } }
                    for ((phase, label) in listOf("connected" to AppStrings.plugin_dev_connected,
                        "updating" to AppStrings.plugin_dev_updating, "reconnecting" to AppStrings.plugin_dev_connecting,
                        "paused" to AppStrings.plugin_dev_paused, "disabled" to AppStrings.plugin_dev_off)) {
                        runOnIdle { status = status.copy(phase = phase) }
                        onNodeWithText("$label · ${AppStrings.plugin_dev_revision} 7").performScrollTo().assertIsDisplayed()
                    }
                    runOnIdle { status = status.copy(phase = "connected") }
                    onNodeWithText(AppStrings.plugin_reload).performScrollTo().requestFocus().performKeyInput { pressKey(Key.Enter) }
                    runOnIdle { assertEquals(1, reloads) }
                    onNodeWithText(AppStrings.plugin_dev_revoke).performScrollTo().requestFocus().performKeyInput { pressKey(Key.Enter) }
                    onNodeWithText(AppStrings.plugin_reload).assertIsNotEnabled()
                    onNodeWithText("${AppStrings.plugin_dev_revoked} · ${AppStrings.plugin_dev_revision} 7").assertIsDisplayed()
                    runOnIdle { status = status.copy(error = "原始错误 raw failure: source.ts:9") }
                    onNodeWithText("原始错误 raw failure: source.ts:9").assertIsDisplayed()
                    onNodeWithText(manifest.name).assertIsDisplayed()
                }
            }
        } finally { LibresSettings.languageCode = previous }
    }

    @Test
    fun chineseAndEnglishPreviewKeepIdentityAndSupportKeyboardCancelAndAllow() {
        val previous = LibresSettings.languageCode
        try {
            for ((mode, labels) in listOf(
                AppLanguageMode.English to listOf("Allow plugin permissions?", "Development source", "Store private plugin data", "Cancel", "Allow"),
                AppLanguageMode.SimplifiedChinese to listOf("允许插件使用这些权限？", "开发来源", "保存插件私有数据", "取消", "允许"),
            )) {
                val (title, source, permission, cancel, allow) = labels
                val controller = PluginConsentController()
                val settings = SettingsState(createInMemorySettings(KEY_APPEARANCE_LANGUAGE to mode.name))
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val application = koinApplication { modules(module { single { controller }; single { settings } }) }
                val manifest = PluginManifest(1, "org.example.raw-identity", "原始名称 Raw name", "1.2.3", 1,
                    "main.js", permissions = setOf("storage", "account.read"), licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0")
                val request = PluginConsentRequest(manifest, null, manifest.permissions,
                    developmentSource = "https://development.example/原始来源")
                try {
                    runComposeUiTest {
                        setContent {
                            KoinContext(application.koin) {
                                MaterialTheme {
                                    PluginConsentHost("main-window")
                                    PluginConsentHost("plugin-window", com.folderspan.PluginWindowTarget(manifest.id, "main"))
                                }
                            }
                        }
                        waitForIdle()
                        val cancelled = scope.async { controller.confirm(request) }
                        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(title).fetchSemanticsNodes().size == 1 }
                        assertEquals("plugin-window", controller.request.value?.targetHostId)
                        onNodeWithText(title).assertIsDisplayed()
                        onNodeWithText(manifest.name).assertIsDisplayed()
                        onNodeWithText("${manifest.id} · ${manifest.version}").assertIsDisplayed()
                        onNodeWithText("$source: ${request.developmentSource}").assertIsDisplayed()
                        onNodeWithText(permission).assertIsDisplayed()
                        onNodeWithText(AppStrings.plugin_account_read).performScrollTo().assertIsDisplayed()
                        onNodeWithText(cancel).requestFocus().performKeyInput { pressKey(Key.Enter) }
                        waitUntil { cancelled.isCompleted }
                        assertFalse(runBlocking { cancelled.await() })
                        waitUntil { controller.request.value == null }
                        waitForIdle()
                        val accepted = scope.async { controller.confirm(request) }
                        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(allow).fetchSemanticsNodes().size == 1 }
                        onNodeWithText(allow).requestFocus().performKeyInput { pressKey(Key.Enter) }
                        waitUntil { accepted.isCompleted }
                        assertTrue(runBlocking { accepted.await() })
                    }
                } finally {
                    scope.cancel()
                    application.close()
                }
            }
        } finally { LibresSettings.languageCode = previous }
    }

    @Test
    fun chineseAndEnglishPairingRecoverFocusAndBlockLateImeWhileUnavailable() {
        val previous = LibresSettings.languageCode
        try {
            for ((language, label, pair) in listOf(Triple("en", "One-time link", "Preview and pair"),
                Triple("zhHans", "一次性链接", "预览并配对"))) {
                LibresSettings.languageCode = language
                runComposeUiTest {
                    var link by mutableStateOf("")
                    var busy by mutableStateOf(false)
                    var unavailable by mutableStateOf<String?>(null)
                    var calls = 0
                    setContent { MaterialTheme { Box(Modifier.size(640.dp, 720.dp)) {
                        PluginDevelopmentContent(true, emptyList(), emptyMap(), link, busy, remember { SnackbarHostState() },
                            onBack = {}, onLink = { link = it }, onPair = { calls++ }, onOpen = {}, onReload = {},
                            onRestart = {}, onReset = {}, onRevoke = {}, unavailable = unavailable, cloudConfigured = true)
                    } } }
                    onNodeWithText(label).performTextInput("https://development.example/connect#" + "a".repeat(43))
                    onNodeWithText(label).assertIsFocused().performImeAction()
                    runOnIdle { assertEquals(1, calls); busy = true }
                    onNodeWithText(pair).assertIsNotEnabled()
                    runOnIdle { busy = false; unavailable = "原始错误 raw failure" }
                    onNodeWithText(pair).assertIsNotEnabled()
                    val ime = onNodeWithText(label).fetchSemanticsNode().config[SemanticsActions.OnImeAction].action
                    runOnIdle { assertNotNull(ime).invoke(); assertEquals(1, calls) }
                    runOnIdle { unavailable = null }
                    onNodeWithText(label).requestFocus().performKeyInput { pressKey(Key.Tab) }
                    onNodeWithText(pair).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                    runOnIdle { assertEquals(2, calls) }
                }
            }
        } finally { LibresSettings.languageCode = previous }
    }

    @Test
    fun masterDetailRailAndMediumSwitcherSwitchActiveProject() {
        val firstManifest = PluginManifest(
            manifestVersion = 1,
            id = "org.example.alpha",
            name = "Alpha Project",
            version = "0.2.0",
            apiVersion = 1,
            main = "main.js",
            licensing = PluginLicensing("standalone"),
            buildSdkVersion = "0.1.0",
        )
        val secondManifest = PluginManifest(
            manifestVersion = 1,
            id = "org.example.beta",
            name = "Beta Project",
            version = "0.4.0",
            apiVersion = 1,
            main = "main.js",
            licensing = PluginLicensing("standalone"),
            buildSdkVersion = "0.1.0",
        )
        val projects = listOf(
            PluginDevelopmentProject("alpha-dev", "https://dev.example/alpha", firstManifest, PluginDevelopmentStatus("connected", 4)),
            PluginDevelopmentProject("beta-dev", "https://dev.example/beta", secondManifest, PluginDevelopmentStatus("updating", 9)),
        )

        runComposeUiTest {
            val scheme = getDefaultColorScheme(false)
            setContent {
                MaterialTheme(colorScheme = scheme) {
                    Box(Modifier.size(1366.dp, 900.dp)) {
                        PluginDevelopmentContent(
                            enabled = true,
                            projects = projects,
                            diagnostics = emptyMap(),
                            link = "",
                            busy = false,
                            snackbar = remember { SnackbarHostState() },
                            onBack = {},
                            onLink = {},
                            onPair = {},
                            onOpen = {},
                            onReload = {},
                            onRestart = {},
                            onReset = {},
                            onRevoke = {},
                            cloudConfigured = true,
                        )
                    }
                }
            }
            onNodeWithText("org.example.alpha · 0.2.0").assertIsDisplayed()
            val pixels = onRoot().captureToImage().toPixelMap()
            assertEquals(scheme.surface, pixels[24, pixels.height - 24], "Project list background")
            onNodeWithTag("plugin-dev-rail-beta-dev").performClick()
            onNodeWithText("org.example.beta · 0.4.0").assertIsDisplayed()
        }

        runComposeUiTest {
            setContent {
                MaterialTheme {
                    Box(Modifier.size(720.dp, 900.dp)) {
                        PluginDevelopmentContent(
                            enabled = true,
                            projects = projects,
                            diagnostics = emptyMap(),
                            link = "",
                            busy = false,
                            snackbar = remember { SnackbarHostState() },
                            onBack = {},
                            onLink = {},
                            onPair = {},
                            onOpen = {},
                            onReload = {},
                            onRestart = {},
                            onReset = {},
                            onRevoke = {},
                            cloudConfigured = true,
                        )
                    }
                }
            }
            onNodeWithTag("plugin-dev-tab-beta-dev").performClick()
            onNodeWithText("org.example.beta · 0.4.0").assertIsDisplayed()
        }
    }
}
