package com.folderspan.ui.state.file

import android.app.Service
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager

class UrlDownloadJobService : JobService() {
    private var running: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val downloads = AndroidUrlDownloadManager.current ?: return false
        if (!downloads.attach(params.extras.getLong(DOWNLOAD_JOB_GENERATION)) {
            running = null
            jobFinished(params, false)
        }) return false
        running = params
        setNotification(params, DOWNLOAD_NOTIFICATION_ID, downloads.notification(), JOB_END_NOTIFICATION_POLICY_REMOVE)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running = null
        AndroidUrlDownloadManager.current?.stopped(params.extras.getLong(DOWNLOAD_JOB_GENERATION))
        return false
    }

    override fun onDestroy() {
        running?.let { AndroidUrlDownloadManager.current?.stopped(it.extras.getLong(DOWNLOAD_JOB_GENERATION)) }
        super.onDestroy()
    }
}

class UrlDownloadForegroundService : Service() {
    private var generation = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val downloads = AndroidUrlDownloadManager.current
        if (intent == null || downloads == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        generation = intent.getLongExtra(DOWNLOAD_JOB_GENERATION, 0)
        startForeground(DOWNLOAD_NOTIFICATION_ID, downloads.notification())
        if (downloads.attach(generation) { stopSelf() }) {
            wakeLock = getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "FolderSpan:UrlDownload",
            ).apply { acquire() }
        } else stopSelf()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        AndroidUrlDownloadManager.current?.stopped(generation)
        super.onDestroy()
    }
}
