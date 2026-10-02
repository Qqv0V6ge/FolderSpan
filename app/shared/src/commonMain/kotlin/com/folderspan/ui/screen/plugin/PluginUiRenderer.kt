package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.folderspan.plugin.resolvePluginWidgetStyle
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

internal val pluginBuiltinIcons: Map<String, ImageVector> by lazy {
    mapOf(
        "folder" to Icons.Default.Folder,
        "file" to Icons.Default.Description,
        "home" to Icons.Default.Home,
        "settings" to Icons.Default.Settings,
        "search" to Icons.Default.Search,
        "add" to Icons.Default.Add,
        "remove" to Icons.Default.Remove,
        "delete" to Icons.Default.Delete,
        "edit" to Icons.Default.Edit,
        "save" to Icons.Default.Save,
        "refresh" to Icons.Default.Refresh,
        "close" to Icons.Default.Close,
        "check" to Icons.Default.Check,
        "info" to Icons.Default.Info,
        "warning" to Icons.Default.Warning,
        "error" to Icons.Default.ErrorOutline,
        "star" to Icons.Default.Star,
        "favorite" to Icons.Default.Favorite,
        "share" to Icons.Default.Share,
        "copy" to Icons.Default.ContentCopy,
        "download" to Icons.Default.Download,
        "upload" to Icons.Default.Upload,
        "play" to Icons.Default.PlayArrow,
        "pause" to Icons.Default.Pause,
        "stop" to Icons.Default.Stop,
        "notification" to Icons.Default.Notifications,
        "alarm" to Icons.Default.Alarm,
        "language" to Icons.Default.Language,
        "link" to Icons.Default.Link,
        "lock" to Icons.Default.Lock,
        "unlock" to Icons.Default.LockOpen,
        "image" to Icons.Default.Image,
        "code" to Icons.Default.Code,
        "terminal" to Icons.Default.Terminal,
        "list" to Icons.AutoMirrored.Default.List,
        "back" to Icons.AutoMirrored.Default.ArrowBack,
        "forward" to Icons.AutoMirrored.Default.ArrowForward,
        "expand" to Icons.Default.ExpandMore,
        "collapse" to Icons.Default.ExpandLess,
        "extension" to Icons.Default.Extension,
    )
}
internal fun pluginIcon(name: String?): ImageVector = pluginBuiltinIcons[name] ?: Icons.Default.Extension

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

