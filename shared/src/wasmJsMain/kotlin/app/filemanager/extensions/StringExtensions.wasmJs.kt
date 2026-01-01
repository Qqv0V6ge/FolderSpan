package app.filemanager.extensions

internal actual fun String.parsePath(): List<String> =
    split('/', '\\')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
