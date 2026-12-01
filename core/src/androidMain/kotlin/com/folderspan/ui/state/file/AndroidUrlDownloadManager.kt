package com.folderspan.ui.state.file

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import com.folderspan.androidContext
import com.folderspan.service.http.clipboard.ClipboardBackgroundRangeFiles
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import strings.AppStrings

internal const val DOWNLOAD_JOB_GENERATION = "generation"
internal const val DOWNLOAD_NOTIFICATION_ID = 0x465344
internal const val OPEN_DOWNLOAD_MANAGER = "com.folderspan.action.OPEN_DOWNLOAD_MANAGER"
private const val DOWNLOAD_CHANNEL = "url_downloads"

internal actual fun platformBackgroundRangeFiles(execution: UrlDownloadExecution): ClipboardBackgroundRangeFiles? = null

internal actual fun withPlatformDownloadExecution(manager: UrlDownloadManager, queue: UrlDownloadQueue): UrlDownloadManager =
    AndroidUrlDownloadManager(manager, queue, androidContext()).also {
        AndroidUrlDownloadManager.current = it
        queue.executionPolicy = it
    }

internal class AndroidUrlDownloadManager(
    private val delegate: UrlDownloadManager,
    private val queue: UrlDownloadQueue,
    private val context: Context,
) : UrlDownloadManager by delegate, UrlDownloadExecutionPolicy {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    private var generation = 0L
    private var ready: CompletableDeferred<Unit>? = null
    private var finishExecution: (() -> Unit)? = null

    init {
        scope.launch {
            combine(delegate.tasks, queue.executing) { tasks, executing -> tasks to executing }.collect {
                mutex.withLock {
                    // Re-read after taking the lock because a new user action may have started work.
                    if (idle()) release()
                }
            }
        }
        scope.launch {
            queue.executing.collectLatest { executing ->
                if (executing) {
                    while (true) {
                        delay(1000)
                        if (ready?.isCompleted == true && finishExecution != null) {
                            context.getSystemService(NotificationManager::class.java).notify(
                                DOWNLOAD_NOTIFICATION_ID, notification(delegate.tasks.first().firstOrNull { it.isExecuting() }),
                            )
                        }
                    }
                }
            }
        }
    }

    // The system job owns transfers after the activity and its Compose effects disappear.
    override suspend fun onClientClosed() {}

    override suspend fun pauseAll() = withContext(Dispatchers.Main.immediate) {
        mutex.withLock {
            try { delegate.pauseAll() } finally { release() }
        }
    }

    override suspend fun <T> run(action: suspend () -> T): T = withContext(Dispatchers.Main.immediate) {
        mutex.withLock {
            check(SettingsUtils.isWelcomeAgreementAccepted()) { AppStrings.download_manager_operation_failed }
            try {
                if (ready == null) requestExecution()
                withTimeout(15_000) { checkNotNull(ready).await() }
                action()
            } finally {
                withContext(NonCancellable) {
                    if (idle()) release()
                }
            }
        }
    }

    private suspend fun idle(): Boolean = !queue.executing.value && delegate.tasks.first().none { it.isExecuting() }

    private fun requestExecution() {
        generation++
        ready = CompletableDeferred()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val job = JobInfo.Builder(1, ComponentName(context, UrlDownloadJobService::class.java))
                    .setUserInitiated(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setExtras(PersistableBundle().apply { putLong(DOWNLOAD_JOB_GENERATION, generation) })
                    .build()
                check(scheduler().schedule(job) == JobScheduler.RESULT_SUCCESS) {
                    AppStrings.download_manager_operation_failed
                }
            } else {
                context.startForegroundService(Intent(context, UrlDownloadForegroundService::class.java).apply {
                    putExtra(DOWNLOAD_JOB_GENERATION, generation)
                })
            }
        } catch (error: Exception) {
            release()
            throw error
        }
    }

    internal fun attach(token: Long, finish: () -> Unit): Boolean {
        val pending = ready ?: return false
        if (token != generation || pending.isCompleted) return false
        finishExecution = finish
        pending.complete(Unit)
        return true
    }

    internal fun stopped(token: Long) {
        if (token != generation || ready == null) return
        ready?.completeExceptionally(IllegalStateException(AppStrings.download_manager_operation_failed))
        scope.launch {
            mutex.withLock {
                if (token == generation) {
                    try { delegate.pauseAll() } finally { release() }
                }
            }
        }
    }

    private fun release() {
        if (ready == null) return
        ready = null
        val finish = finishExecution
        finishExecution = null
        if (Build.VERSION.SDK_INT >= 34) scheduler().cancel(1)
        else context.stopService(Intent(context, UrlDownloadForegroundService::class.java))
        finish?.invoke()
        context.getSystemService(NotificationManager::class.java).cancel(DOWNLOAD_NOTIFICATION_ID)
    }

    private fun scheduler(): JobScheduler = context.getSystemService(JobScheduler::class.java)
        .forNamespace("folderspan.downloads")

    internal fun notification(item: UrlDownloadItem? = null): Notification {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(
            DOWNLOAD_CHANNEL, AppStrings.download_manager_title, NotificationManager.IMPORTANCE_LOW,
        ))
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pendingIntent = launch?.let {
            it.action = OPEN_DOWNLOAD_MANAGER
            PendingIntent.getActivity(context, DOWNLOAD_NOTIFICATION_ID, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val progress = item?.let { delegate.progress(it.id) }
        val text = if (item?.phase == UrlDownloadPhase.Delivery) AppStrings.download_manager_delivering
            else AppStrings.download_manager_fetching
        return Notification.Builder(context, DOWNLOAD_CHANNEL)
            .setContentTitle(AppStrings.download_manager_title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress?.fraction?.let { (it * 100).toInt() } ?: 0, progress?.fraction == null)
            .build()
    }

    companion object {
        internal var current: AndroidUrlDownloadManager? = null
    }
}

private fun UrlDownloadItem.isExecuting(): Boolean = status == UrlDownloadStatus.Queued ||
    status == UrlDownloadStatus.Running || status == UrlDownloadStatus.Publishing
