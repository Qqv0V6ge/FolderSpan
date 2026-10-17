package com.folderspan.pro.data.remote.api

import io.ktor.http.encodeURLPathPart

internal fun String.pluginPathSegment(): String {
    require(isNotBlank() && this != "." && this != ".." && none { it.isISOControl() || it == '/' || it == '\\' })
    return encodeURLPathPart()
}
