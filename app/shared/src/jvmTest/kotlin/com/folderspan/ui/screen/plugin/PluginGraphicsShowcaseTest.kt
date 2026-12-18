package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.*
import com.folderspan.plugin.graphics.host.GraphicsHostEnvironment
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing
import kotlinx.serialization.json.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginGraphicsShowcaseTest {
    @Test
    fun showcaseBudgetOnlyOverridesDefaultSlices() = runBlocking {
        val budgets = mutableListOf<Int>()
        val probe = object : PluginEngine {
            override suspend fun start(pack: PluginPackage): PluginSliceResult = error("Unexpected start")
            override suspend fun runSlice(inbound: List<JsonObject>, budgetMillis: Int): PluginSliceResult {
                budgets += budgetMillis
                return PluginSliceResult(emptyList())
            }
            override suspend fun close() = Unit
        }
        val engine = ShowcaseTestEngine(probe)
        engine.runSlice(emptyList())
        engine.runSlice(emptyList(), 50)
        engine.runSlice(emptyList(), 2_000)
        probe.runSlice(emptyList())
        assertEquals(listOf(1_000, 50, 2_000, PluginLimits.SLICE_MILLIS), budgets)
    }

    @Test
    fun realChartsPublishVisiblePixelsThroughTheComposeHost() = runShowcaseUiTest(width = 640, height = 900) {
        val output = Path.of("build/reports/plugin-graphics-showcase")
        Files.createDirectories(output)
        Files.deleteIfExists(output.resolve("verification.json"))
        val id = "org.folderspan.sdk-showcase"
        var page by mutableStateOf("charts-gallery")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        lateinit var runtime: PluginRuntimeManager
        val repository = PluginRepository(PluginTestBlobStore(), { true }, { runtime.stop(it) })
        val engines = mutableListOf<QuickJsPluginEngine>()
        runtime = PluginRuntimeManager(repository, scope, { _, _, _ -> JsonNull }, {}, engineFactory = {
            val engine = QuickJsPluginEngine(Dispatchers.Swing.immediate)
            engines += engine
            ShowcaseTestEngine(engine)
        })
        val heap = mutableListOf<JsonObject>()
        fun property(target: Any, name: String): Any = target.javaClass.methods.first {
            it.name.startsWith("get" + name.replaceFirstChar { it.uppercase() }) && it.parameterCount == 0
        }.invoke(target)
        fun recordHeap(phase: String) {
            val field = QuickJsPluginEngine::class.java.getDeclaredField("engine").also { it.isAccessible = true }
            val vm = assertNotNull(field.get(engines.last()), "No QuickJS engine at $phase")
            val usage = vm.javaClass.getMethod("getMemoryUsage").invoke(vm)
            fun metric(name: String) = usage.javaClass.getMethod("get" + name.replaceFirstChar { it.uppercase() }).invoke(usage) as Long
            val collection = QuickJsPluginEngine::class.java.getDeclaredField("lastGraphicsCollection").also { it.isAccessible = true }.get(engines.last())
            val bridge = QuickJsPluginEngine::class.java.getDeclaredField("graphicsBridge").also { it.isAccessible = true }.get(engines.last())
            val pages = bridge.javaClass.getDeclaredMethod("allPages").also { it.isAccessible = true }.invoke(bridge) as List<*>
            val entries = pages.flatMap { page ->
                val domain = property(page!!, "domain")
                val resources = property(domain, "resources")
                val graph = resources.javaClass.methods.first { it.name.startsWith("graphSnapshot") && it.parameterCount == 0 }.invoke(resources)
                property(graph, "nodes") as List<*>
            }
            val unknown = entries.filter { property(it!!, "dependenciesComplete") == false }.map {
                    val reference = property(it!!, "reference")
                    property(reference, "type")
                }.groupingBy { it }.eachCount()
            val row = buildJsonObject {
                put("phase", phase); put("allocated", metric("mallocSize")); put("used", metric("memoryUsedSize"))
                put("objects", metric("objCount")); put("properties", metric("propCount")); put("functions", metric("jsFuncCount"))
                put("evaluationTimeoutMillis", vm.javaClass.getMethod("getEvaluationTimeoutMillis").invoke(vm) as Long)
                put("nativeResources", entries.size)
                put("canvasDrawScopes", entries.count { property(property(it!!, "reference"), "type") == "androidx.compose.ui.graphics.drawscope.CanvasDrawScope" })
            }
            assertEquals(
                SHOWCASE_SLICE_MILLIS.toLong(),
                row.getValue("evaluationTimeoutMillis").jsonPrimitive.long,
                "QuickJS timeout at $phase",
            )
            heap += row
            println("Graphics heap: $row collection=$collection unknown=$unknown owners=" + vm.javaClass.getMethod("jobOwnerStats").invoke(vm))
        }
        val bytes = Files.readAllBytes(Path.of(System.getProperty("folderspan.showcasePlugin")))
        val pack = runBlocking { PluginPackage.read(bytes) }
        var current by mutableStateOf<PluginUiNode?>(null)
        val collector = scope.launch { runtime.trees.collect { current = it[id]?.get(page) } }
        fun nodes(node: PluginUiNode): List<PluginUiNode> = listOf(node) + (node.children + node.slots.values).flatMap(::nodes)
        try {
            setContent {
                MaterialTheme {
                    val density = LocalDensity.current
                    val direction = LocalLayoutDirection.current
                    val resolver = LocalFontFamilyResolver.current
                    val environment by rememberUpdatedState(GraphicsHostEnvironment(density.density, density.fontScale, direction, currentPluginGraphicsTheme()))
                    DisposableEffect(runtime, page) {
                        val attachment = runtime.attachGraphicsPageEnvironment(id, page, { environment }, { resolver })
                        onDispose { attachment.close() }
                    }
                    Box(Modifier.size(640.dp, 900.dp).testTag("chart-gallery")) {
                        key(page) { current?.let { PluginUiRenderer(it, pack.files, { event ->
                            scope.launch { runtime.sendUserEvent(id, buildJsonObject {
                                put("type", "uiEvent"); put("pageId", page); put("handlerId", event.handlerId); put("value", event.value)
                                put("nodeKey", event.nodeKey); put("eventName", event.eventName); put("generation", event.generation); put("sequence", event.sequence)
                            }) }
                        }) } }
                    }
                }
            }
            runBlocking {
                assertTrue(repository.install(bytes))
                runtime.initialize()
                runtime.send(id, buildJsonObject { put("type", "pageOpen"); put("pageId", page) })
            }
            waitUntil(timeoutMillis = 20_000) {
                current?.let { tree -> nodes(tree).count { it.type == "Chart" } == 16 } == true ||
                    runtime.diagnostics.value[id].orEmpty().isNotEmpty()
            }
            assertNotNull(current, "${runtime.diagnostics.value[id]} ${runtime.logs.value[id]?.takeLast(3)}")
            waitForIdle()
            val charts = nodes(requireNotNull(current)).filter { it.type == "Chart" }
            assertEquals(16, charts.size)
            runOnIdle { recordHeap("charts-open") }
            runOnIdle {
                val handle = requireNotNull(charts.first().graphicsSurface)
                val frame = handle.acquireFrame()
                assertNotNull(frame, "${handle.state.value}; ${runtime.diagnostics.value[id]}")
                frame.use {
                    val pixels = it.image.toPixelMap()
                    assertTrue((0 until pixels.height step 3).any { y -> (0 until pixels.width step 3).any { x ->
                        val color = pixels[x, y]
                        color.alpha > 0f && maxOf(color.red, color.green, color.blue) - minOf(color.red, color.green, color.blue) > .2f
                    } }, "The real line chart has no colored geometry")
                }
            }
            onAllNodesWithText("读取开发调试状态").onFirst().assertIsDisplayed()
            Files.write(output.resolve("charts-visible.png"), encodeImage(onNodeWithTag("chart-gallery").captureToImage(), ImageFormat.Png).getOrThrow().bytes)
            val chartRows = nodes(requireNotNull(current)).filter { node -> node.type == "Column" && node.children.any { it.type == "Chart" } }
            assertEquals(16, chartRows.size)
            chartRows.forEach { row ->
                val title = row.children.first().properties.getValue("text").jsonPrimitive.content
                onNode(hasScrollAction()).performScrollToNode(hasText(title))
                waitForIdle()
                runOnIdle {
                    row.children.first { it.type == "Chart" }.graphicsSurface!!.acquireFrame().use { frame ->
                        assertNotNull(frame, "$title: ${runtime.diagnostics.value[id]}")
                        val pixels = frame.image.toPixelMap()
                        val colors = (0 until pixels.height step 3).flatMap { y -> (0 until pixels.width step 3).map { x -> pixels[x, y].value } }.toSet()
                        assertTrue(colors.size > 4, "$title contains no visible native content")
                    }
                }
                val diagnostics = runtime.diagnostics.value[id].orEmpty()
                assertTrue(diagnostics.isEmpty(), "Chart $title: $diagnostics")
                if (title.startsWith("热力")) Files.write(output.resolve("heatmap-visible.png"), encodeImage(onNodeWithTag("chart-gallery").captureToImage(), ImageFormat.Png).getOrThrow().bytes)
            }
            runBlocking { runtime.send(id, buildJsonObject { put("type", "pageClose"); put("pageId", page) }) }
            runOnIdle { page = "canvas-gallery"; current = null }
            waitForIdle()
            runBlocking { runtime.send(id, buildJsonObject { put("type", "pageOpen"); put("pageId", page) }) }
            waitUntil(timeoutMillis = 20_000) { current != null || runtime.diagnostics.value[id].orEmpty().isNotEmpty() }
            assertNotNull(current, runtime.diagnostics.value[id].toString())
            waitForIdle()
            val canvas = nodes(requireNotNull(current)).single { it.type == "Canvas" }.graphicsSurface!!
            runOnIdle { assertNotNull(canvas.acquireFrame()).close() }
            runOnIdle { recordHeap("canvas-open") }
            val canvasTree = current
            val times = mutableListOf<Long>()
            val frames = mutableSetOf<Int>()
            repeat(60) {
                val before = canvas.state.value.revision
                val started = System.nanoTime()
                onNodeWithText("仅重绘此画布").performClick()
                waitUntil(timeoutMillis = 10_000) { canvas.state.value.revision > before }
                waitForIdle()
                times += System.nanoTime() - started
                runOnIdle {
                    canvas.acquireFrame()!!.use { frame ->
                        val pixels = frame.image.toPixelMap()
                        var hash = 1
                        for (y in 0 until pixels.height step 8) for (x in 0 until pixels.width step 8) hash = hash * 31 + pixels[x, y].value.hashCode()
                        frames += hash
                        if (times.size % 10 == 0) recordHeap("canvas-redraw-${times.size}")
                    }
                }
            }
            assertTrue(frames.size > 3, "Canvas invalidation did not repaint its changed geometry")
            assertSame(canvasTree, current, "Canvas invalidation rebuilt the Widget page")
            onNodeWithTag("chart-gallery").performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(10f, 10f)) }
            runBlocking { runtime.send(id, buildJsonObject { put("type", "pageClose"); put("pageId", page) }) }
            runOnIdle { page = "canvas-exercises"; current = null }
            waitForIdle()
            runBlocking { runtime.send(id, buildJsonObject { put("type", "pageOpen"); put("pageId", page) }) }
            waitUntil(timeoutMillis = 20_000) { current != null || runtime.diagnostics.value[id].orEmpty().isNotEmpty() || runtime.states.value[id]?.phase == "failed" }
            assertNotNull(current, "Exercises: ${runtime.diagnostics.value[id]} ${runtime.states.value[id]} ${runtime.logs.value[id]?.takeLast(4)}")
            waitForIdle()
            val exerciseCanvas = nodes(requireNotNull(current)).single { it.type == "Canvas" }.graphicsSurface!!
            runOnIdle { assertNotNull(exerciseCanvas.acquireFrame(), runtime.diagnostics.value[id].toString()).close(); recordHeap("exercises-open") }
            mainClock.autoAdvance = false
            onNodeWithText("开始显示帧").performClick()
            val startedRevision = exerciseCanvas.state.value.revision
            repeat(1000) {
                mainClock.advanceTimeByFrame()
                waitForIdle()
                if (it % 200 == 0) runOnIdle { recordHeap("animation-$it") }
                val diagnostics = runtime.diagnostics.value[id].orEmpty()
                assertTrue(diagnostics.isEmpty(), "Canvas frame ${it + 1}, revision ${exerciseCanvas.state.value.revision}: $diagnostics")
            }
            assertTrue(runtime.diagnostics.value[id].orEmpty().isEmpty() && runtime.states.value[id]?.phase != "failed", "Exercises animation: ${runtime.diagnostics.value[id]} ${runtime.states.value[id]} ${runtime.logs.value[id]?.takeLast(4)}")
            runOnIdle { recordHeap("animation-1000") }
            val initialScopes = heap.single { it["phase"]?.jsonPrimitive?.content == "exercises-open" }.getValue("canvasDrawScopes").jsonPrimitive.int
            heap.filter { it["phase"]?.jsonPrimitive?.content?.startsWith("animation-") == true }.forEach {
                assertTrue(it.getValue("canvasDrawScopes").jsonPrimitive.int <= initialScopes + 1, "Private chart scopes grow with display frames: $it")
            }
            onNodeWithText("暂停显示帧").performClick()
            mainClock.advanceTimeByFrame()
            waitForIdle()
            mainClock.autoAdvance = true
            runOnIdle { recordHeap("animation-paused") }
            assertTrue(exerciseCanvas.state.value.revision > startedRevision + 500, "Exercises: ${runtime.diagnostics.value[id]} ${runtime.states.value[id]} ${runtime.logs.value[id]?.takeLast(4)}")
            assertTrue(runtime.diagnostics.value[id].orEmpty().isEmpty(), runtime.diagnostics.value[id].toString())
            Files.write(output.resolve("canvas-visible.png"), encodeImage(onNodeWithTag("chart-gallery").captureToImage(), ImageFormat.Png).getOrThrow().bytes)
            Files.writeString(output.resolve("verification.json"), buildJsonObject {
                put("verifiedAt", java.time.Instant.now().toString())
                put("packageSha256", java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) })
                put("animationFrames", exerciseCanvas.state.value.revision - startedRevision); put("chartsDisplayed", 16); put("canvasRedraws", times.size); put("distinctCanvasFrames", frames.size)
                put("medianUpdateMilliseconds", times.sorted()[times.size / 2] / 1_000_000.0)
                put("maximumUpdateMilliseconds", times.max() / 1_000_000.0)
                put("diagnostics", runtime.diagnostics.value[id].orEmpty().size); put("heap", JsonArray(heap))
            }.toString())
        } finally {
            collector.cancel()
            runBlocking { runtime.close() }
            scope.cancel()
        }
    }
}
