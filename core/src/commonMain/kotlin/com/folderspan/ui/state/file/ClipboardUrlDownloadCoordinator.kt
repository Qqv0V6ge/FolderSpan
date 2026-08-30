package com.folderspan.ui.state.file

import com.folderspan.service.http.clipboard.ClipboardUrlDownloadDraft
import com.folderspan.service.http.clipboard.ClipboardUrlDownloader
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadError
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadPlatformCapabilities
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadResult
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadState
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadStateMachine
import com.folderspan.service.http.clipboard.ClipboardUrlDraftConfirmResult
import com.folderspan.service.http.clipboard.ClipboardUrlDraftOpenResult
import com.folderspan.service.http.clipboard.clipboardUrlDownloadPlatformCapabilities
import com.folderspan.service.http.clipboard.clipboardUrlTargetSummary
import com.folderspan.service.http.clipboard.defaultClipboardUrlUserAgent
import com.folderspan.ui.state.main.TaskRuntimeStoreLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import strings.AppStrings

class ClipboardUrlDownloadCoordinator(
    private val engine: ClipboardUrlDownloader,
    private val receiveCoordinator: ExternalFileReceiveCoordinator,
    private val receivePresenter: ExternalReceivePresenter,
    private val workerScope: CoroutineScope,
    private val uiDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val capabilities: ClipboardUrlDownloadPlatformCapabilities =
        clipboardUrlDownloadPlatformCapabilities,
    private val stateMachine: ClipboardUrlDownloadStateMachine = ClipboardUrlDownloadStateMachine(),
) {
    private val lock = TaskRuntimeStoreLock()
    private var activeJob: Job? = null
    private var generation = 0L

    val state = stateMachine.state

    fun openUrl(rawText: String, url: String): ClipboardUrlDraftOpenResult = withLock {
        stateMachine.openDraft(
            ClipboardUrlDownloadDraft(
                rawText = rawText,
                url = url,
                targetSummary = clipboardUrlTargetSummary(url),
                userAgent = defaultClipboardUrlUserAgent(capabilities = capabilities),
                capabilities = capabilities,
            )
        )
    }

    fun showContent(rawText: String): ClipboardUrlDraftOpenResult = withLock {
        if (stateMachine.state.value.isActive()) return@withLock ClipboardUrlDraftOpenResult.AlreadyRunning
        stateMachine.fallback(rawText = rawText, error = null)
        ClipboardUrlDraftOpenResult.Opened
    }

    fun confirm(draft: ClipboardUrlDownloadDraft): ClipboardUrlDraftConfirmResult {
        val result = withLock { stateMachine.confirm(draft) }
        if (result !is ClipboardUrlDraftConfirmResult.Confirmed) return result

        lateinit var job: Job
        val taskGeneration = withLock {
            generation += 1
            val currentGeneration = generation
            job = workerScope.launch(start = CoroutineStart.LAZY) {
                runDownload(currentGeneration, result)
            }
            activeJob = job
            currentGeneration
        }
        job.start()
        check(taskGeneration > 0L)
        return result
    }

    fun cancel() {
        withLock {
            generation += 1
            activeJob?.cancel()
            activeJob = null
            stateMachine.cancel()
        }
    }

    fun dismiss() {
        val active = withLock { stateMachine.state.value.isActive() }
        if (active) cancel() else withLock { stateMachine.dismiss() }
    }

    fun teardown() {
        cancel()
        receivePresenter.teardown()
        receiveCoordinator.teardown()
        workerScope.cancel()
    }

    private suspend fun runDownload(
        taskGeneration: Long,
        confirmed: ClipboardUrlDraftConfirmResult.Confirmed,
    ) {
        try {
            val result = engine.download(
                config = confirmed.config,
                onProgress = { progress ->
                    withContext(uiDispatcher) {
                        ifCurrent(taskGeneration) { stateMachine.downloading(progress) }
                    }
                },
                onRetry = { attempt, delayMillis ->
                    withContext(uiDispatcher) {
                        ifCurrent(taskGeneration) { stateMachine.retryWaiting(attempt, delayMillis) }
                    }
                },
            )
            withContext(uiDispatcher) {
                ifCurrent(taskGeneration) {
                    when (result) {
                        is ClipboardUrlDownloadResult.Success -> deliver(result, confirmed.config.rawText)
                        is ClipboardUrlDownloadResult.Failure -> stateMachine.fallback(
                            rawText = result.rawText,
                            error = result.error,
                            safeReason = result.safeReason,
                        )
                    }
                    activeJob = null
                }
            }
        } catch (error: CancellationException) {
            withContext(NonCancellable + uiDispatcher) {
                ifCurrent(taskGeneration) {
                    stateMachine.cancel()
                    activeJob = null
                }
            }
        } catch (_: Throwable) {
            withContext(NonCancellable + uiDispatcher) {
                ifCurrent(taskGeneration) {
                    stateMachine.fallback(
                        rawText = confirmed.config.rawText,
                        error = ClipboardUrlDownloadError.Unknown,
                        safeReason = AppStrings.ui_download_task_failed,
                    )
                    activeJob = null
                }
            }
        }
    }

    private fun deliver(result: ClipboardUrlDownloadResult.Success, rawText: String) {
        val batch = result.staged.toExternalReceiveBatch()
        val submit = receiveCoordinator.submit(batch)
        val accepted = submit.failure == null && submit.acceptedCount > 0
        if (!accepted) {
            stateMachine.fallback(
                rawText = rawText,
                error = ClipboardUrlDownloadError.StagingFailure,
                safeReason = AppStrings.ui_download_completed_but_the_temporary_file_cannot_be_opened,
            )
            return
        }
        val acceptedBatch = requireNotNull(receiveCoordinator.currentBatch.value)
        runCatching { receivePresenter.open(acceptedBatch) }
            .onSuccess { stateMachine.succeeded(result.staged.displayName, result.staged.size) }
            .onFailure {
                receiveCoordinator.releaseCurrent()
                stateMachine.fallback(
                    rawText = rawText,
                    error = ClipboardUrlDownloadError.StagingFailure,
                    safeReason = AppStrings.ui_download_completed_but_the_temporary_file_cannot_be_opened,
                )
            }
    }

    private fun ifCurrent(taskGeneration: Long, block: () -> Unit) = withLock {
        if (generation == taskGeneration) block()
    }

    private inline fun <T> withLock(block: () -> T): T {
        lock.lock()
        return try {
            block()
        } finally {
            lock.unlock()
        }
    }
}

private fun ClipboardUrlDownloadState.isActive(): Boolean = when (this) {
    is ClipboardUrlDownloadState.Configuring,
    is ClipboardUrlDownloadState.Inspecting,
    is ClipboardUrlDownloadState.Downloading,
    is ClipboardUrlDownloadState.RetryWaiting -> true

    ClipboardUrlDownloadState.Idle,
    is ClipboardUrlDownloadState.Succeeded,
    is ClipboardUrlDownloadState.Fallback,
    ClipboardUrlDownloadState.Cancelled -> false
}
