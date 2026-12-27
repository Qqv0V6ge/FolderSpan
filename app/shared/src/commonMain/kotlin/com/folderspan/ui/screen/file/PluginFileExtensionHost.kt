package com.folderspan.ui.screen.file

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.fileOperationKey
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginRuntimeManager
import com.folderspan.plugin.matchesFileExtension
import com.folderspan.plugin.pluginSelectedFileForExtension
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal val pluginFileListExtensionPoints = listOf(
    "file.badges", "file.columns", "file.thumbnail", "file.views", "file.filters", "file.sorters",
)

internal fun formatPluginFileExtensionValue(value: JsonElement): String? = when (value) {
    JsonNull -> null
    is JsonPrimitive -> value.content.takeIf { it.isNotBlank() }
    else -> value.toString().takeIf { it != "{}" && it != "[]" }
}.orEmpty().takeIf { it.isNotBlank() && it.length <= 256 && it.none(Char::isISOControl) }

/** Fetches all visible rows in one bounded request per signed target. */
internal suspend fun loadPluginFileExtensionLabels(
    repository: PluginRepository,
    runtime: PluginRuntimeManager,
    files: List<FileSimpleInfo>,
    revision: Long,
    language: String,
): Map<String, List<FileListExtensionLabel>> {
    if (files.isEmpty()) return emptyMap()
    val selection = files.take(64).map(::pluginSelectedFileForExtension)
    val labels = linkedMapOf<String, MutableList<FileListExtensionLabel>>()
    val plugins = repository.plugins.value.values.filter { it.enabled }
    for (plugin in plugins) {
        for (point in pluginFileListExtensionPoints) {
            for (target in plugin.extensions.targets[point].orEmpty()) {
                val eligibleIndexes = files.take(64).mapIndexedNotNull { index, file ->
                    index.takeIf { plugin.matchesFileExtension(file, target.`when`) }
                }.toSet()
                if (eligibleIndexes.isEmpty()) continue
                val result = runCatching {
                    runtime.invokeFileExtensionBatch(plugin, target, selection, revision, language)
                }.getOrNull() ?: continue
                result["items"]?.jsonArray.orEmpty().forEach { item ->
                    val index = item.jsonObject["index"]?.jsonPrimitive?.intOrNull ?: return@forEach
                    if (index !in eligibleIndexes) return@forEach
                    val value = formatPluginFileExtensionValue(item.jsonObject["value"] ?: JsonNull) ?: return@forEach
                    val file = files.getOrNull(index) ?: return@forEach
                    labels.getOrPut(file.fileOperationKey()) { mutableListOf() } +=
                        FileListExtensionLabel(plugin.manifest.id, target.id, point, value, item.jsonObject["value"] ?: JsonNull)
                }
            }
        }
    }
    return labels
}

