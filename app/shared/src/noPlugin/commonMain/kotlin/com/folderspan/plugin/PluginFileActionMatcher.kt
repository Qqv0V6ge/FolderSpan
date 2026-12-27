package com.folderspan.plugin

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun pluginSelectedFileForExtension(file: FileSimpleInfo) = buildJsonObject {
    put("ref", buildJsonObject {
        put("endpoint", if (file.protocol == FileProtocol.Local) "local" else "${file.protocol.name.lowercase()}:${file.protocolId}")
        put("path", file.path)
    })
    put("name", file.name)
    put("isDirectory", file.isDirectory)
    put("size", file.size)
    put("updatedAt", file.updatedDate)
}
