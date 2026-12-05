package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.ui.components.pagestate.PageViewState
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import strings.AppStrings
import kotlin.test.*
import kotlin.time.TimeSource

/** Called by opt-in generated tests with a fresh one-time link and the matching signed package. */
@OptIn(ExperimentalTestApi::class)
internal suspend fun ComposeUiTest.verifyLivePluginEndpoint(link: String, formalBytes: ByteArray) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val files = PluginFileApi(FileEndpointResolver()) { _, _, _, _, _ -> JsonNull }
    val manager = PluginDevelopmentManager(LiveEndpointBlobStore(), files, scope, { true })
    val id = "org.folderspan.hello-widget"
    var environment: PluginDevelopmentEnvironment? = null
    var current by mutableStateOf<PluginUiNode?>(null)
    var management by mutableStateOf(true)
    var dark by mutableStateOf(false)
    var width by mutableStateOf(600)
    var view by mutableStateOf(PluginViewState())
    var formalRuntime: PluginRuntimeManager? = null
    var collector: Job? = null
    fun collect(runtime: PluginRuntimeManager) {
        collector?.cancel()
        collector = scope.launch { runtime.trees.collect { current = it[id]?.get("main") } }
    }
    suspend fun awaitText(text: String) {
        waitUntil(timeoutMillis = 20_000) { current?.allNodes()?.any { it.properties["text"] == JsonPrimitive(text) } == true }
        onNodeWithText(text).assertIsDisplayed()
    }
    try {
        manager.setEnabled(true)
        setContent {
            val projects by manager.projects.collectAsState()
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Box(Modifier.size(width.dp, 900.dp)) {
                    if (management) PluginDevelopmentContent(true, projects.values.toList(), emptyMap(), link, false,
                        remember { SnackbarHostState() }, {}, {}, {
                            scope.launch {
                                assertTrue(manager.pair(link))
                                environment = requireNotNull(manager.environment(manager.projects.value.keys.single()))
                                collect(environment!!.runtime)
                                management = false
                            }
                        }, { management = false }, {}, {}, {}, { project -> scope.launch { manager.revoke(project) } })
                    else PluginPageContent("Live endpoint", PageViewState.Content, current, emptyMap(),
                        remember { SnackbarHostState() }, {}, {}, { event ->
                            scope.launch {
                                val message = buildJsonObject {
                                    put("type", "uiEvent"); put("pageId", "main"); put("handlerId", event.handlerId)
                                    put("nodeKey", event.nodeKey); put("eventName", event.eventName); put("value", event.value)
                                    put("generation", event.generation); put("sequence", event.sequence)
                                }
                                formalRuntime?.sendUserEvent(id, message) ?: environment!!.sendUserEvent(id, message)
                            }
                        }, viewState = view, onContext = { context -> scope.launch {
                            val event = buildJsonObject { put("type", "pageContext"); put("pageId", "main"); put("context", context) }
                            formalRuntime?.send(id, event) ?: environment!!.send(id, event)
                        } })
                }
            }
        }
        onNodeWithText(AppStrings.plugin_dev_pair).performClick()
        awaitText("Hello Widget · Count: 0")
        repeat(5) { index -> onNodeWithText("Add one").performClick(); awaitText("Hello Widget · Count: ${index + 1}") }
        onNodeWithText("Type here").performTextInput("native input")
        waitUntil { view.inputs.values.any { it.value.text == "native input" } }
        val selection = view.inputs.values.single().value.selection
        onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        onNodeWithText("Row 30").assertIsDisplayed()
        val savedAt = TimeSource.Monotonic.markNow()
        onNodeWithText("Save fixture").performClick()
        awaitText("Saved Widget · Count: 5")
        val saveToTreeMillis = savedAt.elapsedNow().inWholeMilliseconds
        onNodeWithText("native input").assertIsDisplayed()
        onNodeWithText("Row 30").assertIsDisplayed()
        onNodeWithText("Test source diagnostic").performClick()
        waitUntil(timeoutMillis = 20_000) { manager.diagnostics.value.values.flatten().any {
            it["stack"]?.jsonPrimitive?.contentOrNull?.contains("src/pages/main.ts:") == true
        } }
        runOnIdle { assertEquals(selection, view.inputs.values.single().value.selection); dark = true; width = 360 }
        waitUntil(timeoutMillis = 20_000) { current?.allNodes()?.any { it.properties["text"]?.jsonPrimitive?.contentOrNull?.contains("dark") == true } == true }
        onNodeWithText("native input").assertIsDisplayed()
        awaitText("Saved Widget · Count: 5")
        runOnIdle { management = true }
        onNodeWithText(AppStrings.plugin_dev_revoke).performClick()
        waitUntil(timeoutMillis = 10_000) { manager.projects.value.isEmpty() }
        assertNull(manager.environment(requireNotNull(environment).projectId))
        collector?.cancelAndJoin()
        runOnIdle { current = null; view = PluginViewState() }
        lateinit var runtime: PluginRuntimeManager
        val repository = PluginRepository(LiveEndpointBlobStore(), { true }, { runtime.stop(it) })
        runtime = PluginRuntimeManager(repository, scope, { _, _, _ -> JsonNull }, {})
        formalRuntime = runtime
        assertTrue(repository.install(formalBytes))
        runtime.initialize()
        collect(runtime)
        runtime.send(id, buildJsonObject { put("type", "pageOpen"); put("pageId", "main") })
        runOnIdle { management = false }
        awaitText("Hello Widget · Count: 0")
        onNodeWithText("Add one").performClick()
        awaitText("Hello Widget · Count: 1")
        println("FOLDERSPAN_LIVE_ENDPOINT " + buildJsonObject {
            put("status", "passed"); put("saveToTreeMillis", saveToTreeMillis)
            put("pairing", "real HTTP transport"); put("inputSelectionAndScroll", "preserved")
            put("themeAndSize", "actual PluginPageContent context")
            put("diagnostics", "original TypeScript")
            put("formalPackage", "paired project revoked, same signed project installed and clicked")
        })
    } finally {
        collector?.cancelAndJoin()
        formalRuntime?.close()
        manager.close()
        scope.cancel()
    }
}

private fun PluginUiNode.allNodes(): List<PluginUiNode> = listOf(this) + (children + slots.values).flatMap { it.allNodes() }

private class LiveEndpointBlobStore : PluginBlobStore {
    private val files = mutableMapOf<String, ByteArray>()
    private val mutex = Mutex()
    override suspend fun get(path: String) = mutex.withLock { files[path]?.copyOf() }
    override suspend fun put(path: String, bytes: ByteArray) { mutex.withLock { files[path] = bytes.copyOf() } }
    override suspend fun delete(path: String) { mutex.withLock { files.remove(path) } }
    override suspend fun list(prefix: String) = mutex.withLock { files.keys.filter { it.startsWith(prefix) }.sorted() }
}
