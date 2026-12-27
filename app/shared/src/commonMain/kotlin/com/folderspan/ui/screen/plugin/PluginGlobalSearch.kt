package com.folderspan.ui.screen.main

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.InstalledPlugin
import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginRuntimeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.compose.koinInject
import strings.AppStrings

internal data class PluginGlobalSearchItem(
    val pluginId: String,
    val providerId: String,
    val title: String,
    val subtitle: String?,
)

internal data class PluginGlobalSearchPage(
    val items: List<PluginGlobalSearchItem>,
    val nextCursor: String?,
)

internal fun parsePluginGlobalSearchPage(
    pluginId: String,
    providerId: String,
    value: JsonElement,
): PluginGlobalSearchPage {
    val objectValue = value as? JsonObject
    val entries = when (value) {
        is JsonArray -> value
        is JsonObject -> (value["items"] as? JsonArray) ?: JsonArray(listOf(value))
        else -> JsonArray(emptyList())
    }
    val items = entries.mapNotNull { entry ->
        val item = entry as? JsonObject ?: return@mapNotNull null
        val title = listOf("title", "name", "label", "path")
            .firstNotNullOfOrNull { key ->
                (item[key] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank)
            } ?: return@mapNotNull null
        val subtitle = listOf("subtitle", "description", "detail")
            .firstNotNullOfOrNull { key ->
                (item[key] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank)
            }
        PluginGlobalSearchItem(pluginId, providerId, title, subtitle)
    }.take(64)
    val cursor = (objectValue?.get("nextCursor") as? JsonPrimitive)?.content
        ?.takeIf { it.isNotBlank() && it.length <= 256 && it.none(Char::isISOControl) }
    return PluginGlobalSearchPage(items, cursor)
}

internal fun parsePluginGlobalSearchItems(
    pluginId: String,
    providerId: String,
    value: JsonElement,
): List<PluginGlobalSearchItem> {
    return parsePluginGlobalSearchPage(pluginId, providerId, value).items
}

@Composable
internal fun PluginGlobalSearchDialog(onDismissRequest: () -> Unit) {
    val repository = koinInject<PluginRepository>()
    val runtime = koinInject<PluginRuntimeManager>()
    val installed by repository.plugins.collectAsState()
    val targets = remember(installed) {
        installed.values.asSequence()
            .filter { it.enabled }
            .flatMap { plugin ->
                plugin.extensions.targets["search.providers"].orEmpty()
                    .filter { it.provider != null || it.command != null }
                    .map { target -> plugin to target }
            }
            .toList()
    }
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<PluginGlobalSearchItem>>(emptyList()) }
    var cursors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun search(loadMore: Boolean = false) {
        val text = query.trim()
        if (text.isEmpty() || busy) return
        scope.launch {
            busy = true
            if (!loadMore) {
                results = emptyList()
                cursors = emptyMap()
            }
            try {
                val pages = targets.mapNotNull { (plugin, target) ->
                    val key = "${plugin.manifest.id}:${target.id}"
                    val cursor = if (loadMore) cursors[key] ?: return@mapNotNull null else null
                    val payload = buildJsonObject {
                        put("query", text)
                        put("limit", 64)
                        cursor?.let { put("cursor", it) }
                    }
                    try {
                        val value = runtime.invokeApplicationTarget(plugin, target, payload) { false }
                        parsePluginGlobalSearchPage(
                            plugin.manifest.id,
                            target.provider ?: target.command ?: target.id,
                            value,
                        ).let { key to it }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: PluginApiException) {
                        null
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                }
                val newItems = pages.flatMap { it.second.items }
                results = (if (loadMore) results else emptyList())
                    .plus(newItems)
                    .distinctBy { "${it.pluginId}:${it.providerId}:${it.title}:${it.subtitle}" }
                    .take(256)
                cursors = pages.mapNotNull { (key, page) ->
                    page.nextCursor?.takeIf { it != cursors[key] }?.let { key to it }
                }.toMap()
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(AppStrings.ui_search) },
        text = {
            Column {
                TextField(
                    value = query,
                    onValueChange = { if (it.length <= 256) query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(AppStrings.ui_search_keywords) },
                )
                OutlinedButton(
                    onClick = { search() },
                    enabled = query.isNotBlank() && !busy,
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text(AppStrings.ui_search) }
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.padding(16.dp))
                }
                if (!busy && results.isEmpty() && query.isNotBlank()) {
                    Text(AppStrings.ui_no_search_results, modifier = Modifier.padding(top = 8.dp))
                }
                if (!busy && cursors.isNotEmpty()) {
                    TextButton(onClick = { search(loadMore = true) }) {
                        Text(AppStrings.ui_load_more)
                    }
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    items(results, key = { item -> "${item.pluginId}:${item.providerId}:${item.title}:${item.subtitle}" }) { item ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Text(item.title)
                            item.subtitle?.let { Text(it) }
                            Text("${item.pluginId} · ${item.providerId}")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismissRequest) { Text(AppStrings.ui_cancel) } },
    )
}
