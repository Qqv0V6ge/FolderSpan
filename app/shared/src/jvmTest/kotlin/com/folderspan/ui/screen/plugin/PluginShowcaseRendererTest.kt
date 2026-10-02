package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.OkioPluginBlobStore
import com.folderspan.plugin.PluginPackage
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginRuntimeManager
import com.folderspan.plugin.PluginUiNode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import java.nio.file.Files
import java.nio.file.Path
import okio.Path.Companion.toOkioPath
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.*
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class PluginShowcaseRendererTest {
    @Test fun actualPackageRendersDirectorySourceTableAndOverlaysAcrossWidths() {
        verifyWindow("desktop", 1000)
        verifyWindow("narrow", 360)
    }

    @Test fun actualPackageRendersLayoutsAcrossWideWindows() {
        verifyWindow("wide", 1280, layoutOnly = true)
        verifyWindow("ultrawide", 3326, layoutOnly = true)
    }

    private fun verifyWindow(name: String, width: Int, layoutOnly: Boolean = false) = runDesktopComposeUiTest(width = width, height = 760) {
        val id = "org.folderspan.sdk-showcase"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        lateinit var runtime: PluginRuntimeManager
        val storeDirectory = Files.createTempDirectory("folderspan-showcase-renderer")
        val repository = PluginRepository(OkioPluginBlobStore(storeDirectory.toOkioPath()), { true }, { runtime.stop(it) })
        runtime = PluginRuntimeManager(repository, scope, { _, _, _ -> JsonNull }, {})
        val pack = runBlocking { PluginPackage.read(Files.readAllBytes(Path.of(System.getProperty("folderspan.showcasePlugin")))) }
        var tree by mutableStateOf<PluginUiNode?>(null)
        var dark by mutableStateOf(false)
        val views = PluginViewState()
        val collector = scope.launch { runtime.trees.collect { tree = it[id]?.get("main") } }
        val folder = Path.of("build/reports/sdk-showcase")
        Files.createDirectories(folder)
        fun context() = runBlocking { runtime.send(id, buildJsonObject {
            put("type", "pageContext"); put("pageId", "main"); putJsonObject("context") { put("width", width); put("height", 760); put("dark", dark); put("language", "zh-Hans") }
        }) }
        fun screenshot(name: String): ImageBitmap {
            val bitmap = onNodeWithTag("showcase").captureToImage()
            assertEquals(width, bitmap.width)
            assertEquals(760, bitmap.height)
            val pixels = bitmap.toPixelMap()
            assertTrue((0 until pixels.height step 16).any { y -> (0 until pixels.width step 16).any { x -> pixels[x, y] != pixels[0, 0] } }, "Screenshot must contain rendered content")
            Files.write(folder.resolve("$name.png"), encodeImage(bitmap, ImageFormat.Png).getOrThrow().bytes)
            return bitmap
        }
        fun assertNoRendererErrors() {
            onAllNodes(SemanticsMatcher("widget renderer error") { node ->
                node.config.getOrElseNullable(SemanticsProperties.Text) { null }.orEmpty().any {
                    it.text.startsWith("UI ") || it.text.startsWith("Expanded requires a bounded main axis")
                }
            }).assertCountEquals(0)
        }
        fun assertBackgroundBefore(text: String, color: Color, bitmap: ImageBitmap) {
            val bounds = onNodeWithText(text, substring = false).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val rootBounds = onNodeWithTag("showcase").fetchSemanticsNode().boundsInRoot
            val x = (bounds.left - rootBounds.left - 6).roundToInt()
            val y = (bounds.center.y - rootBounds.top).roundToInt()
            assertTrue(x in 0 until bitmap.width && y in 0 until bitmap.height, "$text background sample must be on screen")
            assertTrue(bitmap.toPixelMap()[x, y].matches(color), "$text must have the configured visible background")
        }
        fun verifyLayouts(prefix: String = name) {
            onNodeWithText("布局与样式", substring = false).performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "layout" }
            assertNoRendererErrors()
            onNodeWithText("Container", substring = false).assertIsDisplayed()
            val theme = if (dark) darkColorScheme() else lightColorScheme()
            assertBackgroundBefore("Container", theme.surfaceVariant, screenshot("$prefix-layout-container-theme"))
            if (width >= 1200) onNodeWithText("Container", substring = false).assertWidthIsEqualTo(920.dp)
            onNodeWithText("背景颜色").performClick()
            onNodeWithText("浅蓝色 #dbeafe", substring = false).performClick()
            waitUntil(timeoutMillis = 5000) {
                tree?.descendants()?.any {
                    it.text("key").endsWith(":kresponsive-background") && it.properties["sx"]?.jsonObject?.get("backgroundColor")?.jsonPrimitive?.content == "#dbeafe"
                } == true
            }
            assertNoRendererErrors()
            assertBackgroundBefore("Container", Color(0xFFDBEAFE), screenshot("$prefix-layout-container-custom"))
            onNodeWithText("64 dp 高度 · 12 dp 内边距", substring = false).performScrollTo().assertIsDisplayed()
            assertColorArea(onNodeWithText("64 dp 高度 · 12 dp 内边距", substring = false).captureToImage(), Color(0xFFDCFCE7), 1000)
            assertBackgroundBefore("64 dp 高度 · 12 dp 内边距", theme.surfaceVariant, screenshot("$prefix-layout-padding"))
            onNodeWithText("Stack 叠层", substring = false).performScrollTo().assertIsDisplayed()
            val stackImage = onNodeWithContentDescription("叠层图片").performScrollTo().assertIsDisplayed()
            stackImage.assertWidthIsEqualTo(120.dp).assertHeightIsEqualTo(120.dp)
            val imageBounds = stackImage.getUnclippedBoundsInRoot()
            val overlayBounds = onNodeWithText("Stack 叠层", substring = false).getUnclippedBoundsInRoot()
            assertTrue(overlayBounds.height.value < imageBounds.height.value / 2, "Stack text must leave the image visible")
            assertStackImageVisible(stackImage.captureToImage(), requireNotNull(decodePluginIcon(pack.files.getValue("assets/showcase.png"))))
            screenshot("$prefix-layout-boxes")
            onNodeWithText("GridView", substring = false).performScrollTo().assertIsDisplayed()
            onNode(SemanticsMatcher("outer vertical page scroll") { node ->
                node.config.contains(SemanticsProperties.VerticalScrollAxisRange) &&
                    node.config.contains(SemanticsActions.ScrollBy) && !node.config.contains(SemanticsActions.ScrollToIndex)
            }).performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, 760f) }
            val gridBounds = (1..6).map { index ->
                onNodeWithText("网格 $index", substring = false).assertIsDisplayed().getUnclippedBoundsInRoot()
            }
            val columns = if (width < 600) 2 else 3
            gridBounds.forEachIndexed { index, bounds ->
                assertTrue(bounds.left.value >= 0 && bounds.right.value <= width, "Grid item ${index + 1} must stay inside the window")
                assertTrue(bounds.top.value >= 0 && bounds.bottom.value <= 760, "Grid item ${index + 1} must be fully visible")
                if (index % columns != 0) {
                    assertEquals(gridBounds[index - 1].top.value, bounds.top.value, .5f, "Grid row must have $columns columns")
                    assertTrue(gridBounds[index - 1].right < bounds.left, "Grid columns must not overlap")
                }
                if (index >= columns) {
                    assertEquals(gridBounds[index - columns].left.value, bounds.left.value, .5f, "Grid columns must align across rows")
                    assertTrue(gridBounds[index - columns].bottom < bounds.top, "Grid rows must not overlap")
                }
            }
            assertNoRendererErrors()
            screenshot("$prefix-layout-grid")
            onNodeWithText("布局与样式", substring = false).performScrollTo()
            onNodeWithText("源码", substring = false).assertIsDisplayed().performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("TypeScript 源码").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("TypeScript 源码").assertTextContains(pack.files.getValue("src/pages/layout.ts").decodeToString())
            onNodeWithText("TypeScript 源码").assert(hasSetTextAction().not())
            screenshot("$prefix-layout-source")
            onNodeWithContentDescription("返回目录").performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "main" }
        }
        try {
            runBlocking { assertTrue(repository.install(Files.readAllBytes(Path.of(System.getProperty("folderspan.showcasePlugin"))))); runtime.initialize(); runtime.send(id, buildJsonObject { put("type", "pageOpen"); put("pageId", "main") }) }
            waitUntil(timeoutMillis = 10000) { tree != null }
            setContent { MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Box(Modifier.size(width.dp, 760.dp).background(MaterialTheme.colorScheme.background).testTag("showcase")) { tree?.let { root -> key(root.navigation?.routes?.lastOrNull()) {
                    PluginUiRenderer(root, pack.files, { event -> scope.launch {
                        runtime.send(id, buildJsonObject {
                            put("type", "uiEvent"); put("pageId", "main"); put("handlerId", event.handlerId); put("nodeKey", event.nodeKey)
                            put("eventName", event.eventName); put("generation", event.generation); put("sequence", event.sequence); put("value", event.value)
                        })
                    } }, viewState = views)
                } } }
            } }
            context()
            onNodeWithText("插件开发示例").assertIsDisplayed(); screenshot("$name-directory")
            verifyLayouts()
            if (layoutOnly) {
                if (width == 3326) {
                    runOnIdle { dark = true }
                    context()
                    verifyLayouts("$name-dark")
                }
                assertTrue(runtime.diagnostics.value[id].orEmpty().isEmpty())
                return@runDesktopComposeUiTest
            }
            onNodeWithText("搜索组件或 API").performTextReplacement("TextField")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("基础组件").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("基础组件").performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "basics" }
            onNodeWithText("输入内容").performTextReplacement("示例输入")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("示例输入").fetchSemanticsNodes().isNotEmpty() }
            screenshot("$name-effect")
            onNodeWithText("源码", substring = false).performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("TypeScript 源码").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("TypeScript 源码").assertIsDisplayed()
            val sourceNode = onNodeWithText("TypeScript 源码")
            sourceNode.assertTextContains(pack.files.getValue("src/pages/basics.ts").decodeToString())
            sourceNode.assert(hasSetTextAction().not())
            screenshot("$name-source")
            onNodeWithContentDescription("返回目录").performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "main" }
            onNodeWithText("搜索组件或 API").performTextClearance()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("图标目录").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("图标目录").performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "icons" }
            fun builtinNodes(root: PluginUiNode): List<PluginUiNode> = root.descendants().filter {
                it.type == "iconButton" && it.text("contentDescription").startsWith("查看 ") && it.text("contentDescription").endsWith(" 用法")
            }
            fun builtins(root: PluginUiNode): Set<String> = builtinNodes(root).map { it.text("icon") }.toSet()
            val iconTree = requireNotNull(tree)
            assertEquals(pluginBuiltinIcons.keys, builtins(iconTree), "The icon directory must cover every host icon")
            assertEquals(pluginBuiltinIcons.size, builtinNodes(iconTree).size)
            pluginBuiltinIcons.forEach { (icon, vector) ->
                assertSame(vector, pluginIcon(icon))
                onNodeWithText(icon, substring = false).assertExists()
                onNodeWithContentDescription("查看 $icon 用法").performScrollTo().assertIsDisplayed()
            }
            screenshot("$name-icons-more")
            assertSame(pluginBuiltinIcons.getValue("extension"), pluginIcon("unknown-showcase-icon"))
            assertTrue(decodePluginIcon(pack.files.getValue("assets/showcase.png")) != null)
            assertEquals("assets/showcase.png", iconTree.descendants().single { it.text("key").endsWith(":kpackaged-icon") }.text("icon"))
            onNodeWithText("${pluginBuiltinIcons.size} 个内置图标").performScrollTo().assertIsDisplayed()
            screenshot("$name-icons")
            onNodeWithText("搜索图标").performScrollTo().performTextReplacement("terminal")
            waitUntil(timeoutMillis = 5000) { tree?.let(::builtins) == setOf("terminal") }
            onNode(hasText("terminal") and hasSetTextAction().not()).assertIsDisplayed()
            onNodeWithContentDescription("查看 terminal 用法").performClick()
            waitUntil(timeoutMillis = 5000) { tree?.descendants()?.any { it.text("label") == "TypeScript 用法" && "Icon('terminal')" in it.text("value") } == true }
            onNodeWithText("TypeScript 用法").assertIsDisplayed().assertTextContains("Icon('terminal');", substring = true)
            onNodeWithText("TypeScript 用法").assert(hasSetTextAction().not())
            screenshot("$name-icons-usage")
            onNodeWithText(AppStrings.ui_close).performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("TypeScript 用法").fetchSemanticsNodes().isEmpty() }
            onNodeWithText("搜索图标").performScrollTo().performTextReplacement("终端")
            waitUntil(timeoutMillis = 5000) {
                tree?.let(::builtins) == setOf("terminal") && tree?.descendants()?.any { it.text("label") == "搜索图标" && it.text("value") == "终端" } == true
            }
            onNodeWithText("terminal", substring = false).assertIsDisplayed()
            onNodeWithText("搜索图标").performTextReplacement("no-such-icon")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("没有匹配的图标").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("没有匹配的图标").assertIsDisplayed()
            assertTrue(builtins(requireNotNull(tree)).isEmpty())
            onNodeWithContentDescription("清空图标搜索").performClick()
            waitUntil(timeoutMillis = 5000) { tree?.let(::builtins) == pluginBuiltinIcons.keys }
            onNodeWithText("${pluginBuiltinIcons.size} 个内置图标").assertIsDisplayed()
            onNodeWithContentDescription("包内自定义图标").performScrollTo().assertIsDisplayed()
            screenshot("$name-icons-assets")
            onNodeWithText("图标目录", substring = false).performScrollTo()
            onNodeWithText("源码", substring = false).assertIsDisplayed().performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("TypeScript 源码").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("TypeScript 源码").assertTextContains(pack.files.getValue("src/pages/icons.ts").decodeToString())
            onNodeWithText("TypeScript 源码").assert(hasSetTextAction().not())
            screenshot("$name-icons-source")
            onNodeWithContentDescription("返回目录").performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "main" }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("表单与输入").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("表单与输入").performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "forms" }
            onNodeWithText("数量").assertIsDisplayed()
            onNodeWithContentDescription("数量滑块").performSemanticsAction(SemanticsActions.SetProgress) { progress -> assertTrue(progress(42f)) }
            waitUntil(timeoutMillis = 5000) {
                tree?.descendants()?.any { it.type == "inputNumber" && it.text("label") == "数量" && it.text("value") == "42" } == true
            }
            onNodeWithText("数量").assertTextContains("42", substring = false)
            screenshot("$name-forms")
            fun openPicker(label: String) {
                onNodeWithText(label, substring = false).performScrollTo().performTouchInput { click() }
                waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("plugin-overlay-surface").fetchSemanticsNodes().isNotEmpty() }
                onAllNodes(isDialog()).assertCountEquals(0)
                onAllNodes(isPopup()).assertCountEquals(0)
                assertNoRendererErrors()
            }
            fun chooseDay(day: String): String {
                val cell = onNode(SemanticsMatcher("calendar day $day") { node ->
                    node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.let {
                        it.startsWith("plugin-calendar-day-") && it.endsWith("-$day")
                    } == true
                })
                val date = cell.fetchSemanticsNode().config[SemanticsProperties.TestTag].removePrefix("plugin-calendar-day-")
                cell.performScrollTo().performTouchInput { click() }
                return date
            }
            fun confirmPicker() {
                onNodeWithText(AppStrings.ui_confirm, substring = false).performTouchInput { click() }
                waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("plugin-overlay-layer").fetchSemanticsNodes().isEmpty() }
            }
            openPicker("日期")
            onNodeWithText(AppStrings.ui_confirm, substring = false).assertIsNotEnabled()
            val date = chooseDay("07")
            screenshot("$name-date-picker")
            confirmPicker()
            waitUntil(timeoutMillis = 5000) { tree?.descendants()?.any { it.type == "datePicker" && it.text("value") == date } == true }
            onNodeWithText("日期", substring = false).assertTextContains(date)
            openPicker("时间")
            val timeInputs = hasSetTextAction() and hasAnyAncestor(hasTestTag("plugin-overlay-surface"))
            onAllNodes(timeInputs)[0].performTextReplacement("13")
            onAllNodes(timeInputs)[1].performTextReplacement("45")
            screenshot("$name-time-picker")
            confirmPicker()
            waitUntil(timeoutMillis = 5000) { tree?.descendants()?.any { it.type == "timePicker" && it.text("value") == "13:45" } == true }
            openPicker("日期范围")
            onNodeWithText(AppStrings.ui_confirm, substring = false).assertIsNotEnabled()
            val startDate = chooseDay("03")
            val endDate = chooseDay("06")
            screenshot("$name-range-picker")
            confirmPicker()
            waitUntil(timeoutMillis = 5000) { tree?.descendants()?.any {
                it.type == "dateRangePicker" && it.properties["value"]?.jsonObject?.let { range ->
                    range["start"]?.jsonPrimitive?.content == startDate && range["end"]?.jsonPrimitive?.content == endDate
                } == true
            } == true }
            onNodeWithText("日期范围", substring = false).assertTextContains("$startDate - $endDate")
            onNodeWithContentDescription("返回目录").performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "main" }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("导航、表格与树").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("导航、表格与树").performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "data" }
            onNodeWithText("编号").performScrollTo().assertIsDisplayed()
            if (width == 360) {
                val horizontal = SemanticsMatcher("scrollable table columns") { node ->
                    node.config.getOrElseNullable(SemanticsProperties.HorizontalScrollAxisRange) { null }?.maxValue()?.let { it > 0f } == true
                }
                onAllNodes(horizontal)[0].performTouchInput { swipeLeft() }
                assertTrue(views.scrolls.values.any { it.value > 0 }, "Narrow table must scroll horizontally")
            }
            onNodeWithText("已选择：无").performScrollTo()
            onNodeWithTag("showcase").performMouseInput { moveTo(bottomRight) }
            mainClock.advanceTimeBy(2000)
            screenshot("$name-table")
            onNodeWithContentDescription("返回目录").performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "main" }
            onNodeWithText("弹层", substring = false).performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "overlays" }
            onNodeWithContentDescription("打开模态框").performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("模态内容").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("模态内容").assertIsDisplayed()
            screenshot("$name-modal")
            onNodeWithText("完成").performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("模态内容").fetchSemanticsNodes().isEmpty() }
            onNodeWithText("模态内容").assertDoesNotExist()
            onNodeWithText("打开抽屉").performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("抽屉内容").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("抽屉内容").assertIsDisplayed()
            screenshot("$name-drawer")
            onNodeWithContentDescription(AppStrings.ui_close).performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("抽屉内容").fetchSemanticsNodes().isEmpty() }
            onNodeWithText("抽屉内容").assertDoesNotExist()
            screenshot("$name-overlays")
            onNodeWithContentDescription("返回目录").performClick()
            waitUntil(timeoutMillis = 5000) { tree?.navigation?.pageId == "main" }
            runOnIdle { dark = true }; context(); screenshot("$name-dark-directory")
            assertTrue(runtime.diagnostics.value[id].orEmpty().isEmpty())
        } finally { collector.cancel(); runBlocking { runtime.close() }; scope.cancel(); storeDirectory.toFile().deleteRecursively() }
    }

    private fun Color.matches(other: Color): Boolean =
        abs(red - other.red) < .01f && abs(green - other.green) < .01f && abs(blue - other.blue) < .01f

    private fun assertColorArea(image: ImageBitmap, color: Color, minimumPixels: Int) {
        val pixels = image.toPixelMap()
        val matchingPixels = (0 until pixels.height).sumOf { y ->
            (0 until pixels.width).count { x -> pixels[x, y].matches(color) }
        }
        assertTrue(matchingPixels >= minimumPixels, "Configured background must occupy a visible area")
    }

    private fun assertStackImageVisible(rendered: ImageBitmap, source: ImageBitmap) {
        val pixels = rendered.toPixelMap()
        val sourcePixels = source.toPixelMap()
        val visibleSamples = listOf(.55f, .65f, .75f, .85f).sumOf { y ->
            listOf(.25f, .375f, .5f, .625f, .75f).count { x ->
                val expected = sourcePixels[(x * source.width).toInt(), (y * source.height).toInt()]
                expected.alpha > .99f && pixels[(x * rendered.width).toInt(), (y * rendered.height).toInt()].matches(expected)
            }
        }
        assertTrue(visibleSamples >= 10, "Stack must render the packaged image below its text overlay")
    }

    private fun PluginUiNode.descendants(): List<PluginUiNode> = listOf(this) + children.flatMap { it.descendants() }
}
