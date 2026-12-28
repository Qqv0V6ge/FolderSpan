package com.folderspan.ui.screen.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.PRO_AVAILABLE
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.*
import com.folderspan.pluginToolboxEntries
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.MutableAppNavigator
import com.folderspan.ui.screen.device.DeviceMessagesScreen
import com.folderspan.ui.screen.file.filter.FileFilterScreen
import com.folderspan.ui.screen.file.share.FileShareManageScreen
import com.folderspan.ui.screen.plugin.PluginManageScreen
import com.folderspan.PluginWindowTarget
import com.folderspan.ui.screen.plugin.PluginWindowLaunchDispatcher
import com.folderspan.ui.screen.plugin.PluginTestBlobStore
import com.folderspan.ui.screen.plugin.pluginFallbackIcon
import com.folderspan.ui.screen.plugin.signedUiTestFiles
import com.folderspan.ui.theme.FolderSpanTheme
import com.folderspan.ui.theme.getDefaultColorScheme
import com.folderspan.utils.SettingsUtils
import io.github.skeptick.libres.LibresSettings
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

@OptIn(ExperimentalTestApi::class)
class ToolboxScreenTest {
    @Test
    fun toolboxInheritsCustomPluginIconAndHonorsPageOverrides() {
        val directory = Files.createTempDirectory("folderspan-toolbox-icons")
        try {
            runComposeUiTest {
                fun png(color: Color): ByteArray {
                    val image = ImageBitmap(8, 8)
                    Canvas(image).drawRect(0f, 0f, 8f, 8f, Paint().apply { this.color = color })
                    return encodeImage(image, ImageFormat.Png).getOrThrow().bytes
                }
                val manifest =
                    PluginManifest(
                        1,
                        "org.example.icons",
                        "Icons",
                        "1.0.0",
                        1,
                        "main.js",
                        icon = "assets/plugin.png",
                        contributes =
                            PluginContributions(
                                toolboxPages =
                                    listOf(
                                        PluginPage("main", "Inherited icon"),
                                        PluginPage(
                                            "custom",
                                            "Page custom icon",
                                            icon = "assets/page.png",
                                        ),
                                        PluginPage(
                                            "builtin",
                                            "Page builtin icon",
                                            icon = "star",
                                        ),
                                    )
                            ), licensing = PluginLicensing("standalone"),
                        buildSdkVersion = "0.1.0",
                    )
                val store = PluginTestBlobStore()
                val reads = AtomicInteger()
                val countedStore = object : PluginBlobStore by store {
                    override suspend fun get(path: String): ByteArray? {
                        reads.incrementAndGet()
                        return store.get(path)
                    }
                }
                val repository = PluginRepository(countedStore, { true }, {})
                val output = ByteArrayOutputStream()
                ZipOutputStream(output).use { zip ->
                    for ((name, bytes) in
                        signedUiTestFiles(mapOf(
                            "manifest.json" to Json.encodeToString(manifest).encodeToByteArray(),
                            "main.js" to "export function main() {}".encodeToByteArray(),
                            "assets/plugin.png" to png(Color.Red),
                            "assets/page.png" to png(Color.Blue),
                        ))) {
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                }
                runBlocking {
                    assertTrue(repository.install(output.toByteArray()))
                }
                reads.set(0)
                val navigator = MutableAppNavigator(AppRoute.Home)
                setContent {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        MaterialTheme {
                            val entries =
                                pluginToolboxEntries(
                                    repository.plugins.value.values.toList(),
                                    true,
                                )
                            assertEquals(
                                pluginFallbackIcon(),
                                entries.single { it.id.endsWith("/builtin") }.icon,
                            )
                            ToolboxContent(
                                entries.map { entry ->
                                    entry.copy(
                                        iconContent =
                                            entry.iconContent?.let { content ->
                                                { modifier: Modifier ->
                                                    content(modifier.testTag(entry.id))
                                                }
                                            }
                                    )
                                }
                            )
                        }
                    }
                }
                for ((page, title, color) in
                    listOf(
                        Triple("main", "Inherited icon", Color.Red),
                        Triple("custom", "Page custom icon", Color.Blue),
                    )) {
                    onNodeWithText(title).performScrollTo().assertIsDisplayed()
                    waitUntil(timeoutMillis = 5000) {
                        val pixels =
                            onNodeWithTag("plugin:${manifest.id}/$page", useUnmergedTree = true)
                                .captureToImage()
                                .toPixelMap()
                        pixels[pixels.width / 2, pixels.height / 2] == color
                    }
                }
                assertEquals(0, reads.get(), "Displaying installed icons must use the verified image snapshot")
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun pluginPagesDisappearWhenDisabledOrUnavailableAndOpenStandalone() =
        runComposeUiTest {
            val navigator = MutableAppNavigator(AppRoute.Home)
            val manifest =
                PluginManifest(
                    1,
                    "org.example.ui",
                    "UI",
                    "1.0.0",
                    1,
                    "main.js",
                    contributes =
                        PluginContributions(
                            toolboxPages =
                                listOf(
                                    PluginPage("main", "Example page"),
                                    PluginPage(
                                        "details",
                                        "Hidden details",
                                        showInToolbox = false,
                                    ),
                                )
                        ), licensing = PluginLicensing("standalone"),
                    buildSdkVersion = "0.1.0",
                )
            var installed by mutableStateOf(listOf(InstalledPlugin(manifest)))
            var available by mutableStateOf(true)
            setContent {
                CompositionLocalProvider(LocalAppNavigator provides navigator) {
                    MaterialTheme { ToolboxContent(pluginToolboxEntries(installed, available)) }
                }
            }
            onNodeWithText(AppStrings.plugin_title).assertIsDisplayed()
            onNodeWithText("Hidden details").assertDoesNotExist()
            val launches = mutableListOf<PluginWindowTarget>()
            val previous = PluginWindowLaunchDispatcher.openOverride
            PluginWindowLaunchDispatcher.openOverride = { launches.add(it) }
            try {
                repeat(2) { onNodeWithText("Example page").performScrollTo().performClick() }
                runOnIdle {
                    assertEquals(List(2) { PluginWindowTarget(manifest.id, "main") }, launches)
                    assertEquals(listOf(AppRoute.Home), navigator.routes)
                }
            } finally {
                PluginWindowLaunchDispatcher.openOverride = previous
            }
            runOnIdle { available = false }
            onNodeWithText("Example page").assertDoesNotExist()
            runOnIdle {
                available = true
                installed = listOf(InstalledPlugin(manifest, enabled = false))
            }
            onNodeWithText("Example page").assertDoesNotExist()
        }

    @Test
    fun compactToolboxDistributesFourColumnsAndKeepsTheLastRowAligned() =
        runDesktopComposeUiTest(width = 393, height = 800) {
            val navigator = MutableAppNavigator(AppRoute.Home)
            setContent {
                CompositionLocalProvider(LocalAppNavigator provides navigator) {
                    MaterialTheme { ToolboxContent() }
                }
            }
            val first = onNodeWithText(AppStrings.transfer_assistant).getUnclippedBoundsInRoot()
            val list = onNode(hasScrollAction()).getUnclippedBoundsInRoot()
            assertEquals(list.top, first.top)
            val fourth = onNodeWithText(
                if (PRO_AVAILABLE) AppStrings.ui_share_management else AppStrings.ui_network_management
            ).getUnclippedBoundsInRoot()
            val fifth = onNodeWithText(
                if (PRO_AVAILABLE) AppStrings.ui_network_management else AppStrings.ui_synchronization_management
            ).getUnclippedBoundsInRoot()
            assertEquals(first.top, fourth.top)
            assertTrue((fourth.left + fourth.right) / 2 > 330.dp)
            assertTrue(fifth.top > first.top)
            assertTrue(kotlin.math.abs(((first.left + first.right - fifth.left - fifth.right) / 2).value) <= 1f)
        }

    @Test
    fun toolboxOpensFileFiltersAndShares() = runComposeUiTest {
        SettingsUtils.init(createInMemorySettings())
        SettingsUtils.setWelcomeAgreementAccepted(true)
        val navigator = MutableAppNavigator(AppRoute.Home)
        setContent {
            CompositionLocalProvider(LocalAppNavigator provides navigator) {
                MaterialTheme { ToolboxContent() }
            }
        }

        onNodeWithText(AppStrings.transfer_assistant).assertIsDisplayed().performClick()
        val assistant = assertIs<AppRoute.Payload>(navigator.currentRoute)
        assertIs<DeviceMessagesScreen>(AppRoutePayloadStore.resolve(assistant))
        navigator.pop()
        onNodeWithText(AppStrings.ui_device_management).assertIsDisplayed()
        additionalDeviceTool(navigator)?.let { tool ->
            onNodeWithText(tool.title).performScrollTo().performClick()
            val roomRoute = assertIs<AppRoute.Payload>(navigator.currentRoute)
            assertTrue(AppRoutePayloadStore.resolve(roomRoute)?.requiresSoftwareConsent == true)
            navigator.pop()
        }
        onNodeWithText(AppStrings.ui_filter_type).performScrollTo().performClick()
        val filterRoute = assertIs<AppRoute.Payload>(navigator.currentRoute)
        assertIs<FileFilterScreen>(AppRoutePayloadStore.resolve(filterRoute))

        navigator.pop()
        onNodeWithText(AppStrings.ui_share_management).performScrollTo().performClick()
        val shareRoute = assertIs<AppRoute.Payload>(navigator.currentRoute)
        assertIs<FileShareManageScreen>(AppRoutePayloadStore.resolve(shareRoute))
        navigator.pop()
    }

    @Test
    fun toolboxSeparatesSystemAndPluginSectionsSupportsSearchAndScalesWithManyPlugins() {
        val previousLanguage = LibresSettings.languageCode
        try {
            LibresSettings.languageCode = "zhHans"
            val outputDir = Path.of("build/reports/toolbox-redesign").also(Files::createDirectories)
            val manyPlugins = listOf(
                InstalledPlugin(
                    PluginManifest(
                        1, "org.example.archive", "归档批处理助手", "1.2.0", 1, "main.js",
                        icon = "folder_zip",
                        contributes = PluginContributions(
                            toolboxPages = listOf(
                                PluginPage("rename", "批量重命名", icon = "drive_file_rename_outline"),
                                PluginPage("verify", "压缩包校验", icon = "verified"),
                            )
                        ),
                        licensing = PluginLicensing("standalone"),
                        buildSdkVersion = "0.1.0",
                    )
                ),
                InstalledPlugin(
                    PluginManifest(
                        1, "org.example.media", "媒体工坊", "2.0.1", 1, "main.js",
                        contributes = PluginContributions(
                            toolboxPages = listOf(
                                PluginPage("convert", "图片格式转换", icon = "image"),
                                PluginPage("exif", "EXIF 信息清理", icon = "photo_camera"),
                            )
                        ),
                        licensing = PluginLicensing("standalone"),
                        buildSdkVersion = "0.1.0",
                    )
                ),
                InstalledPlugin(
                    PluginManifest(
                        1, "org.example.docs", "文档整理箱", "1.0.4", 1, "main.js",
                        contributes = PluginContributions(
                            toolboxPages = listOf(
                                PluginPage("markdown", "Markdown 导出", icon = "description"),
                                PluginPage("dedup", "重复文件扫描", icon = "find_replace"),
                            )
                        ),
                        licensing = PluginLicensing("standalone"),
                        buildSdkVersion = "0.1.0",
                    )
                ),
                InstalledPlugin(
                    PluginManifest(
                        1, "org.example.hash", "哈希计算器", "1.1.0", 1, "main.js",
                        contributes = PluginContributions(
                            toolboxPages = listOf(
                                PluginPage("main", "哈希计算器", icon = "tag"),
                                PluginPage("compare", "目录快照比对", icon = "compare_arrows"),
                            )
                        ),
                        licensing = PluginLicensing("standalone"),
                        buildSdkVersion = "0.1.0",
                    )
                ),
            )

            runDesktopComposeUiTest(width = 460, height = 640) {
                val navigator = MutableAppNavigator(AppRoute.Home)
                var installed by mutableStateOf(emptyList<InstalledPlugin>())
                var marketplaceClicks = 0
                val scheme = getDefaultColorScheme(true)
                setContent {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        FolderSpanTheme(darkTheme = true, dynamicColor = false, overrideColorScheme = scheme) {
                            Box(Modifier.size(460.dp, 640.dp).background(scheme.surface).testTag("toolbox-root")) {
                                ToolboxContent(
                                    pluginEntries = pluginToolboxEntries(installed, true, "zh-Hans"),
                                    onMarketplace = { marketplaceClicks++ },
                                )
                            }
                        }
                    }
                }
                onNodeWithText(AppStrings.ui_device_management).assertIsDisplayed()
                onNodeWithTag("toolbox-filter-button").assertDoesNotExist()
                onNodeWithText(AppStrings.plugin_empty_title).performScrollTo().assertIsDisplayed()
                onNodeWithTag("plugin-empty-marketplace-cta").performScrollTo().assertIsDisplayed().performClick()
                runOnIdle { assertEquals(1, marketplaceClicks) }
                Files.write(
                    outputDir.resolve("empty-plugins-compact-dark.png"),
                    encodeImage(onNodeWithTag("toolbox-root").captureToImage(), ImageFormat.Png).getOrThrow().bytes,
                )
                onNodeWithTag("toolbox-open-plugins").performClick()
                assertIs<PluginManageScreen>(AppRoutePayloadStore.resolve(assertIs<AppRoute.Payload>(navigator.currentRoute)))
                runOnIdle { navigator.pop(); installed = manyPlugins }

                onNodeWithText(AppStrings.toolbox_plugins_section).assertIsDisplayed()
                onNodeWithText("8").assertIsDisplayed()
                onNodeWithTag("toolbox-open-marketplace").assertIsDisplayed().performClick()
                runOnIdle { assertEquals(2, marketplaceClicks) }
                onNodeWithTag("toolbox-filter-button").assertIsDisplayed()
                Files.write(
                    outputDir.resolve("many-plugins-compact-dark.png"),
                    encodeImage(onNodeWithTag("toolbox-root").captureToImage(), ImageFormat.Png).getOrThrow().bytes,
                )

                onNodeWithTag("toolbox-filter-button").performClick()
                onNodeWithText(AppStrings.toolbox_plugin_search_placeholder).assertIsDisplayed().performTextInput("媒体工坊")
                Files.write(
                    outputDir.resolve("toolbox-filter-sheet-dark.png"),
                    encodeImage(onNodeWithTag("toolbox-filter-sheet").captureToImage(), ImageFormat.Png).getOrThrow().bytes,
                )
                onNodeWithText(AppStrings.ui_application).assertIsDisplayed().performClick()
                onNodeWithText("2/8").assertIsDisplayed()
                onNodeWithText("图片格式转换").assertIsDisplayed()
                onNodeWithText("EXIF 信息清理").assertIsDisplayed()
                onNodeWithText("批量重命名").assertDoesNotExist()

                onNodeWithTag("toolbox-filter-button").performClick()
                onNode(androidx.compose.ui.test.hasSetTextAction()).performScrollTo().performTextReplacement("不存在的插件名称")
                onNodeWithText(AppStrings.ui_application).assertIsDisplayed().performClick()
                onNodeWithText(AppStrings.toolbox_plugin_search_empty).assertIsDisplayed()
                onNodeWithText(AppStrings.ui_reset).performClick()
                onNodeWithText("8").assertIsDisplayed()
                onNodeWithText("批量重命名").performScrollTo().assertIsDisplayed()
            }

            for (dark in listOf(true, false)) runDesktopComposeUiTest(width = 1280, height = 800) {
                val navigator = MutableAppNavigator(AppRoute.Home)
                val scheme = getDefaultColorScheme(dark)
                setContent {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        FolderSpanTheme(darkTheme = dark, dynamicColor = false, overrideColorScheme = scheme) {
                            Box(Modifier.size(1280.dp, 800.dp).background(scheme.surface).testTag("toolbox-desktop-root")) {
                                ToolboxContent(
                                    pluginEntries = pluginToolboxEntries(manyPlugins, true, "zh-Hans"),
                                    onMarketplace = {},
                                )
                            }
                        }
                    }
                }
                onNodeWithText(AppStrings.toolbox_plugins_section).assertIsDisplayed()
                onNodeWithTag("toolbox-filter-button").assertIsDisplayed()
                Files.write(
                    outputDir.resolve("many-plugins-desktop-${if (dark) "dark" else "light"}.png"),
                    encodeImage(onNodeWithTag("toolbox-desktop-root").captureToImage(), ImageFormat.Png).getOrThrow().bytes,
                )
            }
        } finally {
            LibresSettings.languageCode = previousLanguage
        }
    }
}
