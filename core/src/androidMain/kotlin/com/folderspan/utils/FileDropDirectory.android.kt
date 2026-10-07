package com.folderspan.utils

import java.io.File

internal actual fun isDropDirectoryWritable(path: String): Boolean = File(path).let { it.isDirectory && it.canWrite() }
