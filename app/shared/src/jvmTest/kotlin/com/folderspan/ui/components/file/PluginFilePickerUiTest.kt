package com.folderspan.ui.components.file

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.extensions.formatFileSize
import com.folderspan.extensions.timestampToSyncDate
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.ui.components.dialog.FullSizeFileSelectorDialog
import com.folderspan.ui.components.dialog.FULL_SIZE_FILE_SELECTOR_DIALOG_LAYOUT_TEST_TAG
import com.folderspan.ui.screen.plugin.toPluginPickerFile
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class PluginFilePickerUiTest {
    @Test
    fun pickerDisplaysDirectChildCountsAndModificationDatesWithoutTreatingDirectoryBytesAsCounts() = runComposeUiTest {
        fun entry(name: String, isDirectory: Boolean, size: Long, updatedAt: Long, childCount: Long? = null) = buildJsonObject {
            put("name", name)
            put("path", "/approved/$name")
            put("isDirectory", isDirectory)
            put("size", size)
            put("updatedAt", updatedAt)
            childCount?.let { put("childCount", it) }
        }.toPluginPickerFile()
        val directoryDate = 1_767_225_600_000L
        val fileDate = directoryDate + 86_400_000L
        val directory = entry("child", true, 106, directoryDate, childCount = 3)
        val empty = entry("empty", true, 58, 0, childCount = 0)
        val file = entry("note.txt", false, 1024, fileDate)
        val unknownCount = entry("unknown", true, 59, 0)

        assertEquals(3L, directory.size)
        assertEquals(0L, empty.size)
        assertEquals(-1L, unknownCount.size)
        assertEquals(1024L, file.size)
        setContent {
            MaterialTheme {
                FileSelectorEntriesRegion(
                    entries = listOf(directory, empty, file, unknownCount).map { FileSelectorEntryUiModel(it, false, null) },
                    path = "/approved",
                    onActivate = {},
                    onToggleSelection = {},
                )
            }
        }

        onNodeWithText("${AppStrings.ui_arg0_items.format(arg0 = "3")} · ${directoryDate.timestampToSyncDate()}").assertIsDisplayed()
        onNodeWithText(AppStrings.ui_arg0_items.format(arg0 = "0")).assertIsDisplayed()
        onAllNodesWithText(AppStrings.ui_arg0_items.format(arg0 = "59"), substring = true).assertCountEquals(0)
        onNodeWithText("${file.size.formatFileSize()} · ${fileDate.timestampToSyncDate()}").assertIsDisplayed()
        onAllNodesWithText("1970-", substring = true).assertCountEquals(0)
    }

    @Test
    fun scopedDesktopSelectorNavigatesSelectsAndSupportsKeyboardConfirmationAndCancel() = runComposeUiTest {
        val loads = mutableListOf<String>()
        val note = FileSimpleInfo("note.txt", isDirectory = false, isHidden = false, path = "/approved/note.txt", mineType = "text/plain", size = 5, createdDate = 0, updatedDate = 1)
        val child = note.copy(name = "child", path = "/approved/child", isDirectory = true)
        val source = FileSelectorDataSource("approved-plugin", "/", { Result.success(listOf(PathInfo("/approved", 0, 0))) }, { path ->
            loads += path
            assertTrue(path == "/approved" || path == "/approved/child")
            Result.success(if (path == "/approved") listOf(note, child) else emptyList())
        }, allowsPath = { it == "/approved" || it.startsWith("/approved/") })
        var open by mutableStateOf(true)
        var selected by mutableStateOf<List<FileSimpleInfo>>(emptyList())
        var confirmed: List<FileSimpleInfo>? = null
        var cancelled = false
        setContent { MaterialTheme { if (open) {
            FullSizeFileSelectorDialog(onDismissRequest = { cancelled = true; open = false },
                title = { Text("Scoped plugin files") },
                dismissButton = { TextButton({ cancelled = true; open = false }) { Text("Cancel picker") } },
                confirmButton = { TextButton({ confirmed = selected; open = false }, enabled = selected.isNotEmpty()) { Text("Confirm picker") } }) {
                CompositionLocalProvider(LocalFileSelectorDataSource provides source) {
                    FileSelectorEntryRegion(openPath = "/approved", onFilesSelected = { selected = it },
                        dependencies = FileSelectorDependencies(), isSingleSelection = true,
                        selectionConstraints = FileSelectorConstraints(allowedKinds = setOf(FileSelectorEntryKind.File), allowedExtensions = setOf("txt"), maxSizeBytes = 5))
                }
            }
        } } }
        waitForIdle()
        onNodeWithText("Confirm picker").assertIsNotEnabled()
        onNodeWithTag(fileSelectorEntryTestTag(child.path)).performClick()
        waitForIdle()
        onNodeWithText("/approved").performClick()
        waitForIdle()
        onNodeWithTag(fileSelectorEntryTestTag(note.path)).performClick()
        waitForIdle()
        val output = Path.of("app/shared/build/reports/plugin-file-picker")
        Files.createDirectories(output)
        Files.write(output.resolve("desktop.png"), encodeImage(onNodeWithTag(FULL_SIZE_FILE_SELECTOR_DIALOG_LAYOUT_TEST_TAG).captureToImage(), ImageFormat.Png).getOrThrow().bytes)
        onNodeWithText("Confirm picker").assertIsEnabled().requestFocus().performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals(listOf(note.path), confirmed?.map { it.path }); open = true; selected = emptyList() }
        waitForIdle()
        onNodeWithText("Cancel picker").requestFocus().performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertTrue(cancelled); assertFalse(open); assertTrue(loads.all { it.startsWith("/approved") }) }
    }
}
