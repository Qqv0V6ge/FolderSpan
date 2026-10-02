package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.image.decodeImage
import com.folderspan.plugin.InstalledPlugin
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginUiNode
import com.folderspan.plugin.pluginIconAssetPath
import com.folderspan.plugin.validatePluginIconBytes
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal fun pluginIcon(name: String?): ImageVector = when (name) {
    "folder" -> Icons.Default.Folder
    "file" -> Icons.Default.Description
    "home" -> Icons.Default.Home
    "settings" -> Icons.Default.Settings
    "search" -> Icons.Default.Search
    "add" -> Icons.Default.Add
    "remove" -> Icons.Default.Remove
    "delete" -> Icons.Default.Delete
    "edit" -> Icons.Default.Edit
    "save" -> Icons.Default.Save
    "refresh" -> Icons.Default.Refresh
    "close" -> Icons.Default.Close
    "check" -> Icons.Default.Check
    "info" -> Icons.Default.Info
    "warning" -> Icons.Default.Warning
    "error" -> Icons.Default.ErrorOutline
    "star" -> Icons.Default.Star
    "favorite" -> Icons.Default.Favorite
    "share" -> Icons.Default.Share
    "copy" -> Icons.Default.ContentCopy
    "download" -> Icons.Default.Download
    "upload" -> Icons.Default.Upload
    "play" -> Icons.Default.PlayArrow
    "pause" -> Icons.Default.Pause
    "stop" -> Icons.Default.Stop
    "notification" -> Icons.Default.Notifications
    "alarm" -> Icons.Default.Alarm
    "language" -> Icons.Default.Language
    "link" -> Icons.Default.Link
    "lock" -> Icons.Default.Lock
    "unlock" -> Icons.Default.LockOpen
    "image" -> Icons.Default.Image
    "code" -> Icons.Default.Code
    "terminal" -> Icons.Default.Terminal
    "list" -> Icons.AutoMirrored.Default.List
    "back" -> Icons.AutoMirrored.Default.ArrowBack
    "forward" -> Icons.AutoMirrored.Default.ArrowForward
    "expand" -> Icons.Default.ExpandMore
    "collapse" -> Icons.Default.ExpandLess
    else -> Icons.Default.Extension
}

internal fun decodePluginIcon(bytes: ByteArray?): ImageBitmap? = bytes?.let {
    runCatching { validatePluginIconBytes(it); decodeImage(it).getOrThrow() }.getOrNull()
}

@Composable
internal fun PluginIcon(name: String?, bytes: ByteArray? = null, modifier: Modifier = Modifier.size(24.dp),
    contentDescription: String? = null, tint: Color = LocalContentColor.current) {
    val bitmap = remember(name, bytes) { decodePluginIcon(bytes) }
    if (bitmap != null) Image(bitmap, contentDescription, modifier)
    else Icon(pluginIcon(name), contentDescription, modifier, tint = tint)
}

@Composable
internal fun PluginPackageIcon(plugin: InstalledPlugin, repository: PluginRepository?, name: String?,
    modifier: Modifier = Modifier.size(24.dp), tint: Color = LocalContentColor.current) {
    val path = runCatching { pluginIconAssetPath(name) }.getOrNull()
    val bytes by produceState<ByteArray?>(null, repository, plugin.manifest, plugin.developmentBuild, path) {
        value = null
        if (repository != null && path != null) {
            try { value = repository.readIcon(plugin.manifest.id, path) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Removed or unreadable packages retain the fallback icon. */ }
        }
    }
    PluginIcon(name, bytes, modifier, tint = tint)
}

private fun spacingToken(token: String?) = when (token) {
    "xs" -> 4.dp; "sm" -> 8.dp; "md" -> 16.dp; "lg" -> 24.dp; "xl" -> 32.dp; else -> 0.dp
}
private fun PluginUiNode.text(key: String, default: String = "") = properties[key]?.jsonPrimitive?.content ?: default
private fun PluginUiNode.dimension(key: String): Dp? = properties[key]?.jsonPrimitive?.takeIf { !it.isString }?.floatOrNull?.dp
private fun PluginUiNode.spacing(key: String): Dp = dimension(key) ?: spacingToken(text(key))

internal data class PluginNodeEvent(val handlerId: String, val nodeKey: String, val eventName: String, val value: JsonElement, val generation: Long, val sequence: Long)
internal class PluginInputState(initial: String) {
    var value by mutableStateOf(TextFieldValue(initial))
    var controlled = initial
    var editedAt = 0L
    fun accept(text: String, acknowledged: Long) {
        if (text == controlled || acknowledged < editedAt) return
        controlled = text
        if (value.text != text) value = TextFieldValue(text, TextRange(minOf(value.selection.start, text.length), minOf(value.selection.end, text.length)))
    }
}
internal class PluginViewState {
    val inputs = mutableMapOf<String, PluginInputState>()
    val scrolls = mutableMapOf<String, ScrollState>()
    val lists = mutableMapOf<String, LazyListState>()
    val grids = mutableMapOf<String, LazyGridState>()
    var sequence = 0L
    private var generation = -1L
    fun prepare(tree: PluginUiNode) {
        if (generation != tree.generation && tree.resetViewState) { inputs.clear(); scrolls.clear(); lists.clear(); grids.clear() }
        generation = tree.generation
    }
    fun retain(tree: PluginUiNode) {
        val kinds = mutableMapOf<String, String>()
        fun visit(node: PluginUiNode) { kinds[node.text("key")] = node.type; node.children.forEach(::visit) }
        visit(tree)
        inputs.keys.retainAll(kinds.filterValues { it == "textField" }.keys)
        scrolls.keys.retainAll(kinds.filterValues { it == "scroll" }.keys)
        lists.keys.retainAll(kinds.filterValues { it == "list" }.keys)
        grids.keys.retainAll(kinds.filterValues { it == "grid" }.keys)
    }
}

