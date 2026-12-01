@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.folderspan.ui.state.file

import com.folderspan.service.http.clipboard.ClipboardBackgroundRangeFiles
import com.folderspan.service.http.clipboard.ClipboardByteRange
import com.folderspan.service.http.clipboard.ClipboardRangeValidator
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadTaskConfig
import com.folderspan.service.http.clipboard.UrlDownloadRepresentation
import com.folderspan.service.http.clipboard.UrlDownloadRepresentationChanged
import com.folderspan.service.http.clipboard.clipboardRangeValidator
import com.folderspan.service.http.clipboard.parseClipboardContentRange
import com.folderspan.service.network.StorageContentFileProtection
import com.folderspan.utils.PrivateFileStorage
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.use
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDownloadDelegateProtocol
import platform.Foundation.NSURLSessionDownloadTask
import platform.Foundation.NSURLSessionTask
import platform.Foundation.setValue
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val SESSION_ID = "com.folderspan.url-download.ranges"
private val iosRangeSession by lazy { IosRangeSession() }

/** The AppDelegate reattaches URLSession when iOS wakes the app to deliver pending results. */
fun handleIosBackgroundDownloadEvents(identifier: String, completion: () -> Unit) {
    if (identifier != SESSION_ID) {
        completion()
        return
    }
    iosRangeSession.beginEvents(completion)
}

internal actual fun platformBackgroundRangeFiles(execution: UrlDownloadExecution): ClipboardBackgroundRangeFiles? =
    IosBackgroundRangeFiles(execution.record.id, execution.record.sourceRevision.orEmpty())

private class IosBackgroundRangeFiles(private val id: Long, private val revision: String) : ClipboardBackgroundRangeFiles {
    // Background URLSession follows redirects itself. Never give it an authorization header or a signed query.
    override fun canTransfer(config: ClipboardUrlDownloadTaskConfig, finalUrl: String): Boolean =
        config.cookie.isBlank() && config.authorization.isBlank() && config.customHeaders.isEmpty() && finalUrl.startsWith("https://") &&
            '?' !in finalUrl && '#' !in finalUrl && config.url == finalUrl

    override suspend fun fetch(url: String, representation: UrlDownloadRepresentation, validator: ClipboardRangeValidator,
        range: ClipboardByteRange, onProgress: suspend (Long) -> Unit): Path = coroutineScope {
        val expected = IosRangeReceipt(id, revision, representation, range.first, range.last)
        val updates = Channel<Long>(Channel.CONFLATED)
        launch { for (bytes in updates) onProgress(bytes) }
        try {
            withContext(Dispatchers.Main) {
                iosRangeSession.fetch(expected, url, validator.headerValue) { updates.trySend(it) }
            }
        } finally {
            updates.close()
        }
    }
}

@Serializable
private data class IosRangeReceipt(
    val id: Long,
    val revision: String,
    val representation: UrlDownloadRepresentation,
    val first: Long,
    val last: Long,
) {
    val length: Long get() = last - first + 1
    val path: Path get() {
        require(id > 0 && first >= 0 && last >= first && last < representation.size)
        val workspace = PrivateFileStorage.getAppPath().toPath() / "url-downloads" / id.toString()
        val key = Json.encodeToString(this).encodeUtf8().sha256().hex()
        return workspace / "ios-background" / "$key.part"
    }
}

private class IosRangeSession : NSObject(), NSURLSessionDownloadDelegateProtocol {
    private val files = FileSystem.SYSTEM
    private data class Waiter(val continuation: CancellableContinuation<Path>, val progress: (Long) -> Unit)
    private val waiters = mutableMapOf<IosRangeReceipt, Waiter>()
    private val rejected = mutableSetOf<ULong>()
    private val session by lazy {
        val config = NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(SESSION_ID).apply {
            HTTPShouldSetCookies = false
            HTTPCookieStorage = null
            URLCredentialStorage = null
            URLCache = null
            connectionProxyDictionary = emptyMap<Any?, Any?>()
            requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
            sessionSendsLaunchEvents = true
            timeoutIntervalForResource = 1_800.0
        }
        NSURLSession.sessionWithConfiguration(config, this, NSOperationQueue.mainQueue)
    }
    private var eventsCompletion: (() -> Unit)? = null

    fun beginEvents(completion: () -> Unit) {
        eventsCompletion = completion
        session.getAllTasksWithCompletionHandler { }
    }

