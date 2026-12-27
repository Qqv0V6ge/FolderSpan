package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.InstalledPlugin
import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.PluginFileView
import com.folderspan.plugin.PluginFileViewChoice
import com.folderspan.plugin.PluginFileWidget
import com.folderspan.plugin.PluginRuntimeManager
import kotlinx.coroutines.CancellationException
import strings.AppStrings

private class ViewRequest(val view: PluginFileViewChoice, val sourceFocus: FocusRequester)

/** Content stays inside the scrollable properties dialog. File changes dispose the entire panel. */
@Composable
internal fun PluginFileViewPanel(
    choices: List<PluginFileViewChoice>,
    plugins: Map<String, InstalledPlugin>,
    language: String,
    runtime: PluginRuntimeManager? = null,
    load: suspend (PluginFileViewChoice) -> PluginFileView,
) {
    var request by remember { mutableStateOf<ViewRequest?>(null) }
    val active = request?.takeIf { it.view in choices }
    if (active == null && request != null) SideEffect { request = null }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    DisableSelection {
        Column(Modifier.fillMaxWidth()) {
            Text(AppStrings.plugin_title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            for ((kind, views) in choices.groupBy { it.choice.provider.kind }) {
                Text(if (kind == "PreviewProvider") AppStrings.plugin_file_preview else AppStrings.ui_file_details,
                    style = MaterialTheme.typography.labelMedium)
                for (view in views) {
                    val plugin = plugins[view.choice.pluginId] ?: continue
                    val name = plugin.i18n.name(plugin.manifest, language)
                    val title = plugin.extensions.title(view.target, language)
                    val suffix = if (view.choice.isDefault) " · ${AppStrings.toolbox_sort_default}" else ""
                    key(view.choice.pluginId, view.target.id) {
                        val focus = remember { FocusRequester() }
                        TextButton(
                            onClick = { request = ViewRequest(view, focus) },
                            modifier = Modifier.focusRequester(focus),
                        ) {
                            Text("$name · $title$suffix", maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    if (active == null) return
    key(active) {
        var view by remember { mutableStateOf<PluginFileView?>(null) }
        var widget by remember { mutableStateOf<PluginFileWidget?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(active) {
            try {
                val result = load(active.view)
                if (result is PluginFileView.Widget) {
                    checkNotNull(runtime).showFileWidget(result) {
                        widget = it
                        view = result
                    }
                    if (request === active) request = null
                } else view = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                view = null
                widget = null
                error = if (failure is PluginApiException && failure.code == "timeout")
                    AppStrings.plugin_file_view_timeout else AppStrings.plugin_file_view_failed
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth().clipToBounds(),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(Modifier.padding(12.dp)) {
                val source = plugins.getValue(active.view.choice.pluginId)
                Text(source.i18n.name(source.manifest, language), modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleSmall)
                Text(active.view.choice.pluginId, style = MaterialTheme.typography.labelSmall)
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    when (val content = view) {
                        null -> Text(error ?: AppStrings.ui_dialog_loading)
                        is PluginFileView.Widget -> widget?.let { EmbeddedFileWidget(it) }
                        is PluginFileView.Preview -> {
                            Text(content.title, style = MaterialTheme.typography.titleMedium)
                            Text(content.text)
                        }
                        is PluginFileView.Details -> {
                            if (content.fields.isEmpty()) Text(AppStrings.plugin_file_no_fields)
                            content.fields.forEach { field ->
                                Text(field.label, style = MaterialTheme.typography.labelMedium)
                                Text(field.value.content)
                            }
                        }
                    }
                }
                DisableSelection {
                    TextButton(onClick = {
                        request = null
                        active.sourceFocus.requestFocus()
                    }) {
                        Text(if (view == null && error == null) AppStrings.ui_cancel else AppStrings.ui_close)
                    }
                }
            }
        }
    }
}

@Composable
internal fun EmbeddedFileWidget(widget: PluginFileWidget) {
    val tree by widget.tree.collectAsState()
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    BoxWithConstraints(Modifier.fillMaxWidth().height(220.dp).clipToBounds()) {
        LaunchedEffect(widget, maxWidth, maxHeight, dark) {
            widget.updateContext(maxWidth.value, maxHeight.value, dark)
        }
        tree?.let { frame ->
            PluginUiRenderer(frame, emptyMap(), onEvent = { event ->
                widget.dispatch(event.handlerId, event.nodeKey, event.eventName, event.value, event.generation, event.sequence)
            })
        }
    }
}
