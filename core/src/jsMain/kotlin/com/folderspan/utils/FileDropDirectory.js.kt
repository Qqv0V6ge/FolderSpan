package com.folderspan.utils

internal actual fun isDropDirectoryWritable(path: String): Boolean = WebInMemoryFileStore.exists(path)
