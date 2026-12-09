package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.FolderSpanAppTheme
import com.folderspan.MAIN_PLUGIN_HOST_ID
import com.folderspan.PluginStandaloneWindowContent
import com.folderspan.PluginWindowTarget
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.Local
import com.folderspan.di.appModule
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.localization.AppLanguageMode
import com.folderspan.plugin.*
import com.folderspan.pluginFileMenuActionsProvider
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.components.file.FileMenu
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.Settings
import io.github.skeptick.libres.LibresSettings
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.koin.compose.KoinContext
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginVideoPreviewUiTest {
    private class EventPause(val type: String) {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
    }

    @Test
    fun realButtonAndFileMenuKeepTheirOwnHostAcrossFocusChangesAndClose() = runDesktopComposeUiTest(width = 680, height = 540) {
        val previousLanguage = LibresSettings.languageCode
        val previousConsent = SettingsUtils.welcomeAgreementAccepted.value
        val settings = createInMemorySettings(SettingsUtils.KEY_APPEARANCE_LANGUAGE to AppLanguageMode.English.name)
        SettingsUtils.init(settings)
        SettingsUtils.setWelcomeAgreementAccepted(true)
        LibresSettings.languageCode = "en"
        val directory = Files.createTempDirectory("folderspan-video-ui-")
        val video = Files.writeString(directory.resolve("video.mp4"), "preview source bytes")
        val id = "org.example.video-ui"
        val standaloneId = "desktop:video-ui"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = PluginTestBlobStore()
        val repository = PluginRepository(store, { true }, {})
        val picker = PluginFilePickerController()
        val files = PluginFileApi(FileEndpointResolver()) { _, _, _, _, _ -> error("Ordinary file access must not be used") }
        val host = PluginHostApi(repository, store, scope, files, log = { _, _ -> }, filePicker = picker)
        val nextEvent = AtomicReference<EventPause?>()
        val runtime = PluginRuntimeManager(repository, scope, host::call, host::stop, engineFactory = {
            val engine = createPluginEngine()
            object : PluginEngine by engine {
                override suspend fun runSlice(inbound: List<JsonObject>, budgetMillis: Int): PluginSliceResult {
                    val pause = nextEvent.get()
                    if (pause != null && inbound.any { it["type"] == JsonPrimitive(pause.type) } && nextEvent.compareAndSet(pause, null)) {
                        pause.entered.complete(Unit)
                        pause.resume.await()
                    }
                    return engine.runSlice(inbound, budgetMillis)
                }
            }
        })
        val application = koinApplication {
            modules(appModule() + module {
                single<Settings> { settings }
                single<PluginBlobStore> { store }
                single { repository }
                single { runtime }
                single { files }
                single { picker }
                single { PluginEndpointApi() }
                single(named("pluginScope")) { scope }
                single { PluginProcessRuntimeCoordinator(scope, SettingsUtils.welcomeAgreementAccepted) { _, ready ->
                    ready()
                    awaitCancellation()
                } }
            })
        }
        val development = application.koin.get<PluginDevelopmentManager>()
        val ref = buildJsonObject { put("endpoint", "local"); put("path", video.toString()) }
        val source = """
            import {ui, plugin, Button, Text, StatelessWidget, registerPages} from '@folderspan/sdk';
            const ref = $ref;
            const preview = (source, file) => ui.openVideoPreview(file).then(
                () => console.log(source + ':mounted'),
                error => console.log(source + ':' + error.code));
            class PreviewPage extends StatelessWidget {
                build() { return Button({content: Text('Preview from button'), onClick: () => preview('button', ref)}); }
            }
            registerPages({main: PreviewPage});
            plugin.on('fileAction', event => preview('menu', event.files[0].ref));
            plugin.on('notificationClick', () => preview('notification', ref));
        """.trimIndent()
        val manifest = PluginManifest(1, id, "Preview fixture", "1.0.0", 1, "main.js",
            icon = "assets/plugin.png", permissions = setOf("files.read"), contributes = PluginContributions(
                toolboxPages = listOf(PluginPage("main", "Main")),
                fileActions = listOf(
                    PluginFileAction("preview", "Preview selected"),
                    PluginFileAction("details", "Video details", "assets/action.png",
                        PluginActionCondition(extensions = setOf("mp4"), targets = setOf("file"))),
                ),
            ), runtimeModules = mapOf("@folderspan/sdk" to "1"), licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0")
        fun iconBytes(color: Color): ByteArray {
            val bitmap = ImageBitmap(8, 8)
            Canvas(bitmap).drawRect(0f, 0f, 8f, 8f, Paint().apply { this.color = color })
            return encodeImage(bitmap, ImageFormat.Png).getOrThrow().bytes
        }
        val archive = ByteArrayOutputStream().let { output ->
            ZipOutputStream(output).use { zip ->
                signedUiTestFiles(mapOf(
                    "manifest.json" to Json.encodeToString(manifest).encodeToByteArray(),
                    "main.js" to source.encodeToByteArray(),
                    "assets/plugin.png" to iconBytes(Color.Red),
                    "assets/action.png" to iconBytes(Color.Blue),
                )).forEach { (path, bytes) ->
                    zip.putNextEntry(ZipEntry(path)); zip.write(bytes); zip.closeEntry()
                }
            }
            output.toByteArray()
        }
        var standaloneFocused by mutableStateOf(true)
        var showStandalone by mutableStateOf(true)
        val file = FileSimpleInfo.pathFileSimpleInfo(video.toString()).copy(name = "video.mp4", isDirectory = false)
        var selected by mutableStateOf(FileSimpleInfo.pathFileSimpleInfo(directory.toString()))
        val menuFailure = AtomicReference<String?>()
        fun assertMenuIcon(title: String, color: Color) {
            val pixels = onNodeWithText(title).assertIsDisplayed().captureToImage().toPixelMap()
            assertTrue((0 until pixels.width).any { pixels[it, pixels.height / 2] == color }, "图标颜色与配置不符：$title")
        }
        fun logged(message: String) = runtime.logs.value[id].orEmpty().any { it.message == message }
        fun waitForLog(message: String) = waitUntil(timeoutMillis = 5_000) { logged(message) }
        fun waitForRequest(presenter: PluginVideoPreviewHost): PluginVideoPreviewRequest {
            waitUntil(timeoutMillis = 5_000) { presenter.requests.value.isNotEmpty() }
            return presenter.requests.value.single()
        }
        var mainPresenter: PluginVideoPreviewHost? = null
        var standalonePresenter: PluginVideoPreviewHost? = null
        try {
            runBlocking {
                assertTrue(repository.install(archive))
                repository.setDirectoryGrants(id, listOf(PluginDirectoryRule("local", directory.toString())))
            }
            setContent {
                KoinContext(application.koin) {
                    FolderSpanAppTheme {
                        Column(Modifier.fillMaxSize()) {
                            PluginFilePickerHost(MAIN_PLUGIN_HOST_ID, isWindowFocused = !standaloneFocused)
                            val actions = pluginFileMenuActionsProvider(scope) { menuFailure.set(it) }
                            FileMenu(pluginActions = actions(listOf(selected), Local(), directory.toString()))
                            if (showStandalone) Box(Modifier.weight(1f)) {
                                PluginStandaloneWindowContent(PluginWindowTarget(id, "main"), standaloneId,
                                    isWindowFocused = standaloneFocused, onCloseContainer = { showStandalone = false },
                                    onOpenMainRecovery = { error("Unexpected recovery") })
                            }
                        }
                    }
                }
            }
            waitUntil(timeoutMillis = 8_000) {
                runtime.trees.value[id]?.get("main") != null || runtime.diagnostics.value[id].orEmpty().isNotEmpty() ||
                    runtime.logs.value[id].orEmpty().any { it.level == "error" }
            }
            assertNotNull(runtime.trees.value[id]?.get("main"),
                "Page failed to render: ${runtime.states.value[id]} ${runtime.logs.value[id]} ${runtime.diagnostics.value[id]}")
            onNodeWithText("Preview from button").assertIsDisplayed().performClick()
            waitForLog("button:unsupported")

            val standalone = assertNotNull(picker.videoPreview.attach(standaloneId)).also { standalonePresenter = it }
            val main = assertNotNull(picker.videoPreview.attach(MAIN_PLUGIN_HOST_ID)).also { mainPresenter = it }
            val buttonPause = EventPause("uiEvent")
            nextEvent.set(buttonPause)
            onNodeWithText("Preview from button").performClick()
            waitUntil(timeoutMillis = 5_000) { buttonPause.entered.isCompleted }
            runOnIdle { standaloneFocused = false }
            waitForIdle()
            assertNull(picker.videoPreview.capture(standaloneId))
            buttonPause.resume.complete(Unit)
            val fromButton = waitForRequest(standalone)
            assertTrue(main.requests.value.isEmpty())
            assertFalse(logged("button:mounted"))
            runBlocking { assertTrue(fromButton.confirmMounted()) }
            waitForLog("button:mounted")
            fromButton.close()

            onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
            assertMenuIcon("Preview selected · Preview fixture", Color.Red)
            onNodeWithText("Video details").assertDoesNotExist()
            runOnIdle { selected = file }
            assertMenuIcon("Preview fixture", Color.Red)
            onNodeWithText("Preview selected").assertDoesNotExist()
            onNodeWithText("Preview fixture").performMouseInput { click() }
            assertMenuIcon("Preview selected", Color.Red)
            assertMenuIcon("Video details", Color.Blue)
            val screenshot = Path.of("build/reports/file-menu/plugin-submenu.png")
            Files.createDirectories(screenshot.parent)
            val submenu = onAllNodes(isPopup()).onLast()
            Files.write(screenshot, encodeImage(submenu.captureToImage(), ImageFormat.Png).getOrThrow().bytes)
            onNodeWithText("Preview selected").performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Preview selected").assertDoesNotExist()
            onNodeWithText("Preview fixture").assertIsDisplayed().performMouseInput { click() }

            val menuPause = EventPause("fileAction")
            nextEvent.set(menuPause)
            onNodeWithText("Preview selected").performMouseInput { click() }
            onNodeWithText("Preview fixture").assertDoesNotExist()
            onNodeWithText("Preview selected").assertDoesNotExist()
            waitUntil(timeoutMillis = 5_000) { menuPause.entered.isCompleted || menuFailure.get() != null }
            assertNull(menuFailure.get())
            runOnIdle { standaloneFocused = true }
            waitForIdle()
            assertNull(picker.videoPreview.capture(MAIN_PLUGIN_HOST_ID))
            menuPause.resume.complete(Unit)
            val fromMenu = waitForRequest(main)
            assertTrue(standalone.requests.value.isEmpty())
            runBlocking { assertTrue(fromMenu.confirmMounted()) }
            waitForLog("menu:mounted")
            fromMenu.close()

            runBlocking { runtime.sendUserEvent(id, buildJsonObject { put("type", "notificationClick") }) }
            waitForLog("notification:permission_denied")
            runBlocking {
                runtime.sendFileAction(id, "preview", listOf(file), pluginFileReference(FileProtocol.Local, "", directory.toString()))
            }
            waitForLog("menu:permission_denied")
            assertTrue(main.requests.value.isEmpty())
            assertTrue(standalone.requests.value.isEmpty())

            onNodeWithText("Preview from button").performClick()
            val pending = waitForRequest(standalone)
            onNodeWithText("Preview from button").performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Preview from button").assertDoesNotExist()
            runBlocking {
                withTimeout(5_000) { pending.awaitClosed() }
                assertFalse(pending.confirmMounted())
            }
            assertTrue(main.requests.value.isEmpty())
            assertEquals(1, runtime.logs.value[id].orEmpty().count { it.message == "button:mounted" })
        } finally {
            nextEvent.getAndSet(null)?.resume?.complete(Unit)
            standalonePresenter?.close()
            mainPresenter?.close()
            runBlocking { development.close(); runtime.close(); host.close() }
            scope.cancel()
            application.close()
            directory.toFile().deleteRecursively()
            SettingsUtils.setWelcomeAgreementAccepted(previousConsent)
            LibresSettings.languageCode = previousLanguage
        }
    }
}