    suspend fun fetch(expected: IosRangeReceipt, url: String, ifRange: String, progress: (Long) -> Unit): Path {
        val path = expected.path
        if (files.metadataOrNull(path)?.size == expected.length) return path
        return suspendCancellableCoroutine { continuation ->
            val description = Json.encodeToString(expected)
            val waiter = Waiter(continuation, progress)
            waiters[expected] = waiter
            continuation.invokeOnCancellation {
                dispatch_async(dispatch_get_main_queue()) {
                    if (waiters[expected] === waiter) {
                        waiters.remove(expected)
                        session.getAllTasksWithCompletionHandler { tasks ->
                            tasks.orEmpty().filterIsInstance<NSURLSessionTask>().filter { it.taskDescription == description }
                                .forEach(NSURLSessionTask::cancel)
                        }
                    }
                }
            }
            session.getAllTasksWithCompletionHandler { tasks ->
                if (!continuation.isActive) return@getAllTasksWithCompletionHandler
                if (files.metadataOrNull(path)?.size == expected.length) {
                    waiters.remove(expected)?.continuation?.resume(path)
                    return@getAllTasksWithCompletionHandler
                }
                if (tasks.orEmpty().filterIsInstance<NSURLSessionTask>().any { it.taskDescription == description }) {
                    return@getAllTasksWithCompletionHandler
                }
                val request = NSMutableURLRequest.requestWithURL(checkNotNull(NSURL.URLWithString(url))).apply {
                    setValue("bytes=${expected.first}-${expected.last}", forHTTPHeaderField = "Range")
                    setValue(ifRange, forHTTPHeaderField = "If-Range")
                    setValue("identity", forHTTPHeaderField = "Accept-Encoding")
                }
                session.downloadTaskWithRequest(request).apply { taskDescription = description; resume() }
            }
        }
    }

    override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask, didWriteData: Long,
        totalBytesWritten: Long, totalBytesExpectedToWrite: Long) {
        val expected = receipt(downloadTask) ?: return
        if (totalBytesWritten > expected.length || totalBytesExpectedToWrite > expected.length) {
            rejected.add(downloadTask.taskIdentifier.toULong())
            downloadTask.cancel()
        } else {
            waiters[expected]?.progress?.invoke(totalBytesWritten.coerceAtLeast(0))
        }
    }

    override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask, didFinishDownloadingToURL: NSURL) {
        val expected = receipt(downloadTask) ?: return
        val response = downloadTask.response as? NSHTTPURLResponse ?: return
        val actual = parseClipboardContentRange(response.header("Content-Range"))
        val validator = clipboardRangeValidator(response.header("ETag"), null)
        val resource = response.URL?.absoluteString ?: return
        if (response.statusCode != 206L || actual == null || validator == null || actual.first != expected.first || actual.last != expected.last ||
            expected.representation != UrlDownloadRepresentation.from(resource, validator, actual.total) ||
            response.header("Content-Encoding")?.equals("identity", ignoreCase = true) == false
        ) {
            if (response.statusCode < 400 || response.statusCode == 416L) rejected.add(downloadTask.taskIdentifier.toULong())
            return
        }
        val source = didFinishDownloadingToURL.path?.toPath() ?: return
        val path = expected.path
        runCatching {
            val directory = checkNotNull(path.parent)
            check(files.metadataOrNull(checkNotNull(directory.parent))?.isDirectory == true)
            if (files.metadata(source).size != expected.length) return
            StorageContentFileProtection.createPrivateDirectory(directory)
            StorageContentFileProtection.restrictOwnerOnly(source, directory = false)
            files.openReadWrite(source, mustExist = true).use { it.flush() }
            files.atomicMove(source, path)
        }
    }

    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
        val changed = rejected.remove(task.taskIdentifier.toULong())
        val expected = receipt(task) ?: return
        val continuation = waiters.remove(expected)?.continuation ?: return
        val path = expected.path
        if (didCompleteWithError == null && files.metadataOrNull(path)?.size == expected.length) {
            continuation.resume(path)
        } else if (changed) {
            continuation.resumeWithException(UrlDownloadRepresentationChanged())
        } else {
            continuation.resumeWithException(IOException("The background range could not be verified"))
        }
    }

    override fun URLSessionDidFinishEventsForBackgroundURLSession(session: NSURLSession) {
        val completion = eventsCompletion
        eventsCompletion = null
        completion?.invoke()
    }

    private fun receipt(task: NSURLSessionTask): IosRangeReceipt? = task.taskDescription?.let { description ->
        runCatching { Json.decodeFromString<IosRangeReceipt>(description).also { it.path } }.getOrNull()
    }

    private fun NSHTTPURLResponse.header(name: String): String? = allHeaderFields.entries.firstOrNull {
        (it.key as? String)?.equals(name, ignoreCase = true) == true
    }?.value as? String
}
