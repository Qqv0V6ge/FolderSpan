package app.filemanager.extensions

actual fun Throwable.classNames(): List<String> = listOf(toString())
