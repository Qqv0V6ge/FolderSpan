package com.folderspan.ui.state.file

import com.folderspan.service.http.clipboard.ClipboardUrlDownloadPlatformCapabilities
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadResult
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadState
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadTaskConfig
import com.folderspan.service.http.clipboard.ClipboardUrlDownloader
import com.folderspan.service.http.clipboard.ClipboardUrlDraftConfirmResult
import com.folderspan.service.http.clipboard.ClipboardUrlDraftOpenResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalCoroutinesApi::class)
class ClipboardUrlDownloadCoordinatorTest {
    @AfterTest
    fun cleanup() {
        ExternalReceiveResourceRegistry.clearForTest()
        ExternalReceiveDeskRegistry.clear()
    }

    @Test
    fun requestStartsOnlyAfterConfirmationAndSecondUrlIsRejected() = runTest {
        var requests = 0
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = coordinator(
            dispatcher = dispatcher,
            downloader = object : ClipboardUrlDownloader {
                override suspend fun download(
                    config: ClipboardUrlDownloadTaskConfig,
                    onProgress: suspend (com.folderspan.service.http.clipboard.ClipboardUrlDownloadProgress) -> Unit,
                    onRetry: suspend (Int, Long) -> Unit,
                ): ClipboardUrlDownloadResult {
                    requests++
                    return ClipboardUrlDownloadResult.Failure(
                        error = com.folderspan.service.http.clipboard.ClipboardUrlDownloadError.HttpFailure,
                        rawText = config.rawText,
                        safeReason = "failed",
                    )
                }
            },
        )

        assertEquals(
            ClipboardUrlDraftOpenResult.Opened,
            coordinator.openUrl(URL, URL),
        )
        assertEquals(0, requests)
        assertEquals(
            ClipboardUrlDraftOpenResult.AlreadyRunning,
            coordinator.openUrl("https://second.example/file", "https://second.example/file"),
        )

        val draft = assertIs<ClipboardUrlDownloadState.Configuring>(coordinator.state.value).draft
        assertIs<ClipboardUrlDraftConfirmResult.Confirmed>(coordinator.confirm(draft))
        assertEquals(0, requests)
        advanceUntilIdle()

        assertEquals(1, requests)
        val fallback = assertIs<ClipboardUrlDownloadState.Fallback>(coordinator.state.value)
        assertEquals(URL, fallback.rawText)
        coordinator.teardown()
    }

    @Test
    fun cancellationClearsSensitiveTaskConfiguration() = runTest {
        var activeConfig: ClipboardUrlDownloadTaskConfig? = null
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = coordinator(
            dispatcher = dispatcher,
            downloader = object : ClipboardUrlDownloader {
                override suspend fun download(
                    config: ClipboardUrlDownloadTaskConfig,
                    onProgress: suspend (com.folderspan.service.http.clipboard.ClipboardUrlDownloadProgress) -> Unit,
                    onRetry: suspend (Int, Long) -> Unit,
                ): ClipboardUrlDownloadResult {
                    activeConfig = config
                    awaitCancellation()
                }
            },
        )
        coordinator.openUrl(URL, URL)
        val draft = assertIs<ClipboardUrlDownloadState.Configuring>(coordinator.state.value).draft.copy(
            cookie = "session=secret",
            userAgent = "Agent/1",
        )
        coordinator.confirm(draft)
        testScheduler.runCurrent()
        coordinator.cancel()
        advanceUntilIdle()

        assertIs<ClipboardUrlDownloadState.Cancelled>(coordinator.state.value)
        assertEquals("", activeConfig?.cookie)
        assertEquals("", activeConfig?.userAgent)
        coordinator.teardown()
    }

    private fun coordinator(
        dispatcher: CoroutineDispatcher,
        downloader: ClipboardUrlDownloader,
    ): ClipboardUrlDownloadCoordinator = ClipboardUrlDownloadCoordinator(
        engine = downloader,
        receiveCoordinator = ExternalFileReceiveCoordinator(),
        receivePresenter = object : ExternalReceivePresenter {
            override fun open(batch: ExternalReceiveBatch) = Unit
            override fun teardown() = Unit
        },
        workerScope = CoroutineScope(SupervisorJob() + dispatcher),
        uiDispatcher = dispatcher,
        capabilities = NATIVE,
    )

    private companion object {
        const val URL = "https://example.com/file.bin?secret=1"
        val NATIVE = ClipboardUrlDownloadPlatformCapabilities(
            platformName = "Test",
            canSetCookie = true,
            canSetUserAgent = true,
            canControlAutomaticHeaders = true,
            browserCredentialsOmitted = false,
        )
    }
}
