package app.filemanager.ui.state.main

internal actual class TaskRuntimeStoreLock actual constructor() {
    actual fun lock() = Unit

    actual fun unlock() = Unit
}
