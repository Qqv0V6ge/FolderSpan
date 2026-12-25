package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import com.folderspan.sync.rules.*
import com.folderspan.ui.state.main.SyncEndpoint
import com.folderspan.ui.state.main.SyncEndpointType
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.state.main.SyncMode
import com.folderspan.ui.theme.FolderSpanTheme
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import strings.AppStrings
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class SyncRuleFileTest : ChineseLocalizationTest() {
    private val rule = SyncRule(
        "照片备份", source = "\$photos", targets = listOf("\$backup/\$deviceName/Photos"),
        mode = SyncMode.Mirror, filterRaw = "*.tmp",
    )

    @Test
    fun localExportRoundTripsWithoutOverwritingAndRejectsGrowthAfterSelection() = runBlocking {
        val directory = Files.createTempDirectory("sync-rule-文件")
        try {
            val data = SyncRulePackage.encode(rule)
            val first = saveRuleFile(directory.toString(), data)
            val second = saveRuleFile(directory.toString(), data)
            assertNotEquals(first, second)
            assertEquals(2, directory.toFile().listFiles()!!.size)
            val file = FileUtils.getFile(FileAccessPermission.Allowed, first).getOrThrow()
            assertEquals(rule, readRuleFile(file))
            Files.write(Path.of(first), ByteArray(SyncRulePackage.MAX_BYTES + 1))
            val failure = assertFailsWith<SyncRulePackageException> { readRuleFile(file) }
            assertEquals(SyncRulePackageError.TooLarge, failure.error)
            assertContentEquals(data, Files.readAllBytes(Path.of(second)))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun folderGroupsKeepActionsReachableAndReflectEachEdit() {
        val evidence = System.getenv("FOLDERSPAN_RULE_SCREENSHOTS")?.let { Files.createDirectories(Path.of(it)) }
        fun local(path: String) = RuleLocation(SyncEndpointType.Local, "", path)
        val endpoint = SyncEndpoint(SyncEndpointType.Local, "", AppStrings.sync_rule_ui_local)
        for (size in listOf(
            Size(360f, 800f), Size(640f, 360f), Size(720f, 900f), Size(1024f, 768f),
            Size(1366f, 900f), Size(1600f, 900f), Size(2560f, 1080f),
        )) runSkikoComposeUiTest(size = size) {
            var groups by mutableStateOf(listOf(SyncFolderGroup(listOf(SyncFolderSource(local("/home/相册"), "")),
                listOf(local("/mnt/家庭备份")))))
            setContent {
                FolderSpanTheme(darkTheme = size.width == 1366f, dynamicColor = false) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            SyncFolderGroupEditor(groups, listOf(endpoint), { groups = it }) { pick ->
                                val path = when {
                                    pick.group == 0 && pick.source -> "/home/录像"
                                    pick.group == 0 -> "/mnt/移动硬盘"
                                    pick.source -> "/home/票据"
                                    else -> "/mnt/财务归档"
                                }
                                groups = pick.applyTo(groups, local(path))
                            }
                        }
                    }
                }
            }
            onNodeWithTag("sync-source-add-0").performScrollTo().performClick()
            onNodeWithTag("sync-target-add-0").performScrollTo().performClick()
            onNodeWithTag("sync-output-0-1").performScrollTo().performTextReplacement("旅行/视频")
            onNodeWithText("/mnt/移动硬盘/旅行/视频", substring = true).assertExists()
            onNodeWithTag("sync-group-add").performScrollTo().performClick()
            onNodeWithTag("sync-source-add-1").performScrollTo().performClick()
            onNodeWithTag("sync-target-add-1").performScrollTo().performClick()
            onNodeWithText("/mnt/财务归档/相册", substring = true).assertDoesNotExist()
            onNodeWithText(AppStrings.sync_groups_total.format(arg0 = "2", arg1 = "5")).performScrollTo().assertIsDisplayed()
            if (evidence != null) {
                Files.write(evidence.resolve("folder-groups-" + size.width.toInt() + ".png"),
                    Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes)
            }
            onNodeWithTag("sync-group-remove-1").performScrollTo().performClick()
            onNodeWithTag("sync-target-0-1-remove").performScrollTo().performClick()
            onNodeWithTag("sync-source-0-0-remove").performScrollTo().performClick()
            runOnIdle {
                assertEquals("旅行/视频", groups.single().sources.single().subdirectory)
                assertEquals("/mnt/家庭备份", groups.single().targets.single().path)
            }
        }
    }

    @Test
    fun groupedImportEditsOutputFoldersWithoutRewritingThePackage() {
        val evidence = System.getenv("FOLDERSPAN_RULE_SCREENSHOTS")?.let { Files.createDirectories(Path.of(it)) }
        val original = SyncRule("集中文件备份", source = "\$photos", targets = listOf("\$backup", "\$archives"))
        val grouped = original.withGroups(listOf(
            SyncFolderGroup(listOf(SyncFolderSource("\$photos", SOURCE_FOLDER_NAME),
                SyncFolderSource("\$videos", "年度/旅行")), original.targets),
            SyncFolderGroup(listOf(SyncFolderSource("\$documents", "")), listOf("\$downloads/合同")),
        ))
        val bytes = SyncRulePackage.encode(grouped)
        evidence?.let { Files.write(it.resolve("folder-groups.fsrule"), bytes) }
        val decoded = SyncRulePackage.decode(bytes)
        val endpoint = SyncEndpoint(SyncEndpointType.Local, "", AppStrings.sync_rule_ui_local)
        fun local(path: String) = RuleLocation(SyncEndpointType.Local, "", path)
        for (size in listOf(Size(360f, 800f), Size(1024f, 768f), Size(1366f, 900f))) runSkikoComposeUiTest(size = size) {
            var selections by mutableStateOf(RuleSelections())
            val bases = listOf(local("/mnt/移动硬盘"), local("/mnt/家庭备份"))
            setContent {
                FolderSpanTheme(darkTheme = size.width == 1366f, dynamicColor = false) {
                    Surface(Modifier.fillMaxSize()) {
                        val paths = RuleImportPaths(decoded, selections.subdirectories)
                        val rows = listOf("相册", "录像").mapIndexed { i, name ->
                            val folder = paths.outputFolders.getValue(paths.folderKey(i))
                            RulePreviewRow(0, i, local("/home/$name"), folder, bases,
                                bases.map { local(it.path + "/" + if (folder == SOURCE_FOLDER_NAME) name else folder) })
                        } + RulePreviewRow(1, 0, local("/home/文档"), "", listOf(local("/mnt/合同")), listOf(local("/mnt/合同")))
                        val preview = RuleImportPreview(rows.first().source, rows.flatMap { it.targets }, emptySet(), null,
                            emptySet(), false, "test", rows)
                        RuleImportReview(decoded, AppStrings.sync_rule_ui_personal, listOf(endpoint), preview, selections, paths,
                            { key, value -> selections = selections.editSuffix(key, value, paths.originalSuffix(key)) },
                            false, false, null, {}, { _, _ -> }, {}, {}, {})
                    }
                }
            }
            onNodeWithTag("rule-output-1").performScrollTo().performTextReplacement("旅行")
            onNodeWithText("/mnt/家庭备份/旅行", substring = true).assertExists()
            onNodeWithTag("sync-rule-confirm-import").assertIsEnabled().assertIsDisplayed()
            onNodeWithText(decoded.name).performScrollTo()
            if (evidence != null) Files.write(evidence.resolve("group-import-" + size.width.toInt() + ".png"),
                Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes)
            assertContentEquals(bytes, SyncRulePackage.encode(decoded))
        }
    }

    @Test
    fun importKeepsTheDestinationAndConfirmationReachable() {
        val evidence = System.getenv("FOLDERSPAN_RULE_SCREENSHOTS")?.let { Files.createDirectories(Path.of(it)) }
        val source = RuleLocation(SyncEndpointType.Local, "", "/home/photos/示例相册")
        val root = source.copy(path = "/mnt/external/家庭照片与视频存档")
        val destination = root.copy(path = root.path + "/Desktop-Linux/Photos")
        val preview = RuleImportPreview(source, listOf(destination), emptySet(), null, setOf(0), false, "test")
        val endpoint = SyncEndpoint(SyncEndpointType.Local, "", AppStrings.sync_rule_ui_local)
        for (size in listOf(
            Size(360f, 800f), Size(640f, 360f), Size(720f, 900f), Size(1024f, 768f),
            Size(1366f, 900f), Size(1600f, 900f), Size(2560f, 1080f),
        )) runSkikoComposeUiTest(size = size) {
            var created = false
            var selections by mutableStateOf(RuleSelections().select("backup", root))
            setContent {
                FolderSpanTheme(darkTheme = size.width == 1366f, dynamicColor = false) {
                    Surface(Modifier.fillMaxSize()) {
                        RuleImportReview(rule, AppStrings.sync_rule_ui_personal, listOf(endpoint), preview,
                            selections, RuleImportPaths(rule, selections.subdirectories), { _, _ -> },
                            false, false, null, {}, { name, value ->
                                selections = selections.rememberLocation(name, value)
                            }, {}, {}, { created = true })
                    }
                }
            }
            onNodeWithTag("sync-rule-confirm-import").assertIsEnabled().assertIsDisplayed()
            onNodeWithText(destination.path, substring = true).assertExists()
            onNodeWithText(AppStrings.sync_rule_ui_mirror, substring = true).assertExists()
            if (evidence != null) {
                Files.write(evidence.resolve("rule-import-${size.width.toInt()}.png"),
                    Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes)
            }
            onNodeWithTag("rule-remember-backup").performScrollTo().performClick()
            onNodeWithText(root.path).assertExists()
            onNodeWithTag("sync-rule-confirm-import").assertIsDisplayed().performClick()
            assertTrue(created)
        }
    }

    @Test
    fun editableSubfoldersStayAvailableAfterResolutionAndBlockInvalidChanges() =
        runSkikoComposeUiTest(size = Size(420f, 860f)) {
            val local = RuleLocation(SyncEndpointType.Local, "", "/photos")
            val preview = RuleImportPreview(local, listOf(local.copy(path = "/archive")), emptySet(),
                null, emptySet(), false, "test")
            var selected by mutableStateOf(RuleSelections())
            setContent {
                FolderSpanTheme(darkTheme = false, dynamicColor = false) {
                    val paths = RuleImportPaths(rule, selected.subdirectories)
                    val current = preview.takeIf { paths.valid }
                    RuleImportReview(rule, "Personal", emptyList(), current, selected, paths, { index, value ->
                        selected = selected.editSuffix(index, value, paths.originalSuffix(index))
                    }, false, false, null, {}, { _, _ -> }, {}, {}, {})
                }
            }
            onNodeWithTag("rule-suffix-0").performScrollTo().performTextReplacement("Camera")
            onNodeWithTag("rule-suffix-1").performScrollTo().performTextReplacement("../unsafe")
            onNodeWithText(AppStrings.sync_rule_ui_suffix_invalid).assertExists()
            onNodeWithText(local.path, substring = true, useUnmergedTree = true).assertExists()
            onNodeWithText("/archive", substring = true, useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("sync-rule-confirm-import").assertIsNotEnabled()
            onNodeWithTag("rule-suffix-clear-1").performScrollTo().performClick()
            onNodeWithTag("sync-rule-confirm-import").assertIsEnabled()
            assertEquals(mapOf(0 to "Camera", 1 to ""), selected.subdirectories)
            onNodeWithTag("rule-suffix-append-1").performScrollTo().performClick()
            onNodeWithTag("rule-suffix-variable-deviceName").performClick()
            waitForIdle()
            assertEquals("\$deviceName", selected.subdirectories[1])
            onNodeWithTag("rule-suffix-reset-1").performScrollTo().performClick()
            waitForIdle()
            assertEquals(mapOf(0 to "Camera"), selected.subdirectories)
        }

    @Test
    fun platformPreviewAndReviewRemainAccessibleInShortAndWideWindows() {
        val evidence = System.getenv("FOLDERSPAN_RULE_SCREENSHOTS")?.let { Files.createDirectories(Path.of(it)) }
        for (size in listOf(
            Size(360f, 800f), Size(640f, 360f), Size(720f, 900f), Size(1024f, 768f),
            Size(1366f, 900f), Size(1600f, 900f), Size(2560f, 1080f),
        )) runSkikoComposeUiTest(size = size) {
            setContent {
                FolderSpanTheme(darkTheme = size.width == 1366f, dynamicColor = false) {
                    Surface(Modifier.fillMaxSize()) { RuleAuthor(rule, "linux") }
                }
            }
            onNodeWithTag("sync-rule-name").assertIsDisplayed()
            onNodeWithText(AppStrings.sync_rule_ui_simulation).assertExists()
            if (evidence != null) {
                Files.write(evidence.resolve("rule-author-${size.width.toInt()}.png"),
                    Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes)
            }
            onNodeWithTag("sync-rule-review").performScrollTo().assertIsDisplayed().performClick()
            onNodeWithText(AppStrings.sync_rule_ui_public).assertExists()
            onNodeWithText(AppStrings.sync_rule_ui_edit).performClick()
            onNodeWithText(AppStrings.sync_rule_ui_public).assertDoesNotExist()
        }
    }
}
