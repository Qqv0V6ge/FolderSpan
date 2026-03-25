package app.filemanager.utils

import android.content.Context
import android.os.PowerManager
import app.filemanager.androidContext

actual object FileIoWakeLock {
    private val stateLock = Any()
    private var refCount = 0
    private var wakeLock: PowerManager.WakeLock? = null

    actual fun acquire(reason: String): FileIoWakeLockHandle {
        synchronized(stateLock) {
            refCount++
            if (wakeLock?.isHeld != true) {
                runCatching {
                    val context = androidContext().applicationContext
                    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                    wakeLock = powerManager.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "FileManager:FileIo"
                    ).apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }.onSuccess {
                    LogKit.d("FileIoWakeLock Android 已启用，reason=$reason, refCount=$refCount")
                }.onFailure { error ->
                    LogKit.w("FileIoWakeLock Android 启用失败，降级执行，reason=$reason", error)
                }
            } else {
                LogKit.d("FileIoWakeLock Android 引用增加，reason=$reason, refCount=$refCount")
            }
        }
        return AndroidFileIoWakeLockHandle()
    }

    private fun releaseInternal() {
        synchronized(stateLock) {
            if (refCount <= 0) return
            refCount--
            if (refCount > 0) {
                LogKit.d("FileIoWakeLock Android 引用减少，remaining=$refCount")
                return
            }
            runCatching {
                wakeLock?.let { item ->
                    if (item.isHeld) {
                        item.release()
                    }
                }
                wakeLock = null
                LogKit.d("FileIoWakeLock Android 已释放")
            }.onFailure { error ->
                wakeLock = null
                LogKit.w("FileIoWakeLock Android 释放失败", error)
            }
        }
    }

    private class AndroidFileIoWakeLockHandle : FileIoWakeLockHandle {
        private var released = false

        override fun release() {
            if (released) return
            released = true
            releaseInternal()
        }
    }
}
