package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.*
import com.folderspan.plugin.graphics.host.PluginGraphicsSurface
import com.folderspan.plugin.graphics.host.PluginGraphicsTheme
import com.folderspan.plugin.graphics.host.LocalPluginCanvasPresentationAllowed
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal fun pluginFallbackIcon(): ImageVector = Icons.Default.Extension

internal fun decodePluginIcon(bytes: ByteArray?): ImageBitmap? = decodeCachedPluginIcon(bytes)

@Composable
internal fun PluginIcon(
    name: String?,
    bytes: ByteArray? = null,
    modifier: Modifier = Modifier.size(24.dp),
    contentDescription: String? = null,
    tint: Color = LocalContentColor.current,
    style: String = "outlined",
    filled: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val bitmap = remember(name, bytes) { decodePluginIcon(bytes) }
    if (bitmap != null) Image(bitmap, contentDescription, modifier, contentScale = contentScale)
    else if (name in pluginSymbolCodepoints)
        PluginSymbolIcon(
            pluginSymbolCodepoints.getValue(requireNotNull(name)),
            style,
            filled,
            modifier,
            contentDescription,
            tint,
        )
    else Icon(pluginFallbackIcon(), contentDescription, modifier, tint = tint)
}

@Composable
internal fun PluginPackageIcon(
    plugin: InstalledPlugin,
    name: String?,
    modifier: Modifier = Modifier.size(24.dp),
    tint: Color = LocalContentColor.current,
) {
    val path = runCatching { pluginIconAssetPath(name) }.getOrNull()
    PluginIcon(name, plugin.images[path], modifier, tint = tint)
}

internal fun pluginHasCustomIconBitmap(
    plugin: InstalledPlugin,
    name: String?,
): Boolean {
    val path = runCatching { pluginIconAssetPath(name) }.getOrNull() ?: return false
    return decodePluginIcon(plugin.images[path]) != null
}

@Composable
internal fun PluginContainerPackageIcon(
    plugin: InstalledPlugin,
    name: String?,
    containerSize: Dp,
    fallbackIconSize: Dp,
    fallbackShape: Shape,
    fallbackContainerColor: Color,
    fallbackTint: Color,
    modifier: Modifier = Modifier,
    imageShape: Shape = RoundedCornerShape(percent = 20),
    contentDescription: String? = null,
) {
    val path = remember(name) { runCatching { pluginIconAssetPath(name) }.getOrNull() }
    val bytes = path?.let { plugin.images[it] }
    val bitmap = remember(name, bytes) { decodePluginIcon(bytes) }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(containerSize)
                .clip(imageShape),
        )
    } else {
        Surface(
            color = fallbackContainerColor,
            shape = fallbackShape,
            modifier = modifier.size(containerSize),
        ) {
            Box(contentAlignment = Alignment.Center) {
                PluginIcon(
                    name = name,
                    bytes = null,
                    modifier = Modifier.size(fallbackIconSize),
                    contentDescription = contentDescription,
                    tint = fallbackTint,
                )
            }
        }
    }
}

internal fun PluginUiNode.text(key: String, default: String = "") =
    (properties[key] as? JsonPrimitive)?.contentOrNull ?: default

internal fun PluginUiNode.flag(key: String, default: Boolean = false) =
    (properties[key] as? JsonPrimitive)?.booleanOrNull ?: default

internal fun PluginUiNode.number(key: String, default: Float = 0f) =
    (properties[key] as? JsonPrimitive)?.floatOrNull ?: default

internal fun PluginUiNode.integer(key: String, default: Int = 0) =
    (properties[key] as? JsonPrimitive)?.intOrNull ?: default

internal data class PluginNodeEvent(
    val handlerId: String,
    val nodeKey: String,
    val eventName: String,
    val value: JsonElement,
    val generation: Long,
    val sequence: Long,
    val isSliderChange: Boolean,
)

internal class PluginInputState(initial: String) {
    var value by mutableStateOf(TextFieldValue(initial))
    var controlled = initial
    var editedAt = 0L
    private var acknowledgedAt = -1L

