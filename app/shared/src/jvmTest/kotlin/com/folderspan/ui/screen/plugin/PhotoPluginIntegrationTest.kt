package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.file.LocalFileEndpointGateway
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

@OptIn(ExperimentalTestApi::class)
class PhotoPluginIntegrationTest {
    @Test
    fun embeddedPhotoViewUsesRealWidgetEventsAndDisposesOnSelectionChange() = runDesktopComposeUiTest(width = 440, height = 680) {
        val id = "org.folderspan.photo-properties"
        val dir = Files.createTempDirectory("photo-preview")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = PluginTestBlobStore()
        val repository = PluginRepository(store, { true }, {})
        val files = PluginFileApi(FileEndpointResolver(mapOf(FileProtocol.Local to { LocalFileEndpointGateway() }))) {
            _, _, _, _, _ -> error("Unexpected transfer")
        }
        val host = PluginHostApi(repository, store, scope, files, log = { _, _ -> })
        val runtime = PluginRuntimeManager(repository, scope, host::call, host::stop)
        fun picture(name: String, width: Int): FileSimpleInfo {
            val path = dir.resolve(name)
            assertTrue(ImageIO.write(BufferedImage(width, 19, BufferedImage.TYPE_INT_RGB), "png", path.toFile()))
            return FileSimpleInfo.pathFileSimpleInfo(path.toString()).copy(
                name = name, isDirectory = false, size = Files.size(path), updatedDate = Files.getLastModifiedTime(path).toMillis())
        }
        fun awaitText(text: String) {
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(text).assertIsDisplayed()
        }
        try {
            var file by mutableStateOf(picture("first.png", 37))
            val second = picture("second.png", 10)
            var dark by mutableStateOf(false)
            runBlocking {
                assertTrue(repository.install(Files.readAllBytes(Path.of(System.getProperty("folderspan.photoFixture")))))
                repository.setDirectoryGrants(id, listOf(PluginDirectoryRule("local", dir.toString())))
                runtime.initialize()
            }
            setContent {
                val installed by repository.plugins.collectAsState()
                val selected = file
                val views = pluginFileViews(installed.values, selected)
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    Column {
                        key(selected) {
                            if (views.isNotEmpty()) PluginFileViewPanel(views, installed, "en", runtime) {
                                runtime.loadFileView(it, selected, "en")
                            }
                        }
                    }
                }
            }
            val source = "Photo Properties · Image dimensions"
            onNodeWithText(source).performClick()
            awaitText("PNG · 37 × 19 px")
            onNodeWithText("Photo Properties", useUnmergedTree = true)
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
                useUnmergedTree = true).assertExists()
            onNodeWithText("Show pixel count").assertHasClickAction()
            onNodeWithText("Show pixel count").requestFocus().performKeyInput { pressKey(Key.Enter) }
            awaitText("703 pixels")
            runOnIdle { dark = true }
            awaitText("703 pixels")
            runOnIdle { file = second }
            onNodeWithText("703 pixels").assertDoesNotExist()
            onNodeWithText(source).performClick()
            awaitText("PNG · 10 × 19 px")
            onNodeWithText("Show pixel count").performClick()
            awaitText("190 pixels")
            runBlocking { repository.setPermission(id, "files.read", false) }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("190 pixels").fetchSemanticsNodes().isEmpty() }
            onNodeWithText(source).assertDoesNotExist()
            assertTrue(runtime.trees.value[id].isNullOrEmpty())
        } finally {
            runBlocking { runtime.close() }
            scope.cancel()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun signedPngDetailsReadOnlyHeadersInBothLanguagesAndRejectRevokedGrant() = runBlocking<Unit> {
        val id = "org.folderspan.photo-properties"
        val dir = Files.createTempDirectory("p1-photos")
        val path = dir.resolve("header.png")
        val store = PluginTestBlobStore()
        val repository = PluginRepository(store, { true }, {})
        val files = PluginFileApi(FileEndpointResolver(mapOf(FileProtocol.Local to { LocalFileEndpointGateway() }))) {
            _, _, _, _, _ -> error("No transfer expected")
        }
        val host = PluginHostApi(repository, store, this, files, log = { _, _ -> })
        val readBytes = mutableListOf<Pair<Int, Int>>()
        val manager = PluginRuntimeManager(repository, this, { plugin, op, args ->
            if (op == "fs.readBytes") {
                readBytes.add(args.getValue("offset").jsonPrimitive.int to args.getValue("length").jsonPrimitive.int)
            }
            host.call(plugin, op, args)
        }, host::stop)
        try {
            val png = BufferedImage(37, 19, BufferedImage.TYPE_INT_RGB)
            assertTrue(ImageIO.write(png, "png", path.toFile()))
            val selected = FileSimpleInfo.pathFileSimpleInfo(path.toString()).copy(
                name = path.fileName.toString(), isDirectory = false,
                size = Files.size(path), updatedDate = Files.getLastModifiedTime(path).toMillis())
            assertTrue(repository.install(Files.readAllBytes(Path.of(System.getProperty("folderspan.photoFixture")))))
            manager.initialize()
            fun choices() = pluginFileViews(repository.plugins.value.values, selected)
            assertTrue(choices().isEmpty())
            repository.setDirectoryGrants(id, listOf(PluginDirectoryRule("local", dir.toString())))
            val view = choices().single { it.target.id == "dimensions" }
            assertEquals("file.details", view.target.point)
            assertEquals("dimensions", view.target.id)
            assertEquals("photo", view.choice.provider.id)
            for (language in listOf("en", "zh-Hans")) {
                val result = assertIs<PluginFileView.Details>(manager.loadFileView(view, selected, language))
                val labels = if (language == "en") listOf("Format", "Width (px)", "Height (px)")
                    else listOf("格式", "宽度 (px)", "高度 (px)")
                assertEquals(labels, result.fields.map { it.label })
                assertEquals(listOf(JsonPrimitive("PNG"), JsonPrimitive(37), JsonPrimitive(19)), result.fields.map { it.value })
            }
            assertEquals(listOf(0 to 2, 2 to 22, 0 to 2, 2 to 22), readBytes)
            assertEquals("conflict", assertFailsWith<PluginApiException> {
                manager.loadFileView(view, selected.copy(size = selected.size + 1L), "en")
            }.code)
            repository.setPermission(id, "files.read", false)
            assertTrue(choices().isEmpty())
            assertEquals("permission_denied", assertFailsWith<PluginApiException> {
                manager.loadFileView(view, selected, "en")
            }.code)
            assertEquals(4, readBytes.size)
        } finally {
            manager.close()
            dir.toFile().deleteRecursively()
        }
    }
}
