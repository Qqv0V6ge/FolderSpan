package com.folderspan.ui.screen.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import com.folderspan.service.http.clipboard.DownloadConnectionResult
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.formatFileSize
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.ui.state.file.CopyDestination
import com.folderspan.ui.state.file.CopyEndpointIdentity
import com.folderspan.ui.state.file.CopyFileSnapshot
import com.folderspan.ui.state.file.UrlDownloadItem
import com.folderspan.ui.state.file.UrlDownloadPhase
import com.folderspan.ui.state.file.UrlDownloadStatus
import com.folderspan.ui.state.file.UrlDownloadTransferProgress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class UrlDownloadManagerScreenTest {
    @Test
    fun separatelySharedLinksHaveSeparateDraftRoutes() {
        val first = UrlDownloadManagerScreen("https://example.test/alpha.zip?token=first")
        val second = UrlDownloadManagerScreen("https://example.test/beta.zip?token=second")

        assertNotEquals(first.routeKey, second.routeKey)
        assertFalse(first.routeKey.contains("token"))
        assertFalse(second.routeKey.contains("token"))
        assertEquals(UrlDownloadManagerScreen().routeKey, UrlDownloadManagerScreen().routeKey)
    }

    @Test
    fun narrowDraftCanReplaceUnavailableTargetAndChooseLater() = runComposeUiTest {
        val attempts = AtomicInteger()
        val selection = AtomicInteger()
        val requestIds = AtomicReference<List<String>>(emptyList())
        val admitted = AtomicReference<Pair<String, Boolean>?>(null)
        setContent {
            MaterialTheme {
                Box(Modifier.width(300.dp).height(530.dp)) {
                    DownloadDraft(
                        modifier = Modifier,
                        targetPicker = { _, selected ->
                            TextButton(onClick = {
                                selected(target(if (selection.getAndIncrement() == 0) "/unavailable" else "/downloads"))
                            }) { Text("Fixture target") }
                        },
                        onSubmit = { _, _, destination, start, requestId, _, _ ->
                            requestIds.updateAndGet { it + requestId }
                            attempts.incrementAndGet()
                            val selected = destination.directory.location.path
                            check(selected == "/downloads")
                            admitted.set(selected to start)
                        },
                        onDismiss = {},
                    )
                }
            }
        }
        onNodeWithContentDescription(AppStrings.download_manager_start_now).assertIsDisplayed().assertIsNotEnabled()
        onNodeWithTag("downloadTarget").performScrollTo().performClick()
        onNodeWithText("Fixture target").performClick()
        val link = onNodeWithTag("downloadUrl").performScrollTo()
        link.performTextInput("ftp://example.test/file.zip")
        onNodeWithText(AppStrings.ui_link_address_invalid).performScrollTo().assertIsDisplayed()
        onNodeWithContentDescription(AppStrings.download_manager_start_now).assertIsNotEnabled()
        onNodeWithText(AppStrings.download_manager_start_later).assertIsNotEnabled()
        assertEquals(0, attempts.get())
        link.performTextClearance()
        link.performTextInput("https://example.test/file.zip")
        onNodeWithText(AppStrings.ui_link_address_invalid).assertDoesNotExist()
        onNodeWithContentDescription(AppStrings.download_manager_start_now).assertIsDisplayed().performClick()
        onNodeWithText(AppStrings.download_manager_operation_failed).performScrollTo().assertIsDisplayed()
        assertNull(admitted.get())
        onNodeWithContentDescription(AppStrings.download_manager_start_now).assertIsDisplayed().performClick()
        waitUntil { requestIds.get().size == 2 }
        assertEquals(requestIds.get()[0], requestIds.get()[1])
        onNodeWithTag("downloadTarget").performScrollTo().performClick()
        onNodeWithText("Fixture target").performClick()
        onNodeWithText(AppStrings.download_manager_start_later).assertIsDisplayed().performClick()
        waitUntil { admitted.get() != null }
        assertEquals("/downloads" to false, admitted.get())
        assertEquals(3, attempts.get())
        assertNotEquals(requestIds.get()[1], requestIds.get()[2])
    }

    @Test
    fun clearedFileNameUsesTheCurrentLinkOnBlurAndSubmission() = runComposeUiTest {
        val submitted = AtomicReference<String?>()
        setContent {
            MaterialTheme {
                DownloadDraft(
                    modifier = Modifier,
                    initialUrl = "https://example.test/assets/design%20notes.zip?version=2",
                    targetPicker = { _, selected ->
                        TextButton(onClick = { selected(target("/downloads")) }) { Text("Fixture target") }
                    },
                    onSubmit = { _, name, _, _, _, _, _ -> submitted.set(name) },
                    onDismiss = {},
                )
            }
        }
        val name = onNodeWithTag("downloadFileName")
        name.performClick().performTextClearance()
        onNodeWithTag("downloadUrl").performClick()
        name.assertTextContains("design notes.zip")
        onNodeWithTag("downloadTarget").performScrollTo().performClick()
        onNodeWithText("Fixture target").performClick()
        name.performScrollTo().performClick().performTextClearance()
        onNodeWithText(AppStrings.download_manager_start_later).performClick()
        waitUntil { submitted.get() != null }
        assertEquals("design notes.zip", submitted.get())
    }

    @Test
    fun rawRequestCanTestConnectionBeforeChoosingDestination() = runComposeUiTest {
        val submissions = AtomicInteger()
        val probes = AtomicInteger()
        val source = AtomicReference<String?>()
        setContent {
            MaterialTheme {
                DownloadDraft(
                    modifier = Modifier,
                    targetPicker = { _, _ -> },
                    onSubmit = { _, _, _, _, _, _, _ -> submissions.incrementAndGet() },
                    onDismiss = {},
                    onTestConnection = { url, options ->
                        assertEquals("session=fixture", options.cookie)
                        assertEquals("fixture", options.headers["user-agent"])
                        source.set(url)
                        check(probes.incrementAndGet() == 1) { "Fixture connection failure" }
                        DownloadConnectionResult(206, 1024)
                    },
                )
            }
        }
        val topBar = onNodeWithTag("downloadTopBar").fetchSemanticsNode().boundsInRoot
        val importAction = onNodeWithTag("downloadImportRequest").assertIsDisplayed()
        val importBounds = importAction.fetchSemanticsNode().boundsInRoot
        val testAction = onNodeWithTag("downloadTestConnection").assertIsNotEnabled()
        val bottomBar = onNodeWithTag("downloadBottomBar").fetchSemanticsNode().boundsInRoot
        val testBounds = testAction.fetchSemanticsNode().boundsInRoot
        assertTrue(importBounds.top >= topBar.top && importBounds.bottom <= topBar.bottom)
        assertTrue(testBounds.top >= bottomBar.top && testBounds.bottom <= bottomBar.bottom)
        importAction.performClick()
        onNodeWithTag("rawDownloadRequestText").performTextInput(
            "GET /file.zip?value=sample HTTP/2\nHost: example.test\nCookie: session=fixture\nUser-Agent: fixture",
        )
        onNodeWithText(AppStrings.download_manager_apply_request).performClick()
        onNodeWithTag("downloadTestConnection").performClick()
        waitUntil { source.get() != null }
        assertEquals("https://example.test/file.zip?value=sample", source.get())
        val snackbar = hasAnyAncestor(hasTestTag("downloadConnectionSnackbar"))
        val status = AppStrings.download_manager_connection_status.format(arg0 = "206")
        val success = AppStrings.download_manager_connection_size.format(arg0 = status, arg1 = 1024L.formatFileSize())
        onNode(snackbar and hasText(success)).assertIsDisplayed()

        testAction.performClick()
        onNode(snackbar and hasText(AppStrings.download_manager_connection_failed)).assertIsDisplayed()
        onNodeWithText(success).assertDoesNotExist()
        assertEquals(0, submissions.get())
    }

    @Test
    fun closingDraftWithoutAdmissionDoesNotQueueDownload() = runComposeUiTest {
        val attempts = AtomicInteger()
        val closed = AtomicInteger()
        setContent {
            MaterialTheme {
                DownloadDraft(
                    modifier = Modifier.width(300.dp),
                    targetPicker = { _, _ -> },
                    onSubmit = { _, _, _, _, _, _, _ -> attempts.incrementAndGet() },
                    onDismiss = { closed.incrementAndGet() },
                )
            }
        }
        onNodeWithTag("downloadUrl").performTextInput("https://example.test/file.zip")
        onNodeWithContentDescription(AppStrings.ui_return).assertIsDisplayed().performClick()
        assertEquals(1, closed.get())
        assertEquals(0, attempts.get())
    }

    @Test
    fun downloadStatusAndActionsFollowTheCurrentPhase() = runComposeUiTest {
        val current = mutableStateOf(UrlDownloadStatus.Running)
        val phase = mutableStateOf(UrlDownloadPhase.Download)
        val requestedAction = AtomicReference<String?>(null)
        setContent {
            MaterialTheme {
                val item = UrlDownloadItem("1", "archive.zip", "/downloads", "Device", FileProtocol.Local, phase.value, current.value)
                DownloadTaskDetails(
                    item = item,
                    progress = UrlDownloadTransferProgress(1024L, 4096L, 4)
                        .takeIf { phase.value == UrlDownloadPhase.Download },
                    primaryAction = downloadPrimaryAction(item, onStart = { requestedAction.set("continue") },
                        onPause = {}, onUpdateSource = {}, onOpen = { requestedAction.set("open") }),
                    onCancel = {},
                    onRestart = { requestedAction.set("restart") },
                    onShowRanges = { requestedAction.set("ranges") },
                )
            }
        }
        onNodeWithText(AppStrings.download_manager_fetching).assertIsDisplayed()
        onNodeWithText(AppStrings.download_manager_segments).performClick()
        assertEquals("ranges", requestedAction.get())

        runOnIdle { current.value = UrlDownloadStatus.NeedsNetwork }
        onNodeWithText(AppStrings.download_manager_needs_network).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
        onNodeWithText(AppStrings.download_manager_resume).performClick()
        assertEquals("continue", requestedAction.get())

        runOnIdle { current.value = UrlDownloadStatus.NeedsRestart }
        onNodeWithText(AppStrings.download_manager_restart).performClick()
        assertEquals("restart", requestedAction.get())

        runOnIdle {
            phase.value = UrlDownloadPhase.Delivery
            current.value = UrlDownloadStatus.Running
        }
        onNodeWithText(AppStrings.download_manager_delivering).assertIsDisplayed()
        onNodeWithText(AppStrings.download_manager_source_verified).assertIsDisplayed()
        onNodeWithText(AppStrings.download_manager_segments).assertDoesNotExist()

        runOnIdle { current.value = UrlDownloadStatus.NeedsVerification }
        onNodeWithText(AppStrings.download_manager_needs_verification).assertIsDisplayed()
        onNodeWithText(AppStrings.download_manager_verify).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_cancel).assertDoesNotExist()

        runOnIdle { current.value = UrlDownloadStatus.Completed }
        onNodeWithText(AppStrings.ui_open).performClick()
        assertEquals("open", requestedAction.get())
    }

    private fun target(path: String): CopyDestination {
        val endpoint = CopyEndpointIdentity("picker", FileEndpointRef(FileProtocol.Local), "local", "/")
        val directory = FileSimpleInfo.pathFileSimpleInfo(path).copy(isDirectory = true)
        return CopyDestination(CopyFileSnapshot(endpoint, directory), path, "Device")
    }
}
