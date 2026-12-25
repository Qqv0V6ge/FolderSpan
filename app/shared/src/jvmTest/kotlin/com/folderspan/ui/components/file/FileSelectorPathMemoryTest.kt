package com.folderspan.ui.components.file

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.Local
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.components.dialog.PathSelectorDialog
import com.folderspan.utils.SettingsUtils
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class FileSelectorPathMemoryTest : ChineseLocalizationTest() {

    @BeforeTest
    fun resetPathMemory() {
        SettingsUtils.clearFileSelectorLastPaths()
    }

    @AfterTest
    fun cleanUpPathMemory() {
        SettingsUtils.clearFileSelectorLastPaths()
    }

    @Test
    fun confirmingRemembersDirectoryPerFeatureWhileCancelAndOtherFeaturesStayIsolated() {
        val root = Files.createTempDirectory("selector-memory-")
        val featureADir = Files.createDirectory(root.resolve("plugins-dir"))
        val featureASub = Files.createDirectory(featureADir.resolve("picked-pack"))
        val featureBDir = Files.createDirectory(root.resolve("avatars-dir"))
        try {
            var confirmedPath: String? = null
            var dialogMode by mutableStateOf<String?>("featureA-first")

            runSkikoComposeUiTest(size = Size(1000f, 800f)) {
                setContent {
                    MaterialTheme {
                        when (dialogMode) {
                            "featureA-first", "featureA-reopen", "featureA-cancel" -> {
                                PathSelectorDialog(
                                    deskType = Local(),
                                    openPath = root.toString(),
                                    featureKey = "test_feature_a",
                                    onDismiss = { dialogMode = null },
                                    onConfirm = { file: FileSimpleInfo? ->
                                        confirmedPath = file?.path
                                        dialogMode = null
                                    },
                                )
                            }
                            "featureB-open" -> {
                                PathSelectorDialog(
                                    deskType = Local(),
                                    openPath = root.toString(),
                                    featureKey = "test_feature_b",
                                    onDismiss = { dialogMode = null },
                                    onConfirm = { file: FileSimpleInfo? ->
                                        confirmedPath = file?.path
                                        dialogMode = null
                                    },
                                )
                            }
                        }
                    }
                }

                // 1. 进入 plugins-dir 子目录并点击确认，保存 test_feature_a 路径
                val folderAEntry = hasTestTag("file-selector-entry:$featureADir")
                waitUntilAtLeastOneExists(folderAEntry, timeoutMillis = 10_000)
                onNodeWithTag("file-selector-entry:$featureADir").performClick()

                val nestedEntry = hasTestTag("file-selector-entry:$featureASub")
                waitUntilAtLeastOneExists(nestedEntry, timeoutMillis = 10_000)
                onNode(hasContentDescription(AppStrings.ui_select_file) and hasAnyAncestor(nestedEntry)).performClick()
                onNodeWithText(AppStrings.ui_ok).performClick()

                runOnIdle {
                    assertEquals(featureASub.toString(), confirmedPath)
                    assertEquals(
                        featureADir.toString(),
                        SettingsUtils.getFileSelectorLastPath("test_feature_a", "local"),
                    )
                    assertNull(SettingsUtils.getFileSelectorLastPath("test_feature_b", "local"))
                }

                // 2. 再次打开同一功能 test_feature_a，自动进入上次确认时的目录 featureADir
                runOnIdle { dialogMode = "featureA-reopen" }
                waitUntilAtLeastOneExists(nestedEntry, timeoutMillis = 10_000)
                onNodeWithTag("file-selector-entry:$featureASub").assertIsDisplayed()

                // 3. 在弹窗内切换到 picked-pack 但点击取消，不覆盖已记忆路径
                onNodeWithTag("file-selector-entry:$featureASub").performClick()
                onNodeWithText(AppStrings.ui_cancel).performClick()
                runOnIdle {
                    assertEquals(
                        featureADir.toString(),
                        SettingsUtils.getFileSelectorLastPath("test_feature_a", "local"),
                    )
                }

                // 4. 打开另一功能 test_feature_b，仍打开其自身的默认目录 root，不串用 test_feature_a 的目录
                runOnIdle { dialogMode = "featureB-open" }
                val folderBEntry = hasTestTag("file-selector-entry:$featureBDir")
                waitUntilAtLeastOneExists(folderBEntry, timeoutMillis = 10_000)
                onNodeWithTag("file-selector-entry:$featureBDir").assertIsDisplayed()
                onNodeWithText(AppStrings.ui_cancel).performClick()

                // 5. 若已记忆目录已被删除，重新打开自动安全回退到默认目录 root
                runOnIdle {
                    featureADir.toFile().deleteRecursively()
                    dialogMode = "featureA-cancel"
                }
                waitUntilAtLeastOneExists(folderBEntry, timeoutMillis = 10_000)
                onNodeWithTag("file-selector-entry:$featureBDir").assertIsDisplayed()
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
