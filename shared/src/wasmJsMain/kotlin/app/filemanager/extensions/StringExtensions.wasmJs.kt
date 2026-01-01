package app.filemanager.extensions

actual fun String.parsePath(): List<String> =
    split('/', '\\')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