internal fun PluginUiNode.text(key: String, default: String = "") = properties[key]?.jsonPrimitive?.content ?: default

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
    val sliders = mutableMapOf<String, PluginSliderState>()
    val scrolls = mutableMapOf<String, ScrollState>()
    val lists = mutableMapOf<String, LazyListState>()
    val grids = mutableMapOf<String, LazyGridState>()
    var sequence = 0L
    private var generation = -1L
    fun prepare(tree: PluginUiNode) {
        if (generation != tree.generation && tree.resetViewState) { inputs.clear(); sliders.clear(); scrolls.clear(); lists.clear(); grids.clear() }
        generation = tree.generation
    }
    fun retain(tree: PluginUiNode) {
        val kinds = mutableMapOf<String, String>()
        fun visit(node: PluginUiNode) { kinds[node.text("key")] = node.type; node.children.forEach(::visit) }
        visit(tree)
        inputs.keys.retainAll(kinds.filterValues { it in setOf("textField", "inputNumber") }.keys)
        sliders.keys.retainAll(kinds.filterValues { it == "slider" }.keys)
        scrolls.keys.retainAll(kinds.filterValues { it in setOf("scroll", "table") }.keys)
        lists.keys.retainAll(kinds.filterValues { it in setOf("list", "table", "tree") }.keys)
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
    overlays: PluginOverlayHost = remember { PluginOverlayHost() },
) {
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds().onGloballyPositioned { overlays.origin = it.boundsInRoot().topLeft }
        .onPreviewKeyEvent { event ->
            val overlay = overlays.entries.lastOrNull()
            if (event.key == Key.Escape && overlay != null) {
                if (event.type == KeyEventType.KeyUp) overlay.config.value.onDismiss()
                true
            } else false
        }) {
        val viewport = maxHeight
        viewState.prepare(tree)
        SideEffect { viewState.retain(tree) }
        CompositionLocalProvider(LocalPluginViewportWidth provides maxWidth.value.toDouble(), LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            LocalPluginOverlayHost provides overlays) {
            ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                Box(Modifier.fillMaxSize().focusRequester(overlays.contentFocus).focusProperties {
                    onEnter = { if (overlays.topBlockingEntry != null) cancelFocusChange() }
                }.focusGroup()) {
                    PluginNode(tree, images, onEvent, viewport, if ("sx" in tree.properties) Modifier else Modifier.fillMaxSize(), tree, viewState)
                }
                PluginOverlayLayers(overlays)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun PluginNode(
    node: PluginUiNode,
    images: Map<String, ByteArray>,
    onEvent: (PluginNodeEvent) -> Unit,
    viewport: Dp,
    modifier: Modifier = Modifier,
    frame: PluginUiNode,
    viewState: PluginViewState,
) {
    BoxWithConstraints(modifier, propagateMinConstraints = true) {
        val colors = MaterialTheme.colorScheme
        val enabled = node.properties["enabled"]?.jsonPrimitive?.booleanOrNull != false && !node.properties.flag("loading")
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        val focused by interaction.collectIsFocusedAsState()
        val pressed by interaction.collectIsPressedAsState()
        val pageWidth = LocalPluginViewportWidth.current
        val inheritedColor = LocalContentColor.current
        val defaultShape = MaterialTheme.shapes.small
        val resolved = runCatching { PluginStyle(resolvePluginWidgetStyle(node.properties, pageWidth, hovered, focused, pressed, !enabled), colors, inheritedColor, defaultShape) }
        val style = resolved.getOrNull()
        val decoration = style?.let { runCatching { it.modifier(maxWidth, maxHeight) } }
        if (style == null || decoration?.isFailure != false) {
            Text("UI ${node.text("key")}: ${resolved.exceptionOrNull()?.message ?: decoration?.exceptionOrNull()?.message}", color = colors.error)
            return@BoxWithConstraints
        }
        val color = style.color
        val decorated = decoration.getOrThrow().hoverable(interaction, enabled)
        val gap = style.gap()
        fun emit(property: String, value: JsonElement = JsonNull) {
            node.properties[property]?.jsonPrimitive?.content?.let {
                val event = PluginNodeEvent(it, node.text("key"), property, value, frame.generation, ++viewState.sequence)
                viewState.inputs[node.text("key")]?.let { input -> input.editedAt = event.sequence }
                viewState.sliders[node.text("key")]?.let { slider -> slider.editedAt = event.sequence }
                onEvent(event)
            }
        }
        @Composable fun children() {
            node.children.forEachIndexed { index, child ->
                key(child.text("key", "$index")) { PluginNode(child, images, onEvent, viewport, frame = frame, viewState = viewState) }
            }
        }
        CompositionLocalProvider(LocalContentColor provides color) {
            ProvideTextStyle(style.textStyle(LocalTextStyle.current)) {
                when (node.type) {
                    "column", "row" -> BoxWithConstraints(decorated, propagateMinConstraints = true) {
                        val bounded = if (node.type == "column") constraints.hasBoundedHeight else constraints.hasBoundedWidth
                        if (node.children.any { it.type == "expanded" } && !bounded) {
                            Text("Expanded requires a bounded main axis: ${node.text("key")}", color = colors.error)
                        } else if (node.type == "column") Column(Modifier, verticalArrangement = pluginVerticalArrangement(style), horizontalAlignment = when (style.props.string("alignItems")) {
                            "center" -> Alignment.CenterHorizontally; "end" -> Alignment.End; else -> Alignment.Start
                        }) {
                            node.children.forEachIndexed { index, child -> key(child.text("key", "$index")) {
                                PluginNode(child, images, onEvent, viewport, if (child.type == "expanded") Modifier.weight(child.properties["flex"]?.jsonPrimitive?.floatOrNull ?: 1f) else Modifier, frame, viewState)
                            } }
                        } else if (style.props.string("flexWrap") == "wrap") FlowRow(Modifier, horizontalArrangement = pluginHorizontalArrangement(style), verticalArrangement = Arrangement.spacedBy(style.gap("rowGap"))) {
                            node.children.forEachIndexed { index, child -> key(child.text("key", "$index")) {
                                PluginNode(child, images, onEvent, viewport, if (child.type == "expanded") Modifier.weight(child.properties["flex"]?.jsonPrimitive?.floatOrNull ?: 1f) else Modifier, frame, viewState)
                            } }
                        }
                        else Row(Modifier, horizontalArrangement = pluginHorizontalArrangement(style), verticalAlignment = when (style.props.string("alignItems")) {
                            "center" -> Alignment.CenterVertically; "end" -> Alignment.Bottom; else -> Alignment.Top
                        }) {
                            node.children.forEachIndexed { index, child -> key(child.text("key", "$index")) {
                                PluginNode(child, images, onEvent, viewport, if (child.type == "expanded") Modifier.weight(child.properties["flex"]?.jsonPrimitive?.floatOrNull ?: 1f) else Modifier, frame, viewState)
                            } }
                        }
                    }
                    "container", "padding", "sizedBox", "expanded", "stack" -> Box(decorated, contentAlignment = when (style.props.string("alignItems")) {
                        "center" -> Alignment.Center; "end" -> Alignment.BottomEnd; else -> Alignment.TopStart
                    }, propagateMinConstraints = node.type != "stack") { children() }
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
                    "card" -> Card(decorated, shape = style.shape(MaterialTheme.shapes.medium), colors = CardDefaults.cardColors(containerColor = if ("backgroundColor" in style.props) style.background else colors.surfaceContainerLow)) { Column(verticalArrangement = Arrangement.spacedBy(gap)) { children() } }
                    "spacer" -> Spacer(decorated.size(gap))
                    "divider" -> HorizontalDivider(decorated)
                    "text" -> Text(node.text("text"), decorated, color = color, style = style.textStyle(when (node.text("typography")) {
                        "headline" -> MaterialTheme.typography.headlineSmall
                        "title" -> MaterialTheme.typography.titleLarge
                        "label" -> MaterialTheme.typography.labelLarge
                        else -> LocalTextStyle.current
                    }), maxLines = style.maxLines, overflow = style.overflow)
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
                            node.properties["icon"]?.let { PluginIcon(it.jsonPrimitive.content, images[it.jsonPrimitive.content], Modifier.size(ButtonDefaults.IconSize)); Spacer(Modifier.width(ButtonDefaults.IconSpacing)) }
                            if (node.properties.flag("loading")) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                            Text(node.text("text"), style = style.textStyle(LocalTextStyle.current), maxLines = style.maxLines, overflow = style.overflow)
                        }
                        val buttonColor = if (node.properties.flag("danger")) colors.error else if ("backgroundColor" in style.props) style.background else colors.primary
                        val buttonModifier = decorated.defaultMinSize(minHeight = when (node.text("size")) { "small" -> 32.dp; "large" -> 56.dp; else -> 40.dp })
                        when (node.text("style")) {
                            "tonal" -> FilledTonalButton({ emit("onClick") }, buttonModifier, enabled, shape = style.shape, colors = ButtonDefaults.filledTonalButtonColors(containerColor = if ("backgroundColor" in style.props || node.properties.flag("danger")) buttonColor else colors.secondaryContainer, contentColor = if ("color" in style.props) color else if (node.properties.flag("danger")) colors.onError else colors.onSecondaryContainer), interactionSource = interaction, content = content)
                            "outlined" -> OutlinedButton({ emit("onClick") }, buttonModifier, enabled, shape = style.shape, colors = ButtonDefaults.outlinedButtonColors(containerColor = if ("backgroundColor" in style.props) style.background else Color.Transparent, contentColor = if ("color" in style.props) color else if (node.properties.flag("danger")) colors.error else colors.primary), interactionSource = interaction, content = content)
                            "text" -> TextButton({ emit("onClick") }, buttonModifier, enabled, shape = style.shape, colors = ButtonDefaults.textButtonColors(containerColor = if ("backgroundColor" in style.props) style.background else Color.Transparent, contentColor = if ("color" in style.props) color else if (node.properties.flag("danger")) colors.error else colors.primary), interactionSource = interaction, content = content)
                            else -> Button({ emit("onClick") }, buttonModifier, enabled, shape = style.shape, colors = ButtonDefaults.buttonColors(containerColor = buttonColor, contentColor = if ("color" in style.props) color else if (node.properties.flag("danger")) colors.onError else colors.onPrimary), interactionSource = interaction, content = content)
                        }
                    }
                    "iconButton" -> PluginTooltip(node.text("contentDescription"), interaction = interaction) {
                        IconButton({ emit("onClick") }, decorated, enabled, interactionSource = interaction) {
                            PluginIcon(node.text("icon"), images[node.text("icon")], contentDescription = node.text("contentDescription"))
                        }
                    }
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
                            readOnly = node.properties.flag("readOnly"), singleLine = !node.properties.flag("multiline", true), isError = node.properties.flag("error"), maxLines = if (node.properties.flag("multiline", true)) style.maxLines else 1,
                            textStyle = style.textStyle(LocalTextStyle.current), shape = style.shape, interactionSource = interaction,
                            visualTransformation = if (node.properties.flag("password")) PasswordVisualTransformation() else VisualTransformation.None,
                            placeholder = node.properties["placeholder"]?.let { { Text(it.jsonPrimitive.content) } },
                            prefix = node.properties["prefix"]?.let { { Text(it.jsonPrimitive.content) } }, suffix = node.properties["suffix"]?.let { { Text(it.jsonPrimitive.content) } },
                            colors = OutlinedTextFieldDefaults.colors(unfocusedTextColor = color, focusedTextColor = color,
                                unfocusedContainerColor = if ("backgroundColor" in style.props) style.background else Color.Transparent,
                                focusedContainerColor = if ("backgroundColor" in style.props) style.background else Color.Transparent,
                                focusedBorderColor = pluginColor(style.props.string("borderColor"), colors, colors.primary),
                                unfocusedBorderColor = pluginColor(style.props.string("borderColor"), colors, colors.outline)),
                            label = { Text(node.text("label")) }, supportingText = node.properties["supportingText"]?.let { { Text(it.jsonPrimitive.content) } })
                    }
                    "switch", "checkbox" -> {
                        val checked = node.properties["checked"]?.jsonPrimitive?.booleanOrNull == true
                        Row(decorated.toggleable(checked, enabled, if (node.type == "switch") Role.Switch else Role.Checkbox) {
                            emit("onToggle", JsonPrimitive(it))
                        }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (node.type == "switch") Switch(checked, null, enabled = enabled, interactionSource = interaction)
                            else Checkbox(checked, null, enabled = enabled, interactionSource = interaction)
                            Text(node.text("label"), Modifier.padding(start = 8.dp), color = if (enabled) color else color.copy(alpha = .38f), style = style.textStyle(LocalTextStyle.current))
                        }
                    }
                    else -> PluginEnterpriseNode(node, images, decorated, style, viewport, interaction, viewState, frame, ::emit) { child ->
                        PluginNode(child, images, onEvent, viewport, frame = frame, viewState = viewState)
                    }
                }
            }
        }
    }
}

private fun pluginHorizontalArrangement(style: PluginStyle): Arrangement.Horizontal = when (style.props.string("justifyContent")) {
    "center" -> Arrangement.spacedBy(style.gap("columnGap"), Alignment.CenterHorizontally)
    "end" -> Arrangement.spacedBy(style.gap("columnGap"), Alignment.End)
    "space-between" -> Arrangement.SpaceBetween; "space-around" -> Arrangement.SpaceAround; "space-evenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(style.gap("columnGap"))
}
private fun pluginVerticalArrangement(style: PluginStyle): Arrangement.Vertical = when (style.props.string("justifyContent")) {
    "center" -> Arrangement.spacedBy(style.gap("rowGap"), Alignment.CenterVertically)
    "end" -> Arrangement.spacedBy(style.gap("rowGap"), Alignment.Bottom)
    "space-between" -> Arrangement.SpaceBetween; "space-around" -> Arrangement.SpaceAround; "space-evenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(style.gap("rowGap"))
}
