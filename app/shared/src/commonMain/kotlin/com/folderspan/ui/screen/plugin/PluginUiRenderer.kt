package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.image.decodeImage
import com.folderspan.plugin.PluginUiNode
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

private fun spacing(token: String?) = when (token) {
    "xs" -> 4.dp; "sm" -> 8.dp; "md" -> 16.dp; "lg" -> 24.dp; "xl" -> 32.dp; else -> 0.dp
}
private fun PluginUiNode.text(key: String, default: String = "") = properties[key]?.jsonPrimitive?.content ?: default

@Composable
internal fun PluginUiRenderer(
    tree: PluginUiNode,
    images: Map<String, ByteArray>,
    onEvent: (String, JsonElement) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val viewport = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            PluginNode(tree, images, onEvent, viewport, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PluginNode(
    node: PluginUiNode,
    images: Map<String, ByteArray>,
    onEvent: (String, JsonElement) -> Unit,
    viewport: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val color = when (node.text("color")) {
        "primary" -> colors.primary; "secondary" -> colors.secondary; "tertiary" -> colors.tertiary
        "error" -> colors.error; "onSurfaceVariant" -> colors.onSurfaceVariant; else -> colors.onSurface
    }
    val enabled = node.properties["enabled"]?.jsonPrimitive?.booleanOrNull != false
    val decorated = modifier.padding(spacing(node.text("padding")))
    val gap = spacing(node.text("gap"))
    fun emit(property: String, value: JsonElement = JsonNull) {
        node.properties[property]?.jsonPrimitive?.content?.let { onEvent(it, value) }
    }
    @Composable fun children() {
        node.children.forEachIndexed { index, child ->
            key(child.text("key", "$index")) { PluginNode(child, images, onEvent, viewport) }
        }
    }
    CompositionLocalProvider(LocalContentColor provides color) {
        when (node.type) {
            "column" -> Column(decorated, verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = when (node.text("align")) {
                "center" -> Alignment.CenterHorizontally; "end" -> Alignment.End; else -> Alignment.Start
            }) { children() }
            "row" -> Row(decorated, horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = when (node.text("align")) {
                "center" -> Alignment.CenterVertically; "end" -> Alignment.Bottom; else -> Alignment.Top
            }) { children() }
            "scroll" -> Column(decorated.heightIn(max = viewport).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(gap)) { children() }
            "list" -> LazyColumn(decorated.heightIn(max = viewport), verticalArrangement = Arrangement.spacedBy(gap)) {
                itemsIndexed(node.children, key = { index, child -> child.text("key", "$index") }) { _, child -> PluginNode(child, images, onEvent, viewport) }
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
            "icon" -> Icon(pluginIcon(node.text("icon")), node.properties["contentDescription"]?.jsonPrimitive?.content, decorated)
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
                    node.properties["icon"]?.let { Icon(pluginIcon(it.jsonPrimitive.content), null); Spacer(Modifier.width(8.dp)) }
                    Text(node.text("text"))
                }
                when (node.text("style")) {
                    "tonal" -> FilledTonalButton({ emit("onClick") }, decorated, enabled, content = content)
                    "outlined" -> OutlinedButton({ emit("onClick") }, decorated, enabled, content = content)
                    "text" -> TextButton({ emit("onClick") }, decorated, enabled, content = content)
                    else -> Button({ emit("onClick") }, decorated, enabled, content = content)
                }
            }
            "iconButton" -> IconButton({ emit("onClick") }, decorated, enabled) { Icon(pluginIcon(node.text("icon")), node.text("contentDescription")) }
            "listItem" -> ListItem(
                headlineContent = { Text(node.text("text")) },
                modifier = decorated.then(if ("onClick" in node.properties) Modifier.clickable(enabled, role = Role.Button) { emit("onClick", JsonPrimitive(node.text("key"))) } else Modifier),
                supportingContent = node.properties["supportingText"]?.let { { Text(it.jsonPrimitive.content) } },
                trailingContent = node.properties["trailingText"]?.let { { Text(it.jsonPrimitive.content) } },
                leadingContent = node.properties["icon"]?.let { { Icon(pluginIcon(it.jsonPrimitive.content), null) } },
            )
            "textField" -> {
                var value by remember { mutableStateOf(node.text("value")) }
                // A new full render is authoritative even when it repeats an older value.
                var previous by remember { mutableStateOf(node, referentialEqualityPolicy()) }
                if (previous !== node) { previous = node; if ("value" in node.properties) value = node.text("value") }
                OutlinedTextField(value, { value = it; emit("onChange", JsonPrimitive(it)) }, decorated, enabled,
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
