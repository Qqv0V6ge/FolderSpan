package com.folderspan.ui.components.dialog

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import androidx.compose.ui.unit.dp
import com.folderspan.ui.state.main.*
import com.folderspan.ui.screen.sync.SyncRunRecordCard
import kotlin.test.Test
import kotlin.test.assertEquals
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class StorageDestinationListTest {
    @Test fun manualSelectionRemainsUsableAcrossWindowSizes() {
        for ((width, height) in listOf(360 to 800, 640 to 360, 720 to 900, 1024 to 768, 1366 to 900, 1600 to 900)) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat())) {
                val first = StorageDestination(ref = "first", path = "/one", networkEntryId = 1)
                val second = StorageDestination(ref = "second", path = "/two", networkEntryId = 2)
                val choices = recommendStorageTargets(listOf(
                    StorageTargetMetadata(first, true, true, refreshedAt = 1),
                    StorageTargetMetadata(second, true, true, refreshedAt = 1),
                ), listOf(10), listOf(1), 1)
                var selected by mutableStateOf(emptyList<StorageDestination>())
                setContent {
                    MaterialTheme {
                        Box(Modifier.size(width.dp, height.dp)) {
                            StorageDestinationList(choices, selected, mapOf(1L to "First", 2L to "Second"),
                                onToggle = { destination, checked ->
                                    selected = if (checked) selected + destination else selected - destination
                                }, onBrowse = {}, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
                onNodeWithContentDescription("First /one").assertIsOff()
                onNodeWithContentDescription("Second /two").performScrollTo().performClick().assertIsOn()
                runOnIdle { assertEquals(listOf(second), selected) }
                onNodeWithContentDescription("First /one").performScrollTo()
                    .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                    .performKeyInput { pressKey(Key.Spacebar) }
                    .assertIsOn()
                onNodeWithContentDescription("Second /two").performMouseInput { click() }.assertIsOff()
                runOnIdle { assertEquals(listOf(first), selected) }
                val screenshot = onRoot().captureToImage()
                assertEquals(width, screenshot.width)
                assertEquals(height, screenshot.height)
                val directory = Path.of(System.getenv("FOLDERSPAN_SMART_EVIDENCE_DIR") ?: "build/storage-smart-evidence")
                Files.createDirectories(directory)
                Files.write(directory.resolve("destinations-" + width + "x" + height + ".png"),
                    Image.makeFromBitmap(screenshot.asSkiaBitmap()).encodeToData()!!.bytes)

                onAllNodesWithText(AppStrings.ui_storage_unknown_capacity, substring = true).onFirst().assertExists()
            }
        }
    }

    @Test fun equalDestinationPathsKeepTheirConnectionLabelsAndRetryOnlyTheFailedTarget() = runComposeUiTest {
        val nextcloud = StorageDestination(ref = "nextcloud", path = "/backup", networkEntryId = 1)
        val dropbox = StorageDestination(ref = "dropbox", path = "/backup", networkEntryId = 2)
        val record = SyncRunRecord(1, 1, "manual", 1, 2, SyncRunStatus.PartialSuccess, 2, 1, 1,
            targets = listOf(StorageTargetRun(nextcloud, 11, SyncRunStatus.Success, successCount = 1),
                StorageTargetRun(dropbox, 22, SyncRunStatus.Failure, failureCount = 1, uncertain = true)))
        var retried: Long? = null
        setContent {
            MaterialTheme {
                Column(Modifier.size(360.dp, 800.dp).verticalScroll(rememberScrollState())) {
                    SyncRunRecordCard(task = SyncTask(1, "backup", sourceType = SyncEndpointType.Local, sourcePath = "/source",
                        targetType = SyncEndpointType.Network, targetRef = "nextcloud", targetPath = "/backup"), record = record,
                        targetNames = mapOf(1L to "Nextcloud test", 2L to "Dropbox test"),
                        onRetry = {}, onTargetRetry = { retried = it }, onItemRetry = { _, _ -> }, onControl = {})
                }
            }
        }
        onNodeWithText("Nextcloud test", substring = true).assertExists()
        onNodeWithText("Dropbox test", substring = true).performScrollTo().assertExists()
        onAllNodesWithText(AppStrings.ui_storage_uncertain, substring = true).onFirst().assertExists()
        onAllNodesWithText(AppStrings.ui_retry_failed_items).onFirst().performScrollTo().performClick()
        runOnIdle { assertEquals(22L, retried) }
    }

    @Test fun invalidDefaultCanBeDeselectedAndDoesNotSwitchAutomatically() = runComposeUiTest {
        val invalid = StorageDestination(ref = "missing", path = "/missing", networkEntryId = 1)
        val valid = StorageDestination(ref = "valid", path = "/backup", networkEntryId = 2)
        val choices = recommendStorageTargets(listOf(
            StorageTargetMetadata(invalid, false, false, refreshedAt = 1),
            StorageTargetMetadata(valid, true, true, refreshedAt = 1),
        ), emptyList(), now = 1)
        var selected by mutableStateOf(listOf(invalid))
        setContent {
            MaterialTheme {
                Box(Modifier.size(360.dp, 800.dp)) {
                    StorageDestinationList(choices, selected, mapOf(1L to "Missing", 2L to "Valid"),
                        onToggle = { destination, checked ->
                            selected = if (checked) selected + destination else selected - destination
                        }, onBrowse = {}, modifier = Modifier.fillMaxSize())
                }
            }
        }
        onNodeWithContentDescription("Missing /missing").performScrollTo().assertIsEnabled().performClick().assertIsOff()
        onNodeWithContentDescription("Valid /backup").assertIsOff()
        runOnIdle { assertEquals(emptyList(), selected) }
    }
}
