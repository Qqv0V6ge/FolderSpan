package com.folderspan.ui.screen.file

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.fileOperationKey
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal data class FileListExtensionLabel(
    val pluginId: String,
    val targetId: String,
    val point: String,
    val text: String,
    val value: JsonElement,
)

internal typealias PluginFileExtensionLabel = FileListExtensionLabel

private fun filterValue(value: JsonElement): Boolean? = when (value) {
    is JsonPrimitive -> value.booleanOrNull
    else -> (value as? JsonObject)?.get("visible")?.jsonPrimitive?.booleanOrNull
        ?: (value as? JsonObject)?.get("include")?.jsonPrimitive?.booleanOrNull
}

private fun sortValue(value: JsonElement): String? = when (value) {
    is JsonPrimitive -> value.content
    is JsonObject -> value["value"]?.jsonPrimitive?.contentOrNull
        ?: value["key"]?.jsonPrimitive?.contentOrNull
    else -> null
}

internal fun applyPluginFileListExtensions(
    files: List<FileSimpleInfo>,
    labels: Map<String, List<FileListExtensionLabel>>,
): List<FileSimpleInfo> {
    val filtered = files.filter { file ->
        labels[file.fileOperationKey()].orEmpty().filter { it.point == "file.filters" }
            .sortedWith(compareBy({ it.pluginId }, { it.targetId }))
            .all { filterValue(it.value) != false }
    }
    val indexed = filtered.mapIndexed { index, file ->
        val sorter = labels[file.fileOperationKey()].orEmpty().filter { it.point == "file.sorters" }
            .sortedWith(compareBy({ it.pluginId }, { it.targetId })).firstOrNull()
        Triple(index, file, sorter?.let { sortValue(it.value) })
    }
    return if (indexed.any { it.third != null }) indexed.sortedWith(
        compareBy<Triple<Int, FileSimpleInfo, String?>>({ it.third == null }, { it.third ?: "" }, { it.first }),
    ).map { it.second } else filtered
}
