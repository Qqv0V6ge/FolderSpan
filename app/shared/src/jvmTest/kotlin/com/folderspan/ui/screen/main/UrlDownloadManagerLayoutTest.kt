package com.folderspan.ui.screen.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.formatFileSize
import com.folderspan.service.http.clipboard.ClipboardByteRange
import com.folderspan.service.http.clipboard.DownloadConnectionResult
import com.folderspan.service.http.clipboard.DownloadRequestOptions
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.state.file.CopyDestination
import com.folderspan.ui.state.file.CopyEndpointIdentity
import com.folderspan.ui.state.file.CopyFileSnapshot
import com.folderspan.ui.state.file.DownloadConflictMode
import com.folderspan.ui.state.file.UrlDownloadItem
import com.folderspan.ui.state.file.UrlDownloadPhase
import com.folderspan.ui.state.file.UrlDownloadStatus
import com.folderspan.ui.state.file.UrlDownloadTransferProgress
import com.folderspan.ui.theme.FolderSpanTheme
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class UrlDownloadManagerLayoutTest : ChineseLocalizationTest() {
    @Test
    fun newDownloadKeepsRequestSettingsAndActionsReachableAtFourSizes() {
        for ((width, height) in listOf(360 to 800, 680 to 360, 768 to 900, 1280 to 800)) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat())) {
                val editing = mutableStateOf(false)
                val result = mutableStateOf<Pair<String, Boolean>?>(null)
                val submitted = mutableStateOf<DownloadRequestOptions?>(null)
                val submittedMode = mutableStateOf<DownloadConflictMode?>(null)
                val listState = DownloadListState()
                setContent {
                    FolderSpanTheme(darkTheme = width != 768, dynamicColor = false) {
                        if (editing.value) {
                            DownloadDraft(
                                modifier = Modifier,
                                targetPicker = { dismiss, selected ->
                                    DownloadTargetPickerDialog(dismiss) {
                                        item { DownloadTargetOption("本机下载", "/Downloads", true, onClick = { selected(target()) }) }
                                        item { DownloadTargetOption("工作台设备", "/Shared/Incoming", true, onClick = { selected(target()) }) }
                                        item { DownloadTargetOption("团队 WebDAV", "/Projects/Assets", true, onClick = { selected(target()) }) }
                                    }
                                },
                                onSubmit = { _, file, destination, start, _, options, mode ->
                                    check(destination.directory.location.path == "/Downloads")
                                    submitted.value = options
                                    submittedMode.value = mode
                                    result.value = file to start
                                },
                                onDismiss = { editing.value = false },
                                onTestConnection = { _, _ -> DownloadConnectionResult(206) },
                            )
                        } else {
                            DownloadQueuePage(listState, emptyList(), false, false, false, true, true, onBack = {},
                                onNew = { editing.value = true }, onReload = {}, onBatch = { _, _ -> false }) { _, _ -> }
                        }
                    }
                }
                onNodeWithText(AppStrings.download_manager_empty).assertIsDisplayed()
                if (width == 360) onRoot().saveScreenshot("empty-360x800")
                onNodeWithTag("newDownload").performClick()
                val topBar = onNodeWithTag("downloadTopBar").fetchSemanticsNode().boundsInRoot
                val source = onNodeWithText(AppStrings.download_manager_source_section).assertIsDisplayed()
                assertEquals(topBar.bottom, source.fetchSemanticsNode().boundsInRoot.top)
                val bottomBar = onNodeWithTag("downloadBottomBar").assertIsDisplayed()
                val initialBarBounds = bottomBar.fetchSemanticsNode().boundsInRoot
                assertEquals(height.toFloat(), initialBarBounds.bottom)
                onNodeWithTag("downloadUrl").performScrollTo().performTextInput("https://example.test/design-assets.zip")
                val link = onNodeWithTag("downloadUrl").fetchSemanticsNode().boundsInRoot
                val name = onNodeWithTag("downloadFileName").fetchSemanticsNode().boundsInRoot
                if (width >= 840) assertTrue(name.left > link.right) else assertTrue(name.top >= link.bottom)
                if (width == 680) onRoot().saveScreenshot("link-680x360")
                onNodeWithTag("downloadTarget").performScrollTo().performClick()
                onNodeWithText("本机下载").assertIsDisplayed()
                if (width == 768) onNode(isDialog()).saveScreenshot("destination-768x900")
                onNodeWithText("本机下载").performClick()
                onNodeWithTag("downloadConflictKeepBoth").performScrollTo().assertIsSelected()
                onNodeWithTag("downloadConflictOverwrite").performScrollTo().performClick().assertIsSelected()
                onNodeWithText(AppStrings.download_manager_conflict_overwrite_help).performScrollTo().assertIsDisplayed()
                if (width == 360) onRoot().saveScreenshot("conflict-mode-360x800")
                val connections = onNodeWithTag("downloadConnections").performScrollTo()
                connections.performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(14f) }
                onNodeWithTag("downloadToken").performScrollTo().performTextInput("fixture-token")
                onNodeWithTag("downloadCookie").performScrollTo().performTextInput("session=fixture")
                for (label in listOf(AppStrings.download_manager_token, AppStrings.download_manager_cookie)) {
                    val show = AppStrings.download_manager_show_credential.format(arg0 = label)
                    val hide = AppStrings.download_manager_hide_credential.format(arg0 = label)
                    onNodeWithContentDescription(show).performScrollTo().performClick()
                    onNodeWithContentDescription(hide).assertIsDisplayed().performClick()
                    onNodeWithContentDescription(show).assertIsDisplayed()
                }
                onNodeWithTag("downloadHeaders").performScrollTo().performTextInput("X-Client: FolderSpan")
                val later = onNodeWithText(AppStrings.download_manager_start_later).assertIsDisplayed().assertIsEnabled()
                val now = onNodeWithContentDescription(AppStrings.download_manager_start_now).assertIsDisplayed().assertIsEnabled()
                assertEquals(initialBarBounds, bottomBar.fetchSemanticsNode().boundsInRoot)
                val testConnection = onNodeWithTag("downloadTestConnection").assertIsDisplayed().assertIsEnabled()
                val testBounds = testConnection.fetchSemanticsNode().boundsInRoot
                assertTrue(testBounds.left <= initialBarBounds.left + 16f)
                assertTrue(testBounds.right < later.fetchSemanticsNode().boundsInRoot.left)
                assertTrue(now.fetchSemanticsNode().boundsInRoot.right >= initialBarBounds.right - 16f)
                for (button in listOf(testConnection, later, now)) {
                    val bounds = button.fetchSemanticsNode().boundsInRoot
                    assertTrue(bounds.top >= initialBarBounds.top && bounds.bottom <= initialBarBounds.bottom)
                }
                if (width >= 840) onNodeWithTag("downloadUrl").performScrollTo()
                assertNull(result.value)
                onRoot().saveScreenshot("new-download-${width}x$height")
                later.performClick()
                waitUntil { result.value != null }
                assertEquals("design-assets.zip" to false, result.value)
                val options = checkNotNull(submitted.value)
                assertEquals(DownloadConflictMode.Overwrite, submittedMode.value)
                assertEquals(14, options.connections)
                assertEquals("Bearer fixture-token", options.authorization)
                assertEquals("session=fixture", options.cookie)
                assertEquals(mapOf("X-Client" to "FolderSpan"), options.headers)
            }
        }
    }

    @Test
    fun aWaitingConflictCanBeResolvedWithoutChangingTheOriginalChoiceImplicitly() =
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            var resolution: DownloadConflictMode? = null
            val showConflict = mutableStateOf(false)
            val state = DownloadListState()
            val conflict = downloadItems()[1].copy(nameConflict = true)
            setContent {
                FolderSpanTheme(darkTheme = false, dynamicColor = false) {
                    PreviewQueue(state, listOf(conflict), onStart = { showConflict.value = true })
                    if (showConflict.value) DownloadConflictDialog(
                        fileName = conflict.fileName,
                        allowOverwrite = true,
                        onDismiss = { showConflict.value = false },
                        onConfirm = { resolution = it },
                    )
                }
            }
            onNodeWithTag("download-row:paused").performClick()
            onNode(hasText(AppStrings.download_manager_resolve_conflict) and hasAnyAncestor(hasTestTag("downloadDetailPane")))
                .performClick()
            onNodeWithTag("downloadConflictKeepBoth").assertIsSelected()
            onNodeWithTag("downloadConflictOverwrite").performClick().assertIsSelected()
            onNode(isDialog()).saveScreenshot("resolve-conflict-1280x800")
            onNodeWithText(AppStrings.download_manager_resume).performClick()
            assertEquals(DownloadConflictMode.Overwrite, resolution)
        }

    @Test
    fun queueFillsScreenCanCollapseAndShowsFormattedSegments() {
        for (width in listOf(360, 1280)) runSkikoComposeUiTest(size = Size(width.toFloat(), 800f)) {
            val ranges = mutableStateOf(false)
            val listState = DownloadListState()
            val paused = mutableListOf<String>()
            setContent {
                FolderSpanTheme(darkTheme = width == 360, dynamicColor = false) {
                    PreviewQueue(listState, downloadItems(), onShowRanges = { ranges.value = true },
                        onPause = { paused += it.id })
                    if (ranges.value) DownloadRanges(
                        id = "running",
                        fileName = "系统镜像.iso",
                        load = { listOf(ClipboardByteRange(0, 0, 268_435_455), ClipboardByteRange(1, 268_435_456, 536_870_911)) },
                        onDismiss = { ranges.value = false },
                    )
                }
            }
            val queue = onNodeWithText(AppStrings.download_manager_queue_section).assertIsDisplayed()
            onNodeWithText(AppStrings.download_manager_group_count.format(arg0 = "2")).assertIsDisplayed()
            val runningRow = onNodeWithTag("download-row:running").assertIsDisplayed()
            val pausedRow = onNodeWithTag("download-row:paused").assertIsDisplayed()
            val first = runningRow.fetchSemanticsNode().boundsInRoot
            val second = pausedRow.fetchSemanticsNode().boundsInRoot
            assertEquals(12f, first.left)
            onNodeWithTag("downloadDetailPane").assertDoesNotExist()
            onNodeWithTag("downloadDetails:running").assertDoesNotExist()
            onNodeWithText(AppStrings.download_manager_pause).performClick()
            assertEquals(listOf("running"), paused)
            onNodeWithTag("downloadDetailPane").assertDoesNotExist()
            if (width >= 840) {
                assertTrue(second.left > first.right && first.top == second.top)
                runningRow.performClick()
                val pane = onNodeWithTag("downloadDetailPane").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(pane.left > runningRow.fetchSemanticsNode().boundsInRoot.right && pane.right == width.toFloat())
                onNodeWithTag("downloadDetails:running").assertIsDisplayed()
                pausedRow.performClick()
                onNodeWithTag("downloadDetails:paused").assertIsDisplayed()
                onNodeWithTag("closeDownloadDetails").performClick()
                onNodeWithTag("downloadDetailPane").assertDoesNotExist()
                assertEquals(first, runningRow.fetchSemanticsNode().boundsInRoot)
            } else {
                assertTrue(second.top >= first.bottom && first.left == second.left)
            }
            onRoot().saveScreenshot("queue-${width}x800")
            queue.performClick()
            runningRow.assertDoesNotExist()
            onNodeWithText(AppStrings.download_manager_history_section).assertIsDisplayed()
            if (width == 360) onRoot().saveScreenshot("history-360x800")
            queue.performClick()
            onNodeWithTag("download-row:done").assertIsDisplayed()
            runningRow.performClick()
            if (width == 360) onAllNodes(isRoot()).onLast().saveScreenshot("queue-details-360x800")
            else onRoot().saveScreenshot("queue-details-1280x800")
            onNodeWithText(AppStrings.download_manager_segments).assertIsDisplayed().performClick()
            val formatted = AppStrings.download_manager_segment_summary.format(arg0 = "2", arg1 = 536_870_912L.formatFileSize())
            onNodeWithText(formatted).assertIsDisplayed()
            if (width == 1280) onNode(isDialog()).saveScreenshot("segments-1280x800")
            onNodeWithText(AppStrings.ui_close).performClick()
        }
    }

    @Test
    fun historyFitsOneTwoOrThreeItemsPerRowAndOpensTheChosenDestination() {
        for ((width, columns) in listOf(360 to 1, 1280 to 2, 1660 to 3)) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), 830f)) {
                val base = downloadItems()
                val saved = base.last()
                val tasks = base + listOf(
                    base.first().copy(id = "waiting", fileName = "reference.zip",
                        status = UrlDownloadStatus.WaitingToStart, progress = null),
                    saved.copy(id = "second", fileName = "design-assets.zip"),
                    saved.copy(id = "third", fileName = "notes.pdf"),
                    saved.copy(id = "fourth", fileName = "archive.tar.gz"),
                )
                val state = DownloadListState()
                val opened = mutableListOf<String>()
                setContent {
                    FolderSpanTheme(darkTheme = width == 1660, dynamicColor = false) {
                        PreviewQueue(state, tasks, onOpen = { opened += it.id })
                    }
                }
                val historyIds = listOf("done", "second", "third", "fourth")
                val bounds = historyIds.map { id ->
                    onNodeWithTag("download-row:$id").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                }
                assertTrue(bounds.take(columns).all { it.top == bounds.first().top })
                assertTrue(bounds.take(columns).zipWithNext().all { (left, right) -> left.right < right.left })
                assertTrue(bounds[columns].top >= bounds.first().bottom)

                onRoot().saveScreenshot("history-${width}x830")
                val openFirst = hasText(AppStrings.ui_open) and hasAnyAncestor(hasTestTag("download-row:done"))
                onNode(openFirst).assertIsDisplayed().performClick()
                assertEquals(listOf("done"), opened)
            }
        }
    }

    @Test
    fun filtersLimitSelectAllAndBatchCancelSkipsSavedTasks() = runSkikoComposeUiTest(size = Size(1280f, 800f)) {
        val listState = DownloadListState()
        val actions = mutableListOf<Pair<DownloadBatchAction, String>>()
        setContent {
            FolderSpanTheme(darkTheme = true, dynamicColor = false) {
                PreviewQueue(listState, downloadItems(), onBatch = { action, item ->
                    actions += action to item.id
                    true
                })
            }
        }
        onNodeWithTag("download-row:paused").performClick()
        onNodeWithTag("downloadDetailPane").assertIsDisplayed()
        onNodeWithContentDescription(AppStrings.download_manager_filter).performClick()
        onNodeWithText(AppStrings.download_manager_filter_active).performClick()
        onAllNodes(isRoot()).onLast().saveScreenshot("filter-1280x800")
        onNodeWithText(AppStrings.ui_application).performClick()
        onNodeWithTag("downloadDetailPane").assertDoesNotExist()
        onNodeWithText("项目资料.zip").assertDoesNotExist()
        onNodeWithContentDescription(AppStrings.ui_batch_operation).performClick()
        onNodeWithText(AppStrings.ui_select_all).performClick()
        onNodeWithText(AppStrings.ui_arg0_items_selected.format(arg0 = "1")).assertIsDisplayed()
        onNodeWithTag("download-batch-pause").assertIsDisplayed().performClick()
        waitUntil { actions.size == 1 }
        assertEquals(listOf(DownloadBatchAction.Pause to "running"), actions)
        onNodeWithContentDescription(AppStrings.download_manager_filter).performClick()
        onNodeWithText(AppStrings.ui_reset).performClick()
        onNodeWithText(AppStrings.ui_application).performClick()
        waitUntil { onNodeWithText("项目资料.zip").isDisplayed() }
        onNodeWithContentDescription(AppStrings.ui_batch_operation).performClick()
        onNodeWithContentDescription(AppStrings.download_manager_select_group.format(arg0 = AppStrings.download_manager_queue_section)).performClick()
        onNodeWithText(AppStrings.ui_arg0_items_selected.format(arg0 = "2")).assertIsDisplayed()
        onNodeWithContentDescription(AppStrings.download_manager_select_group.format(arg0 = AppStrings.download_manager_history_section)).performClick()
        onNodeWithText(AppStrings.ui_arg0_items_selected.format(arg0 = "3")).assertIsDisplayed()
        onRoot().saveScreenshot("batch-1280x800")
        onNodeWithTag("download-batch-cancel").assertIsDisplayed().performClick()
        onNodeWithText(AppStrings.download_manager_batch_cancel_question.format(arg0 = "2")).assertIsDisplayed()
        onAllNodesWithText(AppStrings.ui_cancel_task).onLast().performClick()
        waitUntil { actions.size == 3 }
        assertEquals(setOf("running", "paused"), actions.drop(1).map { it.second }.toSet())
    }

    @Composable
    private fun PreviewQueue(
        state: DownloadListState,
        tasks: List<UrlDownloadItem>,
        onShowRanges: () -> Unit = {},
        onStart: (UrlDownloadItem) -> Unit = {},
        onPause: (UrlDownloadItem) -> Unit = {},
        onOpen: (UrlDownloadItem) -> Unit = {},
        onBatch: suspend (DownloadBatchAction, UrlDownloadItem) -> Boolean = { _, _ -> false },
    ) {
        DownloadQueuePage(state, tasks, false, false, false, true, true, onBack = {}, onNew = {}, onReload = {},
            onBatch = onBatch, primaryActionFor = { item ->
                downloadPrimaryAction(item, { onStart(item) }, { onPause(item) }, {}, { onOpen(item) })
            },
        ) { item, primaryAction ->
            DownloadTaskDetails(item, item.progress, primaryAction, onCancel = {}, onRestart = {}, onShowRanges = onShowRanges)
        }
    }

    private fun downloadItems(): List<UrlDownloadItem> = listOf(
        UrlDownloadItem("running", "系统镜像.iso", "/Downloads/System", "本机下载", FileProtocol.Local,
            UrlDownloadPhase.Download, UrlDownloadStatus.Running,
            UrlDownloadTransferProgress(786_432_000, 2_684_354_560, 8, 18_874_368.0, 101_000)),
        UrlDownloadItem("paused", "项目资料.zip", "/Shared/Incoming", "工作台设备", FileProtocol.Device,
            UrlDownloadPhase.Delivery, UrlDownloadStatus.NeedsDestination),
        UrlDownloadItem("done", "产品演示.mp4", "/Projects/Assets", "团队 WebDAV", FileProtocol.Network,
            UrlDownloadPhase.Delivery, UrlDownloadStatus.Completed),
    )

    private fun target(): CopyDestination {
        val endpoint = CopyEndpointIdentity("local", FileEndpointRef(FileProtocol.Local), "local", "/")
        val directory = FileSimpleInfo.pathFileSimpleInfo("/Downloads").copy(isDirectory = true)
        return CopyDestination(CopyFileSnapshot(endpoint, directory), "/Downloads", "本机下载")
    }
}

@OptIn(ExperimentalTestApi::class)
private fun SemanticsNodeInteraction.saveScreenshot(name: String) {
    val path = System.getenv("FOLDERSPAN_DOWNLOAD_UI_SCREENSHOTS") ?: return
    val directory = Files.createDirectories(Path.of(path))
    ImageIO.write(captureToImage().toAwtImage(), "png", directory.resolve("$name.png").toFile())
}