@Composable
internal fun PluginUiRenderer(
    tree: PluginUiNode,
    images: Map<String, ByteArray>,
    onEvent: (PluginNodeEvent) -> Unit,
    modifier: Modifier = Modifier,
    viewState: PluginViewState = remember { PluginViewState() },
) {
    BoxWithConstraints(modifier) {
        val viewport = maxHeight
        viewState.prepare(tree)
        SideEffect { viewState.retain(tree) }
        PluginNode(tree, images, onEvent, viewport, Modifier.fillMaxSize(), tree, viewState)
    }
}

@Composable
private fun PluginNode(
    node: PluginUiNode,
    images: Map<String, ByteArray>,
    onEvent: (PluginNodeEvent) -> Unit,
    viewport: Dp,
    modifier: Modifier = Modifier,
    frame: PluginUiNode,
    viewState: PluginViewState,
) {
    val colors = MaterialTheme.colorScheme
    val color = when (node.text("color")) {
        "primary" -> colors.primary; "secondary" -> colors.secondary; "tertiary" -> colors.tertiary
        "error" -> colors.error; "onSurfaceVariant" -> colors.onSurfaceVariant; else -> colors.onSurface
    }
    val enabled = node.properties["enabled"]?.jsonPrimitive?.booleanOrNull != false
    var decorated = modifier
    decorated = decorated.widthIn(node.dimension("minWidth") ?: 0.dp, node.dimension("maxWidth") ?: Dp.Infinity)
        .heightIn(node.dimension("minHeight") ?: 0.dp, node.dimension("maxHeight") ?: Dp.Infinity)
    node.dimension("width")?.let { decorated = decorated.width(it) }
    node.dimension("height")?.let { decorated = decorated.height(it) }
    decorated = decorated.padding(node.spacing("padding"))
    val gap = node.spacing("gap")
    fun emit(property: String, value: JsonElement = JsonNull) {
        node.properties[property]?.jsonPrimitive?.content?.let {
            val event = PluginNodeEvent(it, node.text("key"), property, value, frame.generation, ++viewState.sequence)
            viewState.inputs[node.text("key")]?.let { input -> input.editedAt = event.sequence }
            onEvent(event)
        }
    }
    @Composable fun children() {
        node.children.forEachIndexed { index, child ->
            key(child.text("key", "$index")) { PluginNode(child, images, onEvent, viewport, frame = frame, viewState = viewState) }
        }
    }
    CompositionLocalProvider(LocalContentColor provides color) {
        when (node.type) {
            "column", "row" -> BoxWithConstraints(decorated, propagateMinConstraints = true) {
                val bounded = if (node.type == "column") constraints.hasBoundedHeight else constraints.hasBoundedWidth
                if (node.children.any { it.type == "expanded" } && !bounded) {
                    Text("Expanded requires a bounded main axis: ${node.text("key")}", color = colors.error)
                } else if (node.type == "column") Column(Modifier, verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = when (node.text("align")) {
                    "center" -> Alignment.CenterHorizontally; "end" -> Alignment.End; else -> Alignment.Start
                }) {
                    node.children.forEachIndexed { index, child -> key(child.text("key", "$index")) {
                        PluginNode(child, images, onEvent, viewport, if (child.type == "expanded") Modifier.weight(child.properties["flex"]?.jsonPrimitive?.floatOrNull ?: 1f) else Modifier, frame, viewState)
                    } }
                } else Row(Modifier, horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = when (node.text("align")) {
                    "center" -> Alignment.CenterVertically; "end" -> Alignment.Bottom; else -> Alignment.Top
                }) {
                    node.children.forEachIndexed { index, child -> key(child.text("key", "$index")) {
                        PluginNode(child, images, onEvent, viewport, if (child.type == "expanded") Modifier.weight(child.properties["flex"]?.jsonPrimitive?.floatOrNull ?: 1f) else Modifier, frame, viewState)
                    } }
                }
            }
            "container", "padding", "sizedBox", "expanded", "stack" -> Box(decorated, contentAlignment = when (node.text("align")) {
                "center" -> Alignment.Center; "end" -> Alignment.BottomEnd; else -> Alignment.TopStart
            }, propagateMinConstraints = true) { children() }
            "scroll" -> {
                val scroll = viewState.scrolls.getOrPut(node.text("key")) { ScrollState(0) }
                Column(decorated.heightIn(max = viewport).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(gap)) { children() }
            }
            "list" -> LazyColumn(decorated.heightIn(max = viewport), state = viewState.lists.getOrPut(node.text("key")) { LazyListState() }, verticalArrangement = Arrangement.spacedBy(gap)) {
                itemsIndexed(node.children, key = { index, child -> child.text("key", "$index") }, contentType = { _, child -> child.type }) { _, child -> PluginNode(child, images, onEvent, viewport, frame = frame, viewState = viewState) }
            }
            "grid" -> LazyVerticalGrid(GridCells.Fixed(node.properties.getValue("columns").jsonPrimitive.int), decorated.heightIn(max = viewport), state = viewState.grids.getOrPut(node.text("key")) { LazyGridState() }, verticalArrangement = Arrangement.spacedBy(gap), horizontalArrangement = Arrangement.spacedBy(gap)) {
                gridItemsIndexed(node.children, key = { index, child -> child.text("key", "$index") }, contentType = { _, child -> child.type }) { _, child -> PluginNode(child, images, onEvent, viewport, frame = frame, viewState = viewState) }
            }
            "card" -> Card(decorated) { Column(verticalArrangement = Arrangement.spacedBy(gap)) { children() } }
            "spacer" -> Spacer(decorated.size(gap))
            "divider" -> HorizontalDivider(decorated)
            "text" -> Text(node.text("text"), decorated, color = color, style = when (node.text("typography")) {
                "headline" -> MaterialTheme.typography.headlineSmall
                "title" -> MaterialTheme.typography.titleLarge
                "label" -> MaterialTheme.typography.labelLarge
                else -> MaterialTheme.typography.bodyLarge
            })
            "icon" -> PluginIcon(node.text("icon"), images[node.text("icon")], decorated.size(24.dp), node.properties["contentDescription"]?.jsonPrimitive?.content, color)
            "image" -> {
                val bytes = images[node.text("src")]
                val bitmap: ImageBitmap? = remember(bytes) { bytes?.let { decodeImage(it).getOrNull() } }
                if (bitmap != null) Image(bitmap, node.text("contentDescription"), decorated.fillMaxWidth())
            }
            "progress" -> {
                val progress = node.properties["value"]?.jsonPrimitive?.floatOrNull
                if (progress == null) CircularProgressIndicator(decorated)
                else LinearProgressIndicator(progress = { progress }, modifier = decorated)
            }
            "button" -> {
                val content: @Composable RowScope.() -> Unit = {
                    node.properties["icon"]?.let { PluginIcon(it.jsonPrimitive.content, images[it.jsonPrimitive.content]); Spacer(Modifier.width(8.dp)) }
                    Text(node.text("text"))
                }
                when (node.text("style")) {
                    "tonal" -> FilledTonalButton({ emit("onClick") }, decorated, enabled, content = content)
                    "outlined" -> OutlinedButton({ emit("onClick") }, decorated, enabled, content = content)
                    "text" -> TextButton({ emit("onClick") }, decorated, enabled, content = content)
                    else -> Button({ emit("onClick") }, decorated, enabled, content = content)
                }
            }
            "iconButton" -> IconButton({ emit("onClick") }, decorated, enabled) { PluginIcon(node.text("icon"), images[node.text("icon")], contentDescription = node.text("contentDescription")) }
            "listItem" -> ListItem(
                headlineContent = { Text(node.text("text")) },
                modifier = decorated.then(if ("onClick" in node.properties) Modifier.clickable(enabled, role = Role.Button) { emit("onClick", JsonPrimitive(node.text("key"))) } else Modifier),
                supportingContent = node.properties["supportingText"]?.let { { Text(it.jsonPrimitive.content) } },
                trailingContent = node.properties["trailingText"]?.let { { Text(it.jsonPrimitive.content) } },
                leadingContent = node.properties["icon"]?.let { { PluginIcon(it.jsonPrimitive.content, images[it.jsonPrimitive.content]) } },
            )
            "textField" -> {
                val input = viewState.inputs.getOrPut(node.text("key")) { PluginInputState(node.text("value")) }
                SideEffect { if ("value" in node.properties) input.accept(node.text("value"), frame.eventSequence) }
                OutlinedTextField(input.value, { input.value = it; emit("onChange", JsonPrimitive(it.text)) }, decorated, enabled,
                    label = { Text(node.text("label")) }, supportingText = node.properties["supportingText"]?.let { { Text(it.jsonPrimitive.content) } })
            }
            "switch", "checkbox" -> Row(decorated, verticalAlignment = Alignment.CenterVertically) {
                val checked = node.properties["checked"]?.jsonPrimitive?.booleanOrNull == true
                if (node.type == "switch") Switch(checked, { emit("onToggle", JsonPrimitive(it)) }, enabled = enabled)
                else Checkbox(checked, { emit("onToggle", JsonPrimitive(it)) }, enabled = enabled)
                Text(node.text("label"), Modifier.padding(start = 8.dp))
            }
        }
    }
}
