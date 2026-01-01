package app.filemanager.extensions

internal actual fun Throwable.classNames(): List<String> = listOf(toString())
