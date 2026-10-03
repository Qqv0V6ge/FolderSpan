package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.folderspan.image.decodeImage
import com.folderspan.plugin.*
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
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

internal fun pluginIcon(name: String?): ImageVector =
    pluginBuiltinIcons[name] ?: Icons.Default.Extension

internal fun decodePluginIcon(bytes: ByteArray?): ImageBitmap? =
    bytes?.let {
        runCatching {
                validatePluginIconBytes(it)
                decodeImage(it).getOrThrow()
            }
            .getOrNull()
    }

@Composable
internal fun PluginIcon(
    name: String?,
    bytes: ByteArray? = null,
    modifier: Modifier = Modifier.size(24.dp),
    contentDescription: String? = null,
    tint: Color = LocalContentColor.current,
) {
    val bitmap = remember(name, bytes) { decodePluginIcon(bytes) }
    if (bitmap != null) Image(bitmap, contentDescription, modifier)
    else Icon(pluginIcon(name), contentDescription, modifier, tint = tint)
}

@Composable
internal fun PluginPackageIcon(
    plugin: InstalledPlugin,
    repository: PluginRepository?,
    name: String?,
    modifier: Modifier = Modifier.size(24.dp),
    tint: Color = LocalContentColor.current,
) {
    val path = runCatching { pluginIconAssetPath(name) }.getOrNull()
    val bytes by
        produceState<ByteArray?>(null, repository, plugin.manifest, plugin.developmentBuild, path) {
            value = null
            if (repository != null && path != null) {
                try {
                    value = repository.readIcon(plugin.manifest.id, path)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    /* Removed or unreadable packages retain the fallback icon. */
                }
            }
        }
    PluginIcon(name, bytes, modifier, tint = tint)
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
)

internal class PluginInputState(initial: String) {
    var value by mutableStateOf(TextFieldValue(initial))
    var controlled = initial
    var editedAt = 0L

    fun accept(text: String, acknowledged: Long) {
        if (text == controlled || acknowledged < editedAt) return
        controlled = text
        if (value.text != text)
            value =
                TextFieldValue(
                    text,
                    TextRange(
                        minOf(value.selection.start, text.length),
                        minOf(value.selection.end, text.length),
                    ),
                )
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
        val keys = mutableSetOf<String>()
        fun visit(node: PluginUiNode) {
            keys.add(node.text("key"))
            node.children.forEach(::visit)
            node.slots.values.forEach(::visit)
        }
        visit(tree)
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
    val frame: PluginUiNode,
    val images: Map<String, ByteArray>,
    val onEvent: (PluginNodeEvent) -> Unit,
    val viewState: PluginViewState,
    val overlays: PluginOverlayHost,
) {
    fun emit(node: PluginUiNode, property: String, value: JsonElement = JsonNull) {
        val id = (node.properties[property] as? JsonPrimitive)?.content ?: return
        val event =
            PluginNodeEvent(
                id,
                node.text("key"),
                property,
                value,
                frame.generation,
                ++viewState.sequence,
            )
        viewState.inputs[node.text("key")]?.editedAt = event.sequence
        onEvent(event)
    }

    @Composable
    fun render(node: PluginUiNode, modifier: Modifier = Modifier) {
        key(node.text("key")) { PluginNode(node, this, modifier) }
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
) {
    viewState.prepare(tree)
    viewState.sequence = maxOf(viewState.sequence, tree.eventSequence)
    SideEffect { viewState.retain(tree) }
    val resetKey = rememberUpdatedState(tree.resetViewState)
    var stateEpoch by remember { mutableLongStateOf(0) }
    LaunchedEffect(tree.generation) { if (resetKey.value) stateEpoch++ }
    val context = PluginRenderContext(tree, images, onEvent, viewState, overlays)
    MaterialExpressiveTheme(colorScheme = MaterialTheme.colorScheme) {
        CompositionLocalProvider(
            LocalBasicAlertDialogOverride provides
                remember(overlays) { PluginPageDialogOverride(overlays) },
            LocalModalWideNavigationRailOverride provides
                remember(overlays) { PluginPageRailOverride(overlays) },
        ) {
            Box(
                modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .focusRequester(overlays.pageFocus)
                    .focusGroup()
                    .onGloballyPositioned { overlays.coordinates = it }
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.Escape && overlays.entries.isNotEmpty()) {
                            if (event.type == KeyEventType.KeyUp) overlays.dismissTop()
                            true
                        } else false
                    }
            ) {
                key(stateEpoch) { context.render(tree) }
                PluginPageLayers(overlays)
            }
        }
    }
}

@Composable
private fun PluginNode(node: PluginUiNode, context: PluginRenderContext, modifier: Modifier) {
    val decorated = nativePluginModifier(node, context, modifier)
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
    execute: suspend (String, JsonElement) -> JsonElement,
) {
    if ("controller" !in node.properties) return
    val latestContext by rememberUpdatedState(context)
    val latestNode by rememberUpdatedState(node)
    val latestState by rememberUpdatedState(state)
    val latestSettled by rememberUpdatedState(settled)
    val latestExecute by rememberUpdatedState(execute)
    val queue = remember(context.frame.generation, node.text("key")) { Channel<JsonObject>(16) }
    var enqueued by remember(queue) { mutableLongStateOf(0) }
    SideEffect {
        val commands =
            (node.properties.getValue("controller") as JsonObject)["commands"] as JsonArray
        commands.filterIsInstance<JsonObject>().forEach { command ->
            val id = command.getValue("id").jsonPrimitive.long
            if (id > enqueued && queue.trySend(command).isSuccess) enqueued = id
        }
    }
    DisposableEffect(queue) { onDispose { queue.close() } }
    LaunchedEffect(queue) {
        suspend fun perform(command: JsonObject) {
            var result: JsonElement = JsonNull
            var failure: String? = null
            try {
                result =
                    latestExecute(
                        command.getValue("method").jsonPrimitive.content,
                        command.getValue("args"),
                    )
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
        for (command in queue) {
            val kind = (latestNode.properties["controller"] as JsonObject).string("kind")
            val method = command.string("method")
            if (
                kind == "snackbar" && method == "showSnackbar" ||
                    kind == "tooltip" && method == "show"
            )
                launch { perform(command) }
            else perform(command)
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
