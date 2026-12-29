package com.folderspan.ui.state.file

import com.folderspan.service.http.clipboard.ClipboardUrlDownloadEngine
import com.folderspan.service.http.clipboard.ClipboardBackgroundRangeFiles
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadError
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadResult
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadTaskConfig
import com.folderspan.service.http.clipboard.clipboardUrlDownloadPlatformCapabilities
import com.folderspan.service.http.clipboard.defaultClipboardUrlUserAgent

internal suspend fun UrlDownloadExecution.fetchSource(engine: ClipboardUrlDownloadEngine,
    backgroundFiles: ClipboardBackgroundRangeFiles? = null): UrlDownloadAction {
    require(record.phase == UrlDownloadPhase.Download)
    val input = source ?: return UrlDownloadAction.WaitForSource
    return when (val result = engine.download(
        input.toTaskConfig(record.mcpLease?.let { lease ->
            { target ->
                check(target.downloadOrigin() == lease.boundOrigin)
                checkAccess(record.destination.fileName)
            }
        }),
        rangeStore,
        onProgress = reportSourceProgress,
        backgroundFiles = backgroundFiles.takeIf { record.mcpLease == null },
    )) {
        is ClipboardUrlDownloadResult.Success -> {
            rangeStore.retainArtifact(result.staged)
            UrlDownloadAction.SourceVerified
        }
        is ClipboardUrlDownloadResult.Failure -> when (result.error) {
            ClipboardUrlDownloadError.AuthenticationRequired -> UrlDownloadAction.WaitForSource
            ClipboardUrlDownloadError.TransportInterrupted, ClipboardUrlDownloadError.ReadTimeout ->
                UrlDownloadAction.WaitForNetwork
            ClipboardUrlDownloadError.RangeRejected, ClipboardUrlDownloadError.ResponseChanged ->
                UrlDownloadAction.RequireRestart
            else -> UrlDownloadAction.Fail
        }
    }
}

internal fun UrlDownloadSource.toTaskConfig(
    beforeRequest: (suspend (io.ktor.http.Url) -> Unit)? = null,
): ClipboardUrlDownloadTaskConfig {
    val capabilities = clipboardUrlDownloadPlatformCapabilities
    return ClipboardUrlDownloadTaskConfig(
        url = url,
        rawText = "",
        retries = 2,
        cookie = cookie,
        userAgent = userAgent.ifBlank { defaultClipboardUrlUserAgent(capabilities = capabilities) },
        automaticHeaders = true,
        threads = connections,
        capabilities = capabilities,
        authorization = authorization,
        headers = headers,
        beforeRequest = beforeRequest,
    )
}
