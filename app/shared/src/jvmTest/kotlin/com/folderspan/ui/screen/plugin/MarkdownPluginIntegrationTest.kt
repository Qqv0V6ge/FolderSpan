package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.PluginStandaloneWindowContent
import com.folderspan.PluginWindowTarget
import com.folderspan.closeAllDesktopPluginWindows
import com.folderspan.closeDesktopPluginWindow
import com.folderspan.desktopPluginWindows
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.file.LocalFileEndpointGateway
import com.folderspan.data.main.Local
import com.folderspan.di.appModule
import com.folderspan.localization.AppLanguageMode
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.test.createInMemorySettings
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.SettingsUtils.KEY_APPEARANCE_LANGUAGE
import com.russhwolf.settings.Settings
import io.github.skeptick.libres.LibresSettings
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.*
import org.koin.compose.KoinContext
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class MarkdownPluginIntegrationTest {
    @Test
    fun realMenuOpensSignedPreviewAndReusesIt() = runDesktopComposeUiTest(width = 960, height = 680) {
        val previousLanguage = LibresSettings.languageCode
        val previousConsent = SettingsUtils.welcomeAgreementAccepted.value
        val settings = createInMemorySettings(KEY_APPEARANCE_LANGUAGE to AppLanguageMode.English.name)
        SettingsUtils.init(settings)
        SettingsUtils.setWelcomeAgreementAccepted(true)
        val id = "org.folderspan.markdown-preview"
        val dir = Files.createTempDirectory("p1-markdown-documents")
        val first = Files.writeString(dir.resolve("first.md"), "# FreshPreviewPage\n\nFirstParagraph")
        val second = Files.writeString(dir.resolve("second.markdown"), "## ReusedPreviewPage\n\nSecondParagraph")
        val large = Files.writeString(dir.resolve("oversize.md"), "q".repeat(65537))
        val archive = Files.readAllBytes(Path.of(System.getProperty("folderspan.markdownFixture")))
        val store = PluginTestBlobStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = PluginRepository(store, { true }, {})
        val files = PluginFileApi(FileEndpointResolver(mapOf(FileProtocol.Local to { LocalFileEndpointGateway() }))) { _, _, _, _, _ -> error("No transfer expected") }
        val errors = ConcurrentLinkedQueue<String>()
        val host = PluginHostApi(repository, store, scope, files, log = { _, msg -> errors.add(msg) })
        val nextRead = CompletableDeferred<Unit>()
        val pending = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runtime = PluginRuntimeManager(repository, scope, { plugin, method, args ->
            if (method == "fs.readText" && nextRead.isCompleted && pending.complete(Unit)) release.await()
            host.call(plugin, method, args)
        }, host::stop)
        val application = koinApplication {
            modules(appModule() + module {
                single<Settings> { settings }
                single<PluginBlobStore> { store }
                single { repository }
                single { runtime }
                single { files }
                single { PluginEndpointApi() }
                single(named("pluginScope")) { scope }
                single { PluginProcessRuntimeCoordinator(scope, SettingsUtils.welcomeAgreementAccepted) { _, ready ->
                    ready()
                    awaitCancellation()
                } }
            })
        }
        val development = application.koin.get<PluginDevelopmentManager>()
        fun menu(vararg paths: Path) = pluginFileMenuActions(
            repository.plugins.value.values, true, paths.map { file ->
                FileSimpleInfo.pathFileSimpleInfo(file.toString()).copy(
                    name = file.fileName.toString(), isDirectory = false, size = Files.size(file),
                    updatedDate = Files.getLastModifiedTime(file).toMillis()
                )
            }, Local(), dir.toString(), runtime, scope, { errors.add(it) }, { null }
        )
        fun click(file: Path) {
            val item = menu(file).single { it.id.endsWith("/target:markdown") }
            runOnIdle { item.onClick(true) }
        }
        fun awaitDisplay(marker: String) {
            waitUntil(timeoutMillis = 20000) {
                assertTrue(errors.isEmpty(), errors.toString())
                onAllNodesWithText(marker, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText(marker, substring = true).assertIsDisplayed()
        }
        try {
            closeAllDesktopPluginWindows()
            runBlocking {
                assertTrue(repository.install(archive))
                assertFalse(repository.plugins.value.getValue(id).manifest.contributes.toolboxPages.single().showInToolbox)
                assertTrue(menu(first).isEmpty())
                repository.setDirectoryGrants(id, listOf(PluginDirectoryRule("local", dir.toString())))
                runtime.initialize()
            }
            setContent {
                KoinContext(application.koin) {
                    val sessions by desktopPluginWindows.collectAsState()
                    sessions.forEach { session ->
                        key(session.instanceId) {
                            PluginStandaloneWindowContent(session.target, "p1-desktop-" + session.instanceId,
                                onCloseContainer = { closeDesktopPluginWindow(session) },
                                onOpenMainRecovery = { error("Recovery not expected") },
                                onMetadataChanged = { _, _, _ -> })
                        }
                    }
                }
            }
            click(first)
            awaitDisplay("FreshPreviewPage")
            val opened = desktopPluginWindows.value.single()
            assertEquals(PluginWindowTarget(id, "preview"), opened.target)
            click(second)
            awaitDisplay("ReusedPreviewPage")
            val reused = desktopPluginWindows.value.single()
            assertEquals(opened.instanceId, reused.instanceId)
            assertEquals(opened.focusRequests + 1, reused.focusRequests)
            onNodeWithText("FreshPreviewPage").assertDoesNotExist()
            click(large)
            awaitDisplay("exceeds 64 KiB")
            assertEquals(opened.instanceId, desktopPluginWindows.value.single().instanceId)
            nextRead.complete(Unit)
            click(second)
            waitUntil(timeoutMillis = 10000) { pending.isCompleted }
            onNodeWithContentDescription("Close preview and go back").performClick()
            waitUntil(timeoutMillis = 10000) { desktopPluginWindows.value.isEmpty() }
            waitUntil(timeoutMillis = 10000) {
                runtime.logs.value[id].orEmpty().any { it.message.contains("extension kind=command status=cancelled") }
            }
            release.complete(Unit)
            waitForIdle()
            click(first)
            awaitDisplay("FreshPreviewPage")
            onNodeWithText("ReusedPreviewPage").assertDoesNotExist()
            assertTrue(desktopPluginWindows.value.single().instanceId != opened.instanceId)
            onNodeWithContentDescription("Close preview and go back").performClick()
            waitUntil(timeoutMillis = 10000) { desktopPluginWindows.value.isEmpty() }
            runBlocking { repository.setPermission(id, "files.read", false) }
            assertTrue(menu(first).isEmpty())

            // The same menu must work for another installation with a different grant and page.
            val batchId = "org.folderspan.batch-rename"
            val collision = Files.writeString(dir.resolve("draft-first.md"), "existing")
            runBlocking {
                assertTrue(repository.install(Files.readAllBytes(Path.of(System.getProperty("folderspan.batchRenameFixture")))))
                assertEquals(setOf("files.read", "files.write"), repository.plugins.value.getValue(batchId).manifest.permissions)
                assertTrue(menu(first, second).isEmpty())
                repository.setDirectoryGrants(batchId, listOf(PluginDirectoryRule("local", dir.toString())))
            }
            val action = menu(first, second).single { it.id.endsWith("/target:rename") }
            runOnIdle { action.onClick(true) }
            awaitDisplay("Conflict or blocked dependency")
            awaitDisplay("No conflict found")
            assertEquals(PluginWindowTarget(batchId, "plan"), desktopPluginWindows.value.single().target)
            onNodeWithText("Cancel").performClick()
            waitUntil(timeoutMillis = 10000) { desktopPluginWindows.value.isEmpty() }
            assertEquals("existing", Files.readString(collision))
            assertEquals("# FreshPreviewPage\n\nFirstParagraph", Files.readString(first))
            assertEquals("## ReusedPreviewPage\n\nSecondParagraph", Files.readString(second))
            assertEquals(4, dir.toFile().listFiles()!!.size)
            assertTrue(errors.isEmpty(), errors.toString())
        } finally {
            release.complete(Unit)
            closeAllDesktopPluginWindows()
            runBlocking {
                development.close()
                runtime.close()
            }
            scope.cancel()
            application.close()
            SettingsUtils.setWelcomeAgreementAccepted(previousConsent)
            LibresSettings.languageCode = previousLanguage
            dir.toFile().deleteRecursively()
        }
    }
}