    fun accept(text: String, acknowledged: Long): Boolean {
        if (acknowledged < editedAt || acknowledged < acknowledgedAt || (text == controlled && acknowledged == acknowledgedAt)) return false
        controlled = text
        acknowledgedAt = acknowledged
        if (value.text != text)
            value =
                TextFieldValue(
                    text,
                    TextRange(
                        minOf(value.selection.start, text.length),
                        minOf(value.selection.end, text.length),
                    ),
                )
        return true
    }
}

internal class PluginViewState {
    val secureInputs = mutableMapOf<String, TextFieldState>()
    val inputs = mutableMapOf<String, PluginInputState>()
    val scrolls = mutableMapOf<String, ScrollState>()
    val lists = mutableMapOf<String, LazyListState>()
    val grids = mutableMapOf<String, LazyGridState>()
    var sequence = 0L
    private var generation = -1L

    fun prepare(tree: PluginUiNode) {
        if (generation != tree.generation && tree.resetViewState) {
            inputs.clear()
            secureInputs.clear()
            scrolls.clear()
            lists.clear()
            grids.clear()
        }
        generation = tree.generation
    }

    fun retain(tree: PluginUiNode) {
        val keys = tree.stateKeys ?: mutableSetOf<String>().also { keys ->
            fun visit(node: PluginUiNode) {
                keys.add(node.text("key"))
                node.children.forEach(::visit)
                node.slots.values.forEach(::visit)
            }
            visit(tree)
        }
        inputs.keys.retainAll(keys)
        secureInputs.keys.retainAll(keys)
        scrolls.keys.retainAll(keys)
        lists.keys.retainAll(keys)
        grids.keys.retainAll(keys)
    }
}

/** Page-owned surfaces and return order; no plugin layer can escape this renderer. */
internal class PluginOverlayHost {
    val entries = mutableStateListOf<Pair<String, () -> Unit>>()
    val layers = mutableStateListOf<PluginPageLayer>()
    var coordinates: LayoutCoordinates? = null
    val pageFocus = FocusRequester()
    val focusStack = mutableListOf<FocusRequester>()
    var focusRestoreTarget by mutableStateOf<FocusRequester?>(null)

    fun dismissTop(): Boolean {
        val entry = entries.lastOrNull() ?: return false
        entry.second()
        return true
    }
}

@Composable
internal fun PluginOverlayRegistration(
    host: PluginOverlayHost,
    node: PluginUiNode,
    visible: Boolean,
    dismiss: () -> Unit,
) {
    val latest by rememberUpdatedState(dismiss)
    val backEnabled by rememberUpdatedState(node.flag("dismissOnBackPress", true))
    DisposableEffect(host, node.text("key"), visible) {
        val entry = node.text("key") to { if (backEnabled) latest() }
        if (visible) host.entries.add(entry)
        onDispose { host.entries.remove(entry) }
    }
}

