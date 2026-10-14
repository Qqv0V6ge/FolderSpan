package com.folderspan.pro.data.repository

import com.folderspan.currentOsName

internal actual fun marketplacePlatform(): String = currentOsName().lowercase().let {
    when {
        it.contains("mac") || it.contains("darwin") -> "mac"
        it.contains("win") -> "windows"
        else -> "linux"
    }
}
