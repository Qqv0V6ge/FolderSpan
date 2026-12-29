package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import com.folderspan.sync.rules.SyncRule
import com.folderspan.sync.rules.SyncRulePackage
import com.folderspan.sync.rules.SyncRulePackageError
import com.folderspan.sync.rules.SyncRulePackageException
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
