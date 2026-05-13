package app.filemanager.ui.state.main

import platform.Foundation.NSLock

internal actual class TaskRuntimeStoreLock actual constructor() {
    private val delegate = NSLock()

    actual fun lock() {
        delegate.lock()
    }

    actual fun unlock() {
        delegate.unlock()
    }
}