internal class PluginRenderContext(
    private val currentFrame: State<PluginUiNode>,
    private val currentImages: State<Map<String, ByteArray>>,
    private val currentOnEvent: State<(PluginNodeEvent) -> Unit>,
    val viewState: PluginViewState,
    val overlays: PluginOverlayHost,
    private val currentHighlight: State<PluginUiNode?>,
    private val inspectRenderedElements: Boolean = false,
) {
    val frame: PluginUiNode get() = currentFrame.value
    val generation: Long by derivedStateOf { currentFrame.value.generation }
    val eventSequence: Long by derivedStateOf { currentFrame.value.eventSequence }
    val images: Map<String, ByteArray> get() = currentImages.value
    val highlightedNode: PluginUiNode? get() = currentHighlight.value

    fun emit(node: PluginUiNode, property: String, value: JsonElement = JsonNull) {
        val id = (node.properties[property] as? JsonPrimitive)?.content ?: return
        val event =
            PluginNodeEvent(
                id,
                node.text("key"),
                property,
                value,
                generation,
                ++viewState.sequence,
                property == "onValueChange" && node.type in setOf("Slider", "RangeSlider", "VerticalSlider"),
            )
        viewState.inputs[node.text("key")]?.editedAt = event.sequence
        currentOnEvent.value(event)
    }

    @Composable
    fun render(node: PluginUiNode, modifier: Modifier = Modifier) {
        val nodeKey = node.text("key")
        key(nodeKey) {
            PluginNode(node, this, if (inspectRenderedElements) modifier.inspectPublishedWidget(nodeKey) else modifier)
        }
    }

    @Composable
    fun slot(node: PluginUiNode, name: String) {
        node.slots[name]?.let { render(it) }
    }

    fun slotContent(node: PluginUiNode, name: String): (@Composable () -> Unit)? =
        node.slots[name]?.let { child -> { render(child) } }

    @Composable
    fun children(node: PluginUiNode) {
        node.children.forEach { render(it) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3ComponentOverrideApi::class)
@Composable
internal fun PluginUiRenderer(
    tree: PluginUiNode,
    images: Map<String, ByteArray>,
    onEvent: (PluginNodeEvent) -> Unit,
    modifier: Modifier = Modifier,
    viewState: PluginViewState = remember { PluginViewState() },
    overlays: PluginOverlayHost = remember { PluginOverlayHost() },
    highlight: JsonObject? = null,
    inspection: PluginPageInspection? = null,
) {
    viewState.prepare(tree)
    viewState.sequence = maxOf(viewState.sequence, tree.eventSequence)
    SideEffect { viewState.retain(tree) }
    val resetKey = rememberUpdatedState(tree.resetViewState)
    var stateEpoch by remember { mutableLongStateOf(0) }
    LaunchedEffect(tree.generation) { if (resetKey.value) stateEpoch++ }
    val currentFrame = remember { mutableStateOf(tree, referentialEqualityPolicy()) }.apply { value = tree }
    val currentImages = rememberUpdatedState(images)
    val currentOnEvent = rememberUpdatedState(onEvent)
    val currentHighlight = rememberUpdatedState(developmentHighlightNode(tree, highlight))
    val inspect = inspection != null
    val context = remember(viewState, overlays, inspect) {
        PluginRenderContext(currentFrame, currentImages, currentOnEvent, viewState, overlays, currentHighlight, inspect)
    }
    val inspectionModifier = renderedElementsModifier(inspection, currentFrame)
    MaterialExpressiveTheme(colorScheme = MaterialTheme.colorScheme) {
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            LocalBasicAlertDialogOverride provides
                remember(overlays) { PluginPageDialogOverride(overlays) },
            LocalModalWideNavigationRailOverride provides
                remember(overlays) { PluginPageRailOverride(overlays) },
        ) {
            Box(
                modifier
                    .then(inspectionModifier)
                    .fillMaxSize()
                    .clipToBounds()
                    .focusRequester(overlays.pageFocus)
                    .focusGroup()
                    .onGloballyPositioned { overlays.coordinates = it }
                    .onPreviewKeyEvent { event ->
                        if ((event.key == Key.Escape || event.key == Key.Back) && overlays.entries.isNotEmpty()) {
                            if (event.type == KeyEventType.KeyUp) overlays.dismissTop()
                            true
                        } else false
                    }
            ) {
                PluginPageLayers(overlays) { key(stateEpoch) { context.render(tree) } }
            }
        }
    }
}

@Composable
internal fun currentPluginGraphicsTheme(): PluginGraphicsTheme {
    val colors = MaterialTheme.colorScheme
    val animationScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor
    return PluginGraphicsTheme(colors.surface, colors.onSurface, colors.outlineVariant,
        listOf(colors.primary, colors.secondary, colors.tertiary, colors.error),
        colors.primary, colors.error, colors.surfaceContainerHighest, colors.tertiary,
        colors.primary, MaterialTheme.typography.bodySmall, animationScale == 0f,
        MaterialTheme.typography.labelLarge, MaterialTheme.typography.titleMedium)
}

private fun developmentHighlightNode(tree: PluginUiNode, selection: JsonObject?): PluginUiNode? {
    if (selection == null || (selection["generation"] as? JsonPrimitive)?.longOrNull != tree.generation ||
        (selection["renderSequence"] as? JsonPrimitive)?.longOrNull != tree.renderSequence ||
        (selection["pageInstance"] ?: JsonNull) != JsonPrimitive(tree.pageInstance)) return null
    val key = (selection["nodeKey"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val targetPath = (selection["path"] as? JsonPrimitive)?.content
    fun find(node: PluginUiNode, path: String): PluginUiNode? {
        if (if (key != null) node.properties["key"] == JsonPrimitive(key) else path == targetPath) return node
        node.children.forEachIndexed { index, child -> find(child, "$path/$index")?.let { return it } }
        node.slots.forEach { (name, child) -> find(child, "$path/slot:$name")?.let { return it } }
        return null
    }
    return find(tree, "0")
}

@Composable
private fun PluginNode(node: PluginUiNode, context: PluginRenderContext, modifier: Modifier) {
    val allowCanvasPresentation = LocalPluginCanvasPresentationAllowed.current &&
        context.overlays.entries.isEmpty() && node !== context.highlightedNode &&
        node.operations().none { it["op"]?.jsonPrimitive?.content?.let(canvasCompositingModifiers::contains) == true }
    CompositionLocalProvider(LocalPluginCanvasPresentationAllowed provides allowCanvasPresentation) {
        PluginNodeContent(node, context, modifier)
    }
}

private val canvasCompositingModifiers = setOf("alpha", "shadow", "zIndex", "rotate", "scale", "graphicsLayer", "border", "clip")

@Composable
private fun PluginNodeContent(node: PluginUiNode, context: PluginRenderContext, modifier: Modifier) {
    val base = nativePluginModifier(node, context, modifier)
    val decorated = if (node === context.highlightedNode) {
        val color = MaterialTheme.colorScheme.tertiary
        base.drawWithContent {
            drawContent()
            val width = 2.dp.toPx().coerceAtMost(minOf(size.width, size.height))
            if (width > 0) drawRect(color, Offset(width / 2, width / 2), Size(size.width - width, size.height - width), style = Stroke(width))
        }
    } else base
    if (node.type == "VideoPreview" || node.type == "AudioPlayer") {
        key(context.generation, node.type, node.properties["source"]) {
            PluginInlineMedia(node, context, decorated)
        }
        return
    }
    if (node.type == "Canvas" || node.type == "Chart") {
        val handle = requireNotNull(node.graphicsSurface)
        val theme = currentPluginGraphicsTheme()
        SideEffect { if (!handle.state.value.closed) handle.updateTheme(theme) }
        PluginGraphicsSurface(handle, decorated, registerOverlay = { dismiss ->
            val entry = "graphics-table:${handle.graphicsId}" to dismiss
            context.overlays.entries += entry
            AutoCloseable { context.overlays.entries.remove(entry) }
        }, graphTheme = theme)
        return
    }
    when (pluginMaterial3Components.getValue(node.type).family) {
        "layout",
        "primitive" -> PluginMaterialLayout(node, context, decorated)
        "Buttons",
        "Icon buttons",
        "FAB",
        "Extended FAB",
        "FAB menu",
        "Button groups",
        "Segmented buttons",
        "Split buttons" -> PluginMaterialActions(node, context, decorated)
        "Checkbox",
        "Radio button",
        "Switch",
        "Chips",
        "Sliders",
        "Text fields",
        "Date pickers",
        "Time pickers" -> PluginMaterialInputs(node, context, decorated)
        "Badges",
        "Loading indicator",
        "Progress indicators",
        "Snackbar",
        "Tooltips",
        "Cards",
        "Carousel",
        "Dialogs",
        "Divider",
        "Lists" -> PluginMaterialContent(node, context, decorated)
        "Bottom sheets",
        "Side sheets",
        "Navigation drawer" ->
            if (node.type == "NavigationDrawerItem")
                PluginMaterialNavigation(node, context, decorated)
            else PluginMaterialPanels(node, context, decorated)
        else -> PluginMaterialNavigation(node, context, decorated)
    }
}

internal fun PluginUiNode.initial(): JsonObject =
    (properties["controller"] as? JsonObject)?.get("initial") as? JsonObject
        ?: JsonObject(emptyMap())

internal fun JsonObject.string(name: String, default: String = "") =
    (get(name) as? JsonPrimitive)?.contentOrNull ?: default

internal fun JsonObject.flag(name: String, default: Boolean = false) =
    (get(name) as? JsonPrimitive)?.booleanOrNull ?: default

internal fun JsonObject.integer(name: String, default: Int = 0) =
    (get(name) as? JsonPrimitive)?.intOrNull ?: default

internal fun JsonObject.millis(name: String) = (get(name) as? JsonPrimitive)?.longOrNull

internal fun controllerState(vararg entries: Pair<String, JsonElement>) =
    JsonObject(entries.toMap())

/** Bounded native command actor; descriptor re-renders never cancel an in-flight animation. */
@Composable
internal fun PluginControllerEffect(
    node: PluginUiNode,
    context: PluginRenderContext,
    state: () -> JsonObject,
    settled: () -> Boolean = { true },
    mediaCommand: (suspend (String, JsonElement, PluginVideoPreviewOrigin?) -> JsonElement)? = null,
    execute: suspend (String, JsonElement) -> JsonElement = { _, _ -> error("Unknown controller command") },
) {
    if ("controller" !in node.properties) return
    val latestContext by rememberUpdatedState(context)
    val latestNode by rememberUpdatedState(node)
    val latestState by rememberUpdatedState(state)
    val latestSettled by rememberUpdatedState(settled)
    val latestExecute by rememberUpdatedState(execute)
    val latestMediaCommand by rememberUpdatedState(mediaCommand)
    val queue = remember(context.generation, node.text("key")) { Channel<Pair<JsonObject, PluginVideoPreviewOrigin?>>(16) }
    var enqueued by remember(queue) { mutableLongStateOf(0) }
    SideEffect {
        val commands =
            (node.properties.getValue("controller") as JsonObject)["commands"] as JsonArray
        commands.filterIsInstance<JsonObject>().forEach { command ->
            val id = command.getValue("id").jsonPrimitive.long
            if (id > enqueued && queue.trySend(command to context.frame.mediaGesture).isSuccess) enqueued = id
        }
    }
    DisposableEffect(queue) { onDispose { queue.close() } }
    LaunchedEffect(queue) {
        suspend fun perform(command: JsonObject, origin: PluginVideoPreviewOrigin?) {
            var result: JsonElement = JsonNull
            var failure: String? = null
            try {
                val method = command.getValue("method").jsonPrimitive.content
                val args = command.getValue("args")
                result = latestMediaCommand?.invoke(method, args, origin) ?: latestExecute(method, args)
            } catch (cancelled: CancellationException) {
                coroutineContext.ensureActive()
                failure = "Controller operation interrupted"
            } catch (error: Exception) {
                failure = error.message ?: "Controller command failed"
            }
            latestContext.emit(
                latestNode,
                "onStateChange",
                buildJsonObject {
                    put("state", latestState())
                    put("commandId", command.getValue("id"))
                    put("result", result)
                    failure?.let { put("error", it) }
                },
            )
        }
        for ((command, origin) in queue) {
            val kind = (latestNode.properties["controller"] as JsonObject).string("kind")
            val method = command.string("method")
            if (
                kind == "snackbar" && method == "showSnackbar" ||
                    kind == "tooltip" && method == "show"
            )
                launch { perform(command, origin) }
            else perform(command, origin)
        }
    }
    LaunchedEffect(queue) {
        snapshotFlow { if (latestSettled()) latestState() else null }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { current ->
                latestContext.emit(
                    latestNode,
                    "onStateChange",
                    buildJsonObject { put("state", current) },
                )
            }
    }
}
