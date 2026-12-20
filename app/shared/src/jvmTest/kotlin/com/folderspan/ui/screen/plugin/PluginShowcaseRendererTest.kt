package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.folderspan.localization.ResolvedAppLanguage
import com.folderspan.plugin.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginShowcaseRendererTest {
    @Test
    fun realGalleryRendersEveryFamilyAndVariantAtNarrowAndWideWindows() {
        verifyGallery(360, false)
        verifyGallery(1000, true)
    }

    @Test
    fun allIconsAndLayoutsRemainVisibleAcrossWindowSizesAndShortWindows() {
        for ((width, height) in
            listOf(720 to 900, 1024 to 768, 1366 to 900, 1600 to 900, 640 to 360)) {
            verifyGallery(width, width >= 1024, height, iconsOnly = true)
        }
    }

    private fun verifyGallery(
        width: Int,
        dark: Boolean,
        height: Int = 760,
        iconsOnly: Boolean = false,
    ) =
        runShowcaseUiTest(width = width, height = height) {
            val id = "org.folderspan.sdk-showcase"
            val directory = Files.createTempDirectory("folderspan-material-gallery")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val store = PluginTestBlobStore()
            lateinit var runtime: PluginRuntimeManager
            val repository =
                PluginRepository(
                    store,
                    { true },
                    { runtime.stop(it) },
                )
            runtime = PluginRuntimeManager(
                repository, scope, { _, _, _ -> JsonNull }, {},
                engineFactory = { ShowcaseTestEngine(createPluginEngine()) },
                language = MutableStateFlow(ResolvedAppLanguage.SimplifiedChinese),
            )
            val packPath = Path.of(System.getProperty("folderspan.showcasePlugin"))
            val bytes = Files.readAllBytes(packPath)
            val pack = runBlocking { PluginPackage.read(bytes) }
            var current by mutableStateOf<PluginUiNode?>(null)
            val view = PluginViewState()
            val collector = scope.launch { runtime.trees.collect { current = it[id]?.get("main") } }
            fun nodes(node: PluginUiNode): List<PluginUiNode> =
                listOf(node) + (node.children + node.slots.values).flatMap(::nodes)
            fun slotText(node: PluginUiNode, slot: String) =
                node.slots[slot]?.properties?.get("text")?.jsonPrimitive?.contentOrNull
            var sequence = 0L
            fun event(node: PluginUiNode, name: String = "onClick", value: JsonElement = JsonNull) =
                runBlocking {
                    val tree = requireNotNull(current)
                    sequence = maxOf(sequence, tree.eventSequence, view.sequence) + 1
                    runtime.send(
                        id,
                        buildJsonObject {
                            put("type", "uiEvent")
                            put("pageId", "main")
                            put("handlerId", node.properties.getValue(name))
                            put("nodeKey", node.properties.getValue("key"))
                            put("eventName", name)
                            put("value", value)
                            put("generation", tree.generation)
                            put("sequence", sequence)
                        },
                    )
                }
            fun click(label: String) {
                val before = requireNotNull(current).renderSequence
                event(
                    nodes(requireNotNull(current)).first {
                        "onClick" in it.properties &&
                            (slotText(it, "content") == label ||
                                slotText(it, "headlineContent") == label)
                    }
                )
                try {
                    waitUntil(timeoutMillis = 8000) {
                        current?.renderSequence?.let { it > before } == true
                    }
                } catch (failure: Throwable) {
                    error(
                        "Gallery $label failed: ${runtime.diagnostics.value[id]}; ${runtime.logs.value[id]?.takeLast(3)}"
                    )
                }
            }
            try {
                runBlocking {
                    assertTrue(repository.install(bytes))
                    runtime.initialize()
                    runtime.send(
                        id,
                        buildJsonObject {
                            put("type", "pageOpen")
                            put("pageId", "main")
                        },
                    )
                }
                try {
                    waitUntil(timeoutMillis = 10000) { current != null }
                } catch (failure: Throwable) {
                    error(
                        "Gallery startup failed: ${runtime.diagnostics.value[id]}; ${runtime.logs.value[id]?.takeLast(3)}"
                    )
                }
                val beforeContext = requireNotNull(current).renderSequence
                runBlocking {
                    runtime.send(
                        id,
                        buildJsonObject {
                            put("type", "pageContext")
                            put("pageId", "main")
                            put(
                                "context",
                                buildJsonObject {
                                    put("width", width)
                                    put("height", height)
                                    put("dark", dark)
                                    put("language", "zh-CN")
                                    put("restored", false)
                                },
                            )
                        },
                    )
                }
                waitUntil(timeoutMillis = 8000) {
                    current?.renderSequence?.let { it > beforeContext } == true
                }
                setContent {
                    MaterialTheme(
                        colorScheme = if (dark) darkColorScheme() else lightColorScheme()
                    ) {
                        Box(Modifier.size(width.dp, height.dp).testTag("gallery")) {
                            current?.let { tree ->
                                key(tree.navigation?.routes?.lastOrNull()) {
                                    PluginUiRenderer(
                                        tree,
                                        pack.files,
                                        { output ->
                                            scope.launch {
                                                runtime.send(
                                                    id,
                                                    buildJsonObject {
                                                        put("type", "uiEvent")
                                                        put("pageId", "main")
                                                        put("handlerId", output.handlerId)
                                                        put("nodeKey", output.nodeKey)
                                                        put("eventName", output.eventName)
                                                        put("value", output.value)
                                                        put("generation", output.generation)
                                                        put("sequence", output.sequence)
                                                    },
                                                )
                                            }
                                        },
                                        viewState = view,
                                    )
                                }
                            }
                        }
                    }
                }
                click("图标图库")
                waitUntil(timeoutMillis = 8000) { current?.navigation?.pageId == "icon-gallery" }
                waitForIdle()
                val grid = nodes(requireNotNull(current)).single { it.type == "LazyVerticalGrid" }
                val iconNames =
                    grid.properties.getValue("iconNames").jsonArray.map { it.jsonPrimitive.content }
                assertEquals(
                    pluginSymbolCodepoints.keys,
                    iconNames.filter { pluginIconAssetPath(it) == null }.toSet(),
                )
                val assetNames =
                    pack.files.keys
                        .filter {
                            it.startsWith("assets/") &&
                                it.substringAfterLast('.').lowercase() in
                                    setOf("png", "jpg", "jpeg", "webp")
                        }
                        .toSet()
                assertEquals(
                    assetNames,
                    iconNames.filter { pluginIconAssetPath(it) != null }.toSet(),
                )
                assertEquals(pluginSymbolCodepoints.size + assetNames.size, iconNames.size)
                assertEquals(maxOf(1, (width - 32) / 176), grid.integer("columns"))
                // Full catalog equality is checked above; representative positions exercise native
                // virtualization.
                val indices =
                    (listOf(0, iconNames.size / 2, iconNames.lastIndex) +
                            listOf("account_circle", "bluetooth", "rocket_launch", "star", "wifi")
                                .map(iconNames::indexOf))
                        .distinct()
                for (index in indices) {
                    val name = iconNames[index]
                    val description = "$name:outlined:false"
                    onAllNodes(hasScrollToIndexAction()).get(0).performScrollToIndex(index)
                    waitForIdle()
                    for (style in
                        if (name.startsWith("assets/")) listOf("outlined")
                        else listOf("outlined", "rounded", "sharp")) {
                        for (filled in
                            if (name.startsWith("assets/")) listOf(false)
                            else listOf(false, true)) {
                            onNodeWithContentDescription("$name:$style:$filled").assertIsDisplayed()
                        }
                    }
                    onNodeWithText(name).assertIsDisplayed()
                    val iconBounds =
                        onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot
                    val pageBounds = onNodeWithTag("gallery").fetchSemanticsNode().boundsInRoot
                    assertTrue(
                        iconBounds.left >= pageBounds.left && iconBounds.right <= pageBounds.right,
                        name,
                    )
                    assertTrue(
                        iconBounds.top >= pageBounds.top && iconBounds.bottom <= pageBounds.bottom,
                        name,
                    )
                }
                assertTrue(
                    runtime.diagnostics.value[id].orEmpty().isEmpty(),
                    runtime.diagnostics.value[id].toString(),
                )
                onAllNodes(hasScrollToIndexAction()).get(0).performScrollToIndex(0)
                waitForIdle()
                onAllNodes(hasScrollToIndexAction())
                    .get(0)
                    .performScrollToIndex(iconNames.indexOf("rocket_launch"))
                onNodeWithContentDescription("rocket_launch:rounded:true").performClick()
                waitUntil(timeoutMillis = 8000) {
                    nodes(requireNotNull(current)).any { slotText(it, "label") == "Icon 示例代码" }
                }
                waitForIdle()
                onNodeWithText("收起代码").assertIsDisplayed()
                val closeBounds = onNodeWithText("收起代码").fetchSemanticsNode().boundsInRoot
                val rootBounds = onNodeWithTag("gallery").fetchSemanticsNode().boundsInRoot
                assertTrue(
                    closeBounds.left >= rootBounds.left &&
                        closeBounds.right <= rootBounds.right &&
                        closeBounds.top >= rootBounds.top &&
                        closeBounds.bottom <= rootBounds.bottom
                )
                onNodeWithText("收起代码").performClick()
                waitUntil(timeoutMillis = 8000) {
                    nodes(requireNotNull(current)).none { slotText(it, "label") == "Icon 示例代码" }
                }
                waitForIdle()
                val iconOutput = Path.of("build/reports/material3-gallery")
                Files.createDirectories(iconOutput)
                Files.write(
                    iconOutput.resolve("icons-$width-$height-${if (dark) "dark" else "light"}.png"),
                    com.folderspan.image
                        .encodeImage(
                            onNodeWithTag("gallery").captureToImage(),
                            com.folderspan.image.ImageFormat.Png,
                        )
                        .getOrThrow()
                        .bytes,
                )
                event(
                    nodes(requireNotNull(current)).first {
                        it.slots["content"]?.properties?.get("contentDescription") ==
                            JsonPrimitive("返回目录")
                    }
                )
                waitUntil(timeoutMillis = 8000) { current?.navigation?.pageId == "main" }
                click("布局")
                waitUntil(timeoutMillis = 8000) { current?.navigation?.pageId == "layout-gallery" }
                waitForIdle()
                val layoutList = requireNotNull(current).slots.getValue("content")
                val layoutNames =
                    pluginMaterial3Components.filterValues { it.family == "layout" }.keys
                assertEquals(10, layoutNames.size)
                for (name in layoutNames) {
                    val index =
                        layoutList.children.indexOfFirst { child ->
                            child.children.firstOrNull()?.properties?.get("text") ==
                                JsonPrimitive(name)
                        }
                    assertTrue(index >= 0, name)
                    assertTrue(nodes(layoutList.children[index]).any { it.type == name }, name)
                    onNodeWithTag("layout-gallery").performScrollToIndex(index)
                    waitForIdle()
                    onNodeWithText(name).assertIsDisplayed()
                    if (name.startsWith("Lazy")) {
                        onNodeWithTag("layout:$name").performScrollToIndex(23)
                        val prefix =
                            when (name) {
                                "LazyColumn" -> "纵向"
                                "LazyRow" -> "横向"
                                else -> "网格"
                            }
                        onNode(hasText("$prefix 24") and hasAnyAncestor(hasTestTag("layout:$name")))
                            .performScrollTo()
                            .assertIsDisplayed()
                    }
                }
                assertTrue(
                    runtime.diagnostics.value[id].orEmpty().isEmpty(),
                    runtime.diagnostics.value[id].toString(),
                )
                onNodeWithTag("layout-gallery").performScrollToIndex(1)
                waitForIdle()
                Files.write(
                    iconOutput.resolve(
                        "layouts-$width-$height-${if (dark) "dark" else "light"}.png"
                    ),
                    com.folderspan.image
                        .encodeImage(
                            onNodeWithTag("gallery").captureToImage(),
                            com.folderspan.image.ImageFormat.Png,
                        )
                        .getOrThrow()
                        .bytes,
                )
                event(
                    nodes(requireNotNull(current)).first {
                        it.slots["content"]?.properties?.get("contentDescription") ==
                            JsonPrimitive("返回目录")
                    }
                )
                waitUntil(timeoutMillis = 8000) { current?.navigation?.pageId == "main" }
                val families =
                    pluginMaterial3Components
                        .filterValues { it.family !in setOf("layout", "primitive") }
                        .entries
                        .groupBy { it.value.family }
                assertEquals(36, families.size)
                for ((family, entries) in if (iconsOnly) emptyMap() else families) {
                    click(family)
                    waitUntil(timeoutMillis = 8000) { current?.navigation?.pageId == "material3" }
                    waitForIdle()
                    fun galleryList() = requireNotNull(current).slots.getValue("content")
                    val list = galleryList()
                    assertEquals("LazyColumn", list.type)
                    val itemCount = list.properties["itemCount"]?.jsonPrimitive?.int
                    val displayed = mutableSetOf<String>()
                    for (index in 0 until (itemCount ?: list.children.size)) {
                        onAllNodes(hasScrollToIndexAction()).get(0).performScrollToIndex(index)
                        waitForIdle()
                        if (itemCount != null) waitUntil(timeoutMillis = 8000) {
                            val window = galleryList()
                            val first = window.properties.getValue("firstItemIndex").jsonPrimitive.int
                            index - first in window.children.indices
                        }
                        val window = nodes(requireNotNull(current))
                        assertTrue(window.size <= 2000)
                        window.mapNotNullTo(displayed) { it.properties["text"]?.jsonPrimitive?.content }
                        assertTrue(window.none { node -> node.type == "TextButton" &&
                            entries.any { entry -> slotText(node, "content") == entry.key }
                        }, "Variants must be visible without selector buttons")
                    }
                    for (entry in entries) {
                        println("MATERIAL3_VARIANT $width $family/${entry.key}")
                        assertTrue(entry.key in displayed, entry.key)
                        assertTrue(
                            runtime.diagnostics.value[id].orEmpty().isEmpty(),
                            "$family/${entry.key}: ${runtime.diagnostics.value[id]}",
                        )
                    }
                    if (family == "Search") {
                        onAllNodesWithText("展开").onLast().assertIsDisplayed().performClick()
                        try {
                            waitUntilAtLeastOneExists(hasText("搜索建议"), timeoutMillis = 8000)
                        } catch (failure: ComposeTimeoutException) {
                            throw AssertionError("$width/$height: ${runtime.diagnostics.value[id]}; ${runtime.logs.value[id]?.takeLast(3)}\n${onRoot().printToString()}", failure)
                        }
                        onNodeWithText("收起").assertIsDisplayed()
                    }
                    if (family in setOf("Buttons", "Icon buttons", "Split buttons", "Search")) {
                        val image = onNodeWithTag("gallery").captureToImage()
                        val output = Path.of("build/reports/material3-gallery")
                        Files.createDirectories(output)
                        Files.write(
                            output.resolve(
                                "${family.replace(' ', '-') }-$width-${if (dark) "dark" else "light"}.png"
                            ),
                            com.folderspan.image
                                .encodeImage(image, com.folderspan.image.ImageFormat.Png)
                                .getOrThrow()
                                .bytes,
                        )
                    }
                    if (family == "Search") {
                        onNodeWithText("收起").performClick()
                        waitUntilDoesNotExist(hasText("搜索建议"), timeoutMillis = 8000)
                        assertEquals("material3", current?.navigation?.pageId)
                    }
                    val back =
                        nodes(requireNotNull(current)).first {
                            it.slots["content"]?.properties?.get("contentDescription") ==
                                JsonPrimitive("返回目录")
                        }
                    val beforeBack = requireNotNull(current)
                    event(back)
                    try {
                        waitUntil(timeoutMillis = 8000) { current?.navigation?.pageId == "main" }
                    } catch (failure: Throwable) {
                        val observed = current
                        val currentBack = observed?.let(::nodes)?.firstOrNull {
                            it.properties["key"] == back.properties["key"]
                        }
                        throw AssertionError(
                            "Gallery back $width/$height $family failed: " +
                                "navigation=${observed?.navigation}; " +
                                "render=${beforeBack.renderSequence}->${observed?.renderSequence}; " +
                                "event=$sequence view=${view.sequence} ack=${observed?.eventSequence}; " +
                                "generation=${beforeBack.generation}->${observed?.generation}; " +
                                "backKey=${back.properties["key"]} handler=${back.properties["onClick"]} " +
                                "currentHandler=${currentBack?.properties?.get("onClick")}; " +
                                "diagnostics=${runtime.diagnostics.value[id]}; " +
                                "logs=${runtime.logs.value[id]?.takeLast(6)}",
                            failure,
                        )
                    }
                }
                val image = onNodeWithTag("gallery").captureToImage()
                val output = Path.of("build/reports/material3-gallery")
                Files.createDirectories(output)
                Files.write(
                    output.resolve("directory-$width-${if (dark) "dark" else "light"}.png"),
                    com.folderspan.image
                        .encodeImage(image, com.folderspan.image.ImageFormat.Png)
                        .getOrThrow()
                        .bytes,
                )
            } finally {
                collector.cancel()
                runBlocking { runtime.close() }
                scope.cancel()
                directory.toFile().deleteRecursively()
            }
        }
}
