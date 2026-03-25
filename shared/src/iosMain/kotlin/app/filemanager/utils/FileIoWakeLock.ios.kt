package app.filemanager.utils

import platform.Foundation.NSLock
import platform.UIKit.UIApplication
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

actual object FileIoWakeLock {
    private val stateLock = NSLock()
    private var refCount = 0

    actual fun acquire(reason: String): FileIoWakeLockHandle {
        stateLock.lock()
        try {
            refCount++
            if (refCount == 1) {
                runCatching {
                    runOnMainThread {
                        UIApplication.sharedApplication.idleTimerDisabled = true
                    }
                    LogKit.d("FileIoWakeLock iOS 已启用，reason=$reason, refCount=$refCount")
                }.onFailure { error ->
                    LogKit.w("FileIoWakeLock iOS 启用失败，降级执行，reason=$reason", error)
                }
            } else {
                LogKit.d("FileIoWakeLock iOS 引用增加，reason=$reason, refCount=$refCount")
            }
        } finally {
            stateLock.unlock()
        }
        return IosFileIoWakeLockHandle()
    }

    private fun releaseInternal() {
        stateLock.lock()
        try {
            if (refCount <= 0) return
            refCount--
            if (refCount > 0) {
                LogKit.d("FileIoWakeLock iOS 引用减少，remaining=$refCount")
                return
            }
            runCatching {
                runOnMainThread {
                    UIApplication.sharedApplication.idleTimerDisabled = false
                }
                LogKit.d("FileIoWakeLock iOS 已释放")
            }.onFailure { error ->
                LogKit.w("FileIoWakeLock iOS 释放失败", error)
            }
        } finally {
            stateLock.unlock()
        }
    }

    private class IosFileIoWakeLockHandle : FileIoWakeLockHandle {
        private var released = false

        override fun release() {
            if (released) return
            released = true
            releaseInternal()
        }
    }
}

private fun runOnMainThread(block: () -> Unit) {
    dispatch_async(dispatch_get_main_queue()) {
        block()
    }
}
