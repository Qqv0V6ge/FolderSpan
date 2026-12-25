package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.FileEndpointResolver
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginLiveDevelopmentUiTest {
    @Test
    fun livePairingReloadInputScrollRecoveryAndRevokedShowcaseInstallation() = runDesktopComposeUiTest(width = 720, height = 900) {
        val root = Files.createTempDirectory("folderspan-live-ui")
        var project = root.resolve("counter")
        val script = Path.of(System.getProperty("folderspan.liveProjectScript"))
        val port = ServerSocket(0).use { it.localPort }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val manager = PluginDevelopmentManager(PluginTestBlobStore(),
            PluginFileApi(FileEndpointResolver()) { _, _, _, _, _ -> JsonNull }, scope, { true })
        var process: Process? = null
        var log = root.resolve("node.log")
        var processNumber = 0
        fun start(): String {
            log = root.resolve("node-${++processNumber}.log")
            process = ProcessBuilder("node", script.toString(), project.toString(), port.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start()
            var link: String? = null
            try {
                waitUntil(timeoutMillis = 30_000) {
                    val output = if (Files.exists(log)) Files.readString(log) else ""
                    check(process!!.isAlive) { output }
                    link = Regex("folderspan://plugin-development\\?[^\\s]+").find(output)?.value
                    link != null
                }
            } catch (failure: ComposeTimeoutException) {
                val child = requireNotNull(process)
                val descendants = child.descendants().use { values -> values.limit(8).map {
                    "${it.pid()}:${it.info().commandLine().orElse("unknown").take(512)}"
                }.toList() }
                val output = if (Files.exists(log)) Files.readString(log).takeLast(8192) else "<missing>"
                throw AssertionError(
                    "Development pairing link missing before manager enable/open: project=$project; " +
                        "node=${child.pid()} alive=${child.isAlive}; children=$descendants; " +
                        "projects=${manager.projects.value.keys}; log=$log; output=$output",
                    failure,
                )
            }
            val pluginRoot = script.parent.parent.parent
            for ((packageName, directory) in listOf("sdk" to "sdk", "plugin-tools" to "tooling")) {
                assertEquals(pluginRoot.resolve(directory).toRealPath(),
                    project.resolve("node_modules/@folderspan/$packageName").toRealPath(),
                    "Native live development must use the current local $packageName")
            }
            return requireNotNull(link)
        }
        fun stop() {
            val child = process ?: return
            val descendants = child.descendants().toList()
            child.outputStream.write(byteArrayOf(3)); child.outputStream.flush()
            assertTrue(child.waitFor(10, TimeUnit.SECONDS), "Development process did not exit")
            assertEquals(0, child.exitValue())
            waitUntil(timeoutMillis = 5000) { descendants.none { it.isAlive } }
            process = null
        }
        var link by mutableStateOf("")
        var current by mutableStateOf<PluginUiNode?>(null)
        var management by mutableStateOf(true)
        var environment: PluginDevelopmentEnvironment? = null
        var pluginId = "org.folderspan.hello-widget"
        var view by mutableStateOf(PluginViewState())
        var collector: Job? = null
        var formalRuntime: PluginRuntimeManager? = null
        fun collect(runtime: PluginRuntimeManager) {
            collector?.cancel()
            collector = scope.launch { runtime.trees.collect { current = it[pluginId]?.get("main") } }
        }
        fun awaitText(text: String) {
            waitUntil(timeoutMillis = 15_000) { current?.nodes()?.any { it.properties["text"] == JsonPrimitive(text) } == true }
            onNodeWithText(text).assertIsDisplayed()
        }
        val output = Path.of("build/reports/plugin-development-live").also(Files::createDirectories)
        fun screenshot(name: String) {
            Files.write(output.resolve("$name.png"), encodeImage(onRoot().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
        }
        try {
            link = start()
            runBlocking { manager.setEnabled(true) }
            setContent {
                val projects by manager.projects.collectAsState()
                MaterialTheme { Box(Modifier.fillMaxSize()) {
                    if (management) PluginDevelopmentContent(true, projects.values.toList(), emptyMap(), link, false,
                        remember { SnackbarHostState() }, {}, { link = it }, {
                            scope.launch {
                                assertTrue(manager.pair(link))
                                environment = requireNotNull(manager.environment(manager.projects.value.keys.single()))
                                collect(environment!!.runtime)
                                management = false
                            }
                        }, { management = false }, {}, {}, {}, { id -> scope.launch { manager.revoke(id) } })
                    else current?.let { tree -> PluginUiRenderer(tree, emptyMap(), { event ->
                        scope.launch {
                            val message = buildJsonObject {
                                put("type", "uiEvent"); put("pageId", "main"); put("handlerId", event.handlerId)
                                put("nodeKey", event.nodeKey); put("eventName", event.eventName); put("value", event.value)
                                put("generation", event.generation); put("sequence", event.sequence)
                            }
                            formalRuntime?.sendUserEvent(pluginId, message) ?: environment!!.sendUserEvent(pluginId, message)
                        }
                    }, viewState = view) }
                } }
            }
            onNodeWithText(AppStrings.plugin_dev_pair).performClick()
            awaitText("Hello Widget · Count: 0")
            runBlocking {
                assertEquals("assets/icon.png", environment!!.repository.plugins.value.getValue(pluginId).manifest.icon)
                validatePluginIconBytes(assertNotNull(environment!!.repository.readIcon(pluginId, "assets/icon.png")))
            }
            repeat(5) { index -> onNodeWithText("Add one").performClick(); awaitText("Hello Widget · Count: ${index + 1}") }
            onNodeWithText("Type here").performTextInput("continuous input")
            waitUntil { view.inputs.values.any { it.value.text == "continuous input" } }
            val selection = view.inputs.values.single().value.selection
            onNode(hasScrollToIndexAction()).performScrollToIndex(30)
            onNodeWithText("Row 30").assertIsDisplayed()
            val page = project.resolve("src/pages/main.ts")
            val original = Files.readString(page)
            val diagnosticLine = original.lines().indexOfFirst { "Widget diagnostic example" in it } + 1
            val savedAt = System.nanoTime()
            Files.writeString(page, original.replace("Hello Widget", "Saved Widget"))
            awaitText("Saved Widget · Count: 5")
            val latencyMillis = (System.nanoTime() - savedAt) / 1_000_000
            onNodeWithText("continuous input").assertIsDisplayed()
            onNodeWithText("Row 30").assertIsDisplayed()
            runOnIdle { assertEquals(selection, view.inputs.values.single().value.selection) }
            screenshot("saved-state")
            Files.writeString(page, original.replace("content: Text('Add one')", "content: true"))
            waitUntil(timeoutMillis = 15_000) { Files.readString(log).contains("not assignable") }
            onNodeWithText("Add one").performClick(); awaitText("Saved Widget · Count: 6")
            Files.writeString(page, original)
            awaitText("Hello Widget · Count: 6")
            onNodeWithText("Test source diagnostic").performClick()
            waitUntil(timeoutMillis = 15_000) { manager.diagnostics.value.values.flatten().any {
                it["stack"]?.jsonPrimitive?.contentOrNull?.contains("src/pages/main.ts:$diagnosticLine:") == true
            } }
            stop()
            waitUntil(timeoutMillis = 15_000) { manager.projects.value.values.single().status.phase == "reconnecting" }
            awaitText("Hello Widget · Count: 6")
            start()
            waitUntil(timeoutMillis = 15_000) { manager.projects.value.values.single().status.phase == "connected" }
            awaitText("Hello Widget · Count: 6")
            onNodeWithText("continuous input").assertIsDisplayed()
            onNodeWithText("Row 30").assertIsDisplayed()
            process!!.outputStream.write("R".toByteArray()); process!!.outputStream.flush()
            awaitText("Hello Widget · Count: 0")
            onNodeWithText("Row 0").assertIsDisplayed()
            runOnIdle { management = true }
            onNodeWithText(AppStrings.plugin_dev_revoke).performClick()
            waitUntil { manager.projects.value.isEmpty() }
            assertNull(manager.environment(environment!!.projectId))
            stop()
            project = root.resolve("showcase")
            start()
            stop()
            val showcase = script.parent.parent.parent.resolve("examples/sdk-showcase")
            for (directory in listOf("src", "assets", "i18n")) {
                Files.walk(project.resolve(directory)).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
                Files.walk(showcase.resolve(directory)).use { paths -> paths.forEach { path ->
                    val target = project.resolve(directory).resolve(showcase.resolve(directory).relativize(path))
                    if (Files.isDirectory(path)) Files.createDirectories(target)
                    else Files.copy(path, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                } }
            }
            for (file in listOf("plugin.config.json", "tsconfig.json", "README.md"))
                Files.copy(showcase.resolve(file), project.resolve(file), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            pluginId = "org.folderspan.sdk-showcase"
            runOnIdle { current = null; view = PluginViewState() }
            link = start()
            onNodeWithText(AppStrings.plugin_dev_pair).performClick()
            waitUntil(timeoutMillis = 15_000) { current?.navigation?.pageId == "main" && !management }
            onNodeWithText("Icon Gallery").assertIsDisplayed()
            screenshot("development-showcase")
            runOnIdle { management = true }
            onNodeWithText(AppStrings.plugin_dev_revoke).performClick()
            waitUntil { manager.projects.value.isEmpty() }
            assertNull(manager.environment(environment!!.projectId))
            stop()
            collector?.cancel()
            runOnIdle { current = null; view = PluginViewState() }
            lateinit var runtime: PluginRuntimeManager
            val repository = PluginRepository(PluginTestBlobStore(), { true }, { runtime.stop(it) })
            runtime = PluginRuntimeManager(repository, scope, { _, _, _ -> JsonNull }, {})
            formalRuntime = runtime
            runBlocking {
                assertTrue(repository.install(Files.readAllBytes(Path.of(System.getProperty("folderspan.showcasePlugin")))))
                runtime.initialize()
                runtime.send(pluginId, buildJsonObject { put("type", "pageOpen"); put("pageId", "main") })
            }
            collect(runtime)
            runOnIdle { management = false }
            waitUntil(timeoutMillis = 15_000) { current?.navigation?.pageId == "main" }
            onNodeWithText("Icon Gallery").performClick()
            waitUntil(timeoutMillis = 15_000) { current?.navigation?.pageId == "icon-gallery" }
            val icons = current!!.nodes().single { it.type == "LazyVerticalGrid" }.properties.getValue("iconNames").jsonArray
            val iconIndex = icons.indexOf(JsonPrimitive("account_circle"))
            assertTrue(iconIndex >= 0)
            onNode(hasScrollToIndexAction()).performScrollToIndex(iconIndex)
            onNodeWithText("account_circle").assertIsDisplayed()
            screenshot("formal-showcase")
            assertTrue(manager.projects.value.isEmpty())
            Files.writeString(output.resolve("verification.json"), buildJsonObject {
                put("status", "passed"); put("saveToFirstTreeMillis", latencyMillis)
                put("pairing", "real Node and QuickJS through native Compose UI")
                put("inputSelectionAndScroll", "preserved"); put("compileError", "old page operable")
                put("diagnostics", "original TypeScript"); put("reconnect", "automatic"); put("restart", "cleared")
                put("showcase", "development paired, revoked, formally installed and interacted")
            }.toString())
        } finally {
            Files.list(root).use { files -> files.filter { it.fileName.toString().endsWith(".log") }.forEach {
                Files.copy(it, output.resolve(it.fileName), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } }
            collector?.cancel()
            runBlocking { formalRuntime?.close(); manager.close() }
            scope.cancel()
            process?.let { child ->
                val descendants = child.descendants().toList()
                child.destroy(); if (!child.waitFor(10, TimeUnit.SECONDS)) { child.destroyForcibly(); child.waitFor() }
                descendants.filter { it.isAlive }.forEach { it.destroy() }
                descendants.forEach { if (it.isAlive) it.onExit().get(5, TimeUnit.SECONDS) }
            }
            // Windows npm junctions must be detached before walking the temporary project.
            for (projectName in listOf("counter", "showcase")) for (packageName in listOf("sdk", "plugin-tools")) {
                val dependency = root.resolve("$projectName/node_modules/@folderspan/$packageName")
                if (Files.exists(dependency) && !dependency.toRealPath().startsWith(root.toRealPath())) Files.delete(dependency)
            }
            Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
            assertTrue(Files.exists(script), "Cleanup removed the local tooling")
            assertTrue(Files.exists(script.parent.parent.parent.resolve("sdk/package.json")), "Cleanup removed the local SDK")
        }
    }

    private fun PluginUiNode.nodes(): List<PluginUiNode> = listOf(this) + (children + slots.values).flatMap { it.nodes() }
}
