package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.Color
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.localization.ResolvedAppLanguage
import com.folderspan.pluginDevtoolsTheme
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.FileEndpointResolver
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class PluginDevtoolsLiveUiTest {
    @Test
    fun realBrowserPanelsPauseOriginalWidgetAndKeepFormalPluginOperable() = runTest(timeout = 180.seconds) {
        assumeTrue("需要 -PpluginDevtoolsBrowserAcceptance=true 才运行真实浏览器验收",
            System.getProperty("folderspan.devtoolsBrowserAcceptance") == "true")
        with(DesktopComposeUiTest(width = 1440, height = 720, testTimeout = 180.seconds,
            useStandardTestDispatcherForComposition = true)) {
            runTest {
                val root = Files.createTempDirectory("folderspan-devtools-live")
                val project = root.resolve("project")
                val scripts = Path.of(System.getProperty("folderspan.liveProjectScript")).parent
                val output = Path.of("build/reports/plugin-devtools-live").toAbsolutePath().also(Files::createDirectories)
                val port = ServerSocket(0).use { it.localPort }
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val existingOwners = Thread.getAllStackTraces().keys.filter { it.name == "folderspan-plugin-development" }.toSet()
                val store = PluginTestBlobStore()
                val files = PluginFileApi(FileEndpointResolver()) { _, _, _, _, _ -> JsonNull }
                val devtoolsLanguage = MutableStateFlow(ResolvedAppLanguage.SimplifiedChinese)
                val manager = PluginDevelopmentManager(
                    store, files, scope, { true }, language = devtoolsLanguage,
                )
                val id = "org.folderspan.devtools-live"
                var development by mutableStateOf<PluginUiNode?>(null)
                var formal by mutableStateOf<PluginUiNode?>(null)
                var devtoolsDark by mutableStateOf(false)
                var formalRuntime: PluginRuntimeManager? = null
                var formalHost: PluginHostApi? = null
                val processes = mutableListOf<Process>()
                val collectors = mutableListOf<Job>()
                var log = root.resolve("service.log")
                var pairing: String? = null
                var browserUrl: String? = null
                fun start(script: String, arguments: List<String>, logName: String): Process =
                    ProcessBuilder(listOf("node", scripts.resolve(script).toString()) + arguments)
                        .redirectErrorStream(true).redirectOutput(root.resolve(logName).toFile()).start().also(processes::add)
                fun startService(logName: String): Process {
                    log = root.resolve(logName); pairing = null; browserUrl = null
                    val service = start("devtools-live-project.mjs", listOf(project.toString(), port.toString()), logName)
                    waitUntil(timeoutMillis = 60_000) {
                        val text = if (Files.exists(log)) Files.readString(log) else ""
                        check(service.isAlive) { text }
                        pairing = Regex("folderspan://plugin-development\\?[^\\s]+").find(text)?.value
                        browserUrl = Regex("http://127\\.0\\.0\\.1:[0-9]+/devtools/#ticket=[^\\s]+").find(text)?.value
                        pairing != null && browserUrl != null
                    }
                    return service
                }
                fun stopService(service: Process) {
                    val descendants = service.descendants().toList()
                    service.outputStream.write(byteArrayOf(3)); service.outputStream.flush()
                    assertTrue(service.waitFor(10, TimeUnit.SECONDS), "Node development service did not exit")
                    assertEquals(0, service.exitValue())
                    waitUntil(timeoutMillis = 5000) { descendants.none { it.isAlive } }
                }
                fun awaitMarker(name: String, browser: Process) {
                    waitUntil(timeoutMillis = 30_000) {
                        check(browser.isAlive || browser.exitValue() == 0) { Files.readString(root.resolve("browser.log")) }
                        Files.exists(root.resolve(name))
                    }
                }
                fun mark(name: String) { Files.writeString(root.resolve(name), "ready\n") }
                fun click(tag: String, text: String) {
                    onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag))).performClick()
                }
                fun awaitText(tag: String, text: String) {
                    waitUntil(timeoutMillis = 15_000) {
                        (if (tag == "development") development else formal)?.nodes()?.any { it.properties["text"] == JsonPrimitive(text) } == true
                    }
                    onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag))).assertIsDisplayed()
                }
                fun event(event: PluginNodeEvent) = buildJsonObject {
                    put("type", "uiEvent"); put("pageId", "main"); put("handlerId", event.handlerId)
                    put("nodeKey", event.nodeKey); put("eventName", event.eventName); put("value", event.value)
                    put("generation", event.generation); put("sequence", event.sequence)
                }
                try {
                    var service = startService("service.log")
                    runBlocking {
                        manager.setEnabled(true)
                        assertTrue(manager.pair(requireNotNull(pairing)))
                    }
                    waitUntil(timeoutMillis = 15_000) { manager.projects.value.values.singleOrNull()?.status?.phase == "connected" }
                    val environment = assertNotNull(manager.environment(manager.projects.value.keys.single()))
                    val developmentHost = environment.javaClass.getDeclaredField("host").apply { isAccessible = true }.get(environment) as PluginHostApi
                    val network = PluginNetworkApi(HttpClient(MockEngine { request ->
                        assertEquals("https://example.test/data", request.url.toString())
                        assertEquals("private-live-token", request.headers["Authorization"])
                        respond("live-network-response", HttpStatusCode.OK, headersOf("Content-Type", "text/plain"))
                    }))
                    // Mock only the upstream HTTP transport; SDK calls, grants and recording use the real host.
                    developmentHost.javaClass.getDeclaredField("network").apply { isAccessible = true }.let { field ->
                        runBlocking { (field.get(developmentHost) as PluginNetworkApi).close() }
                        field.set(developmentHost, network)
                    }
                    lateinit var runtime: PluginRuntimeManager
                    val repository = PluginRepository(store, { true }, { runtime.stop(it) })
                    val host = PluginHostApi(repository, store, scope, files, log = { pluginId, message -> runtime.appendLog(pluginId, "error", message) })
                    runtime = PluginRuntimeManager(repository, scope, host::call, host::stop)
                    formalHost = host; formalRuntime = runtime
                    fun privateReference(host: PluginHostApi) = runBlocking {
                        val directory = host.call(id, "fs.getPrivateDirectory", JsonObject(emptyMap())).jsonObject
                        JsonObject(directory + ("path" to JsonPrimitive("/live.txt")))
                    }
                    val developmentFile = privateReference(developmentHost)
                    lateinit var formalFile: JsonObject
                    runBlocking {
                        assertTrue(repository.install(Files.readAllBytes(project.resolve("formal.fsplugin"))))
                        runtime.initialize()
                        formalFile = privateReference(host)
                        developmentHost.call(id, "fs.writeText", buildJsonObject { put("ref", developmentFile); put("text", "development-private") })
                        host.call(id, "fs.writeText", buildJsonObject { put("ref", formalFile); put("text", "formal-private") })
                        host.call(id, "storage.set", buildJsonObject { put("key", "settings"); putJsonObject("value") { put("owner", "formal"); put("count", 99) } })
                        runtime.send(id, buildJsonObject { put("type", "pageOpen"); put("pageId", "main") })
                    }
                    collectors += scope.launch { environment.runtime.trees.collect { development = it[id]?.get("main") } }
                    collectors += scope.launch { runtime.trees.collect { formal = it[id]?.get("main") } }
                    setContent {
                        MaterialTheme(colorScheme = if (devtoolsDark) darkColorScheme(primary = Color(0xff8bceff)) else lightColorScheme(primary = Color(0xff245f99))) {
                            val theme = pluginDevtoolsTheme(MaterialTheme.colorScheme, devtoolsDark)
                            SideEffect { manager.updateDevtoolsTheme(theme) }
                            Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                                Box(Modifier.weight(1f).fillMaxHeight().testTag("development")) {
                                    development?.let { tree -> PluginUiRenderer(tree, emptyMap(), { action ->
                                        scope.launch { environment.sendUserEvent(id, event(action)) }
                                    }, highlight = environment.developmentHighlight.collectAsState().value,
                                        inspection = PluginPageInspection(environment, id, "main")) }
                                }
                                Box(Modifier.weight(1f).fillMaxHeight().testTag("formal")) {
                                    formal?.let { tree -> PluginUiRenderer(tree, emptyMap(), { action ->
                                        scope.launch { runtime.sendUserEvent(id, event(action)) }
                                    }) }
                                }
                            }
                        }
                    }
                    awaitText("development", "Live Count: 0"); awaitText("formal", "Live Count: 0")
                    click("development", "Save storage"); awaitText("development", "Storage saved")
                    click("development", "Request network"); awaitText("development", "Network 200")
                    val browser = start("devtools-live-browser.mjs", listOf(requireNotNull(browserUrl), root.toString(), output.toString()), "browser.log")
                    awaitMarker("theme-ready", browser)
                    runOnIdle { devtoolsDark = true }
                    awaitMarker("theme-checked", browser)
                    awaitMarker("highlight-ready", browser)
                    val highlight = assertNotNull(environment.developmentHighlight.value)
                    assertEquals(JsonPrimitive("main"), highlight["pageId"])
                    assertEquals(JsonPrimitive(development!!.generation), highlight["generation"])
                    mark("highlight-checked")
                    awaitMarker("breakpoint-ready", browser)
                    click("development", "Add one")
                    awaitMarker("paused-ready", browser)
                    awaitText("development", "Live Count: 0")
                    click("formal", "Add one"); awaitText("formal", "Live Count: 1")
                    Files.write(output.resolve("native-paused-and-formal-alive.png"), encodeImage(onRoot().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
                    mark("formal-alive")
                    val formalValue = buildJsonObject { put("owner", "formal"); put("count", 99) }
                    fun stored(host: PluginHostApi) = runBlocking { host.call(id, "storage.get", buildJsonObject { put("key", "settings") }) }
                    awaitMarker("storage-written", browser)
                    assertEquals(buildJsonObject { put("owner", "devtools"); put("count", 42) }, stored(developmentHost))
                    assertEquals(formalValue, stored(host)); mark("storage-write-checked")
                    awaitMarker("storage-deleted", browser)
                    assertEquals(JsonNull, stored(developmentHost))
                    assertEquals(formalValue, stored(host)); mark("storage-delete-checked")
                    fun privateText(host: PluginHostApi, ref: JsonObject) = runBlocking {
                        host.call(id, "fs.readText", buildJsonObject { put("ref", ref) }).jsonObject.getValue("text").jsonPrimitive.content
                    }
                    awaitMarker("files-written", browser)
                    assertEquals("devtools-private", privateText(developmentHost, developmentFile))
                    assertEquals("formal-private", privateText(host, formalFile)); mark("files-write-checked")
                    awaitMarker("files-deleted", browser)
                    runBlocking {
                        assertFailsWith<PluginApiException> { developmentHost.call(id, "fs.stat", buildJsonObject { put("ref", developmentFile) }) }
                    }
                    assertEquals("formal-private", privateText(host, formalFile)); mark("files-delete-checked")
                    awaitMarker("continued", browser); awaitText("development", "Live Count: 1")
                    click("development", "Add one"); awaitText("development", "Live Count: 2")
                    awaitText("formal", "Live Count: 1"); mark("second-click-done")
                    awaitMarker("async-ready", browser); click("development", "Async error")
                    awaitMarker("async-checked", browser)
                    waitUntil(timeoutMillis = 15_000) { manager.diagnostics.value.values.flatten().any {
                        it["message"]?.jsonPrimitive?.contentOrNull?.contains("live async diagnostic 73") == true &&
                            it["stack"]?.jsonPrimitive?.contentOrNull?.contains("src/pages/main.ts:") == true
                    } }
                    awaitText("development", "Live Count: 2"); mark("async-diagnostic-checked")
                    awaitMarker("save-breakpoint-ready", browser); click("development", "Add one")
                    awaitMarker("paused-save-ready", browser)
                    awaitText("development", "Live Count: 2")
                    val source = project.resolve("src/pages/main.ts")
                    val original = Files.readString(source)
                    val saved = original.replace("Live Count:", "Saved Count:")
                    val previousRevision = manager.projects.value.values.single().status.revision
                    Files.writeString(source, saved)
                    awaitText("development", "Saved Count: 3")
                    waitUntil(timeoutMillis = 15_000) { manager.projects.value.values.single().status.let {
                        it.phase == "connected" && it.revision > previousRevision
                    } }
                    assertEquals(1, environment.runtime.logs.value[id].orEmpty().count { "live count updated" in it.message && "3" in it.message },
                        "Saving while paused replayed the original callback")
                    val savedRevision = manager.projects.value.values.single().status.revision
                    mark("save-applied"); awaitMarker("save-target-checked", browser)
                    Files.writeString(source, saved.replace("const next = previous + 1;", "const next: MissingLiveType = previous + 1;"))
                    waitUntil(timeoutMillis = 15_000) { Files.readString(log).contains("Cannot find name 'MissingLiveType'") }
                    assertEquals(savedRevision, manager.projects.value.values.single().status.revision)
                    click("development", "Add one"); awaitText("development", "Saved Count: 4")
                    mark("compile-failure-checked"); awaitMarker("compile-target-checked", browser)
                    Files.writeString(source, saved)
                    waitUntil(timeoutMillis = 15_000) { environment.status.value.let {
                        it.phase == "connected" && it.error == null && it.revision > savedRevision
                    } }
                    awaitText("development", "Saved Count: 4")
                    val workingRevision = environment.status.value.revision
                    Files.writeString(source, saved + "\nthrow new Error('live failed replacement');\n")
                    var originalFailure: JsonObject? = null
                    waitUntil(timeoutMillis = 30_000) {
                        originalFailure = manager.diagnostics.value.values.flatten().firstOrNull {
                            it["message"]?.jsonPrimitive?.contentOrNull?.contains("live failed replacement") == true &&
                                it["stack"]?.jsonPrimitive?.contentOrNull?.contains("src/pages/main.ts:") == true &&
                                (it["revision"]?.jsonPrimitive?.longOrNull ?: 0) > workingRevision
                        }
                        environment.status.value.let { it.phase != "updating" && it.error != null } && originalFailure != null
                    }
                    assertEquals("connected", environment.status.value.phase, "Failed replacement did not finish rollback")
                    assertEquals(workingRevision, environment.status.value.revision)
                    assertEquals("running", environment.runtime.states.value[id]?.phase)
                    awaitText("development", "Saved Count: 4")
                    Files.writeString(output.resolve("runtime-rollback.json"), buildJsonObject {
                        put("status", Json.encodeToJsonElement(environment.status.value))
                        put("workingRevision", workingRevision); put("originalFailure", assertNotNull(originalFailure))
                        put("retainedTreeGeneration", assertNotNull(development).generation)
                        put("retainedWidgetCount", 4)
                    }.toString())
                    mark("runtime-failure-checked"); awaitMarker("runtime-target-checked", browser)
                    click("development", "Add one"); awaitText("development", "Saved Count: 5")
                    assertEquals(formalValue, stored(host)); assertEquals(JsonNull, stored(developmentHost))
                    mark("runtime-failure-clicked"); awaitMarker("runtime-click-checked", browser)
                    Files.writeString(source, saved)
                    waitUntil(timeoutMillis = 15_000) { manager.projects.value.values.single().status.revision > workingRevision }
                    awaitText("development", "Saved Count: 5")
                    Files.writeString(root.resolve("valid-build-revision"), environment.status.value.revision.toString())
                    mark("valid-build-restored")
                    awaitMarker("disconnect-breakpoint-ready", browser); click("development", "Add one")
                    awaitMarker("disconnect-recovered", browser); awaitText("development", "Saved Count: 6")
                    mark("disconnect-host-checked"); awaitMarker("browser-reclaimed", browser)
                    stopService(service)
                    waitUntil(timeoutMillis = 15_000) { manager.projects.value.values.single().status.phase == "reconnecting" }
                    click("development", "Add one"); awaitText("development", "Saved Count: 7")
                    service = startService("service-reconnected.log")
                    waitUntil(timeoutMillis = 15_000) { manager.projects.value.values.single().status.phase == "connected" }
                    awaitText("development", "Saved Count: 7")
                    Files.writeString(root.resolve("reconnect-url"), requireNotNull(browserUrl))
                    awaitMarker("language-ready", browser)
                    devtoolsLanguage.value = ResolvedAppLanguage.English
                    awaitMarker("language-en-checked", browser)
                    devtoolsLanguage.value = ResolvedAppLanguage.SimplifiedChinese
                    awaitMarker("language-checked", browser)
                    awaitMarker("reconnected-browser", browser)
                    awaitText("formal", "Live Count: 1"); assertEquals(formalValue, stored(host))
                    stopService(service)
                    waitUntil(timeoutMillis = 15_000) { manager.projects.value.values.single().status.phase == "reconnecting" }
                    runBlocking { manager.revoke(environment.projectId) }
                    assertTrue(manager.projects.value.isEmpty())
                    assertNull(manager.environment(environment.projectId))
                    assertTrue(Json.parseToJsonElement(runBlocking { store.get("development/registry.json") }!!.decodeToString())
                        .jsonObject["projects"]?.jsonObject.orEmpty().isEmpty())
                    mark("offline-revoked")
                    waitUntil(timeoutMillis = 15_000) { !browser.isAlive }
                    assertEquals(0, browser.exitValue(), Files.readString(root.resolve("browser.log")))
                    val verification = Json.parseToJsonElement(Files.readString(output.resolve("verification.json"))).jsonObject
                    assertEquals(JsonPrimitive(true), verification["passed"])
                    assertEquals(JsonPrimitive(true), verification["realQuickjsBackend"])
                } finally {
                    val owners = Thread.getAllStackTraces().keys.filter { it.name == "folderspan-plugin-development" && it !in existingOwners }
                    collectors.forEach(Job::cancel)
                    try {
                        runBlocking {
                            try { formalRuntime?.close() }
                            finally { try { formalHost?.close() } finally { manager.close() } }
                        }
                        assertTrue(owners.none { it.isAlive }, "Test left a development VM owner thread running")
                    } finally {
                        scope.cancel()
                        for (process in processes.asReversed()) {
                            val descendants = process.descendants().toList()
                            if (process.isAlive) {
                                process.destroy()
                                if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS) }
                            }
                            for (child in descendants.asReversed()) if (child.isAlive) {
                                child.destroy()
                                try { child.onExit().get(5, TimeUnit.SECONDS) }
                                catch (_: java.util.concurrent.TimeoutException) { child.destroyForcibly(); child.onExit().get(5, TimeUnit.SECONDS) }
                            }
                            assertFalse(process.isAlive, "Test left a process running")
                            assertTrue(descendants.none { it.isAlive }, "Test left a child process running")
                        }
                        Files.list(root).use { paths -> paths.filter { it.fileName.toString().endsWith(".log") }.forEach {
                            Files.copy(it, output.resolve(it.fileName), StandardCopyOption.REPLACE_EXISTING)
                        } }
                        // Detach local package junctions before removing the temporary project on Windows.
                        for (name in listOf("sdk", "plugin-tools")) {
                            val dependency = project.resolve("node_modules/@folderspan/$name")
                            if (Files.exists(dependency) && !dependency.toRealPath().startsWith(root.toRealPath())) Files.delete(dependency)
                        }
                        Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
                        assertTrue(Files.exists(scripts.resolve("devtools-live-project.mjs")), "Cleanup removed local tooling")
                    }
                }
            }
        }
    }

    private fun PluginUiNode.nodes(): List<PluginUiNode> = listOf(this) + (children + slots.values).flatMap { it.nodes() }
}
