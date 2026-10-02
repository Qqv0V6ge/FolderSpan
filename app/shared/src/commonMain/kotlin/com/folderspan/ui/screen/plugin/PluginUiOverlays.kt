package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal enum class PluginOverlayKind { Modal, Drawer, Anchored, Menu, Tooltip }

internal class PluginOverlayAnchor {
    var bounds by mutableStateOf(Rect.Zero)
    private val focus = FocusRequester()
    val modifier = Modifier.focusRequester(focus).onGloballyPositioned { bounds = it.boundsInRoot() }
    fun restoreFocus(): Boolean = runCatching { focus.requestFocus() }.getOrDefault(false)
}

@Composable
internal fun rememberPluginOverlayAnchor() = remember { PluginOverlayAnchor() }

internal data class PluginOverlayConfig(
    val kind: PluginOverlayKind,
    val anchor: PluginOverlayAnchor?,
    val dismissOnBackdrop: Boolean,
    val maxWidth: Dp,
    val onDismiss: () -> Unit,
)

internal class PluginOverlayEntry(
    val config: State<PluginOverlayConfig>,
    val content: State<@Composable () -> Unit>,
)

internal class PluginOverlayHost {
    val entries = mutableStateListOf<PluginOverlayEntry>()
    val contentFocus = FocusRequester()
    var origin by mutableStateOf(Offset.Zero)
    val topBlockingEntry get() = entries.lastOrNull { it.config.value.kind != PluginOverlayKind.Tooltip }
    fun dismissTop(): Boolean {
        val entry = entries.lastOrNull() ?: return false
        entry.config.value.onDismiss()
        return true
    }
}

internal val LocalPluginOverlayHost = staticCompositionLocalOf<PluginOverlayHost> { error("Plugin overlays require a page host") }

@Composable
internal fun PluginOverlay(
    visible: Boolean,
    kind: PluginOverlayKind = PluginOverlayKind.Modal,
    anchor: PluginOverlayAnchor? = null,
    dismissOnBackdrop: Boolean = true,
    maxWidth: Dp = 560.dp,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val host = LocalPluginOverlayHost.current
    val config = rememberUpdatedState(PluginOverlayConfig(kind, anchor, dismissOnBackdrop, maxWidth, onDismiss))
    val currentContent = rememberUpdatedState(content)
    val entry = remember(host) { PluginOverlayEntry(config, currentContent) }
    DisposableEffect(host, entry, visible) {
        if (visible) host.entries.add(entry)
        onDispose { host.entries.remove(entry) }
    }
}

@Composable
internal fun PluginOverlayLayers(host: PluginOverlayHost) {
    val focusManager = LocalFocusManager.current
    val inputModeManager = LocalInputModeManager.current
    val top = host.topBlockingEntry
    var previousTop by remember(host) { mutableStateOf<PluginOverlayEntry?>(null) }
    LaunchedEffect(top) {
        if (top == null && previousTop != null) {
            if (previousTop?.config?.value?.anchor?.restoreFocus() != true) host.contentFocus.requestFocus()
        }
        previousTop = top
    }
    host.entries.toList().forEach { entry -> key(entry) {
        val config = entry.config.value
        val tooltip = config.kind == PluginOverlayKind.Tooltip
        val focus = remember { FocusRequester() }
        val contentFocus = remember { FocusRequester() }
        val interaction = remember { MutableInteractionSource() }
        var layerFocused by remember { mutableStateOf(false) }
        var arrowDirection by remember { mutableStateOf<FocusDirection?>(null) }
        Box(Modifier.fillMaxSize().clipToBounds().testTag("plugin-overlay-layer").then(
            if (tooltip) Modifier else Modifier.focusProperties {
                onEnter = { if (entry !== host.topBlockingEntry) cancelFocusChange() }
                onExit = { if (arrowDirection != null) cancelFocusChange() }
            }.focusGroup().onPreviewKeyEvent {
                if (it.key == Key.Escape) {
                    if (it.type == KeyEventType.KeyUp) config.onDismiss()
                    true
                } else if (config.kind == PluginOverlayKind.Menu && it.type == KeyEventType.KeyDown && it.key in setOf(Key.DirectionDown, Key.DirectionUp)) {
                    inputModeManager.requestInputMode(InputMode.Keyboard)
                    val direction = if (it.key == Key.DirectionDown) FocusDirection.Next else FocusDirection.Previous
                    arrowDirection = direction
                    try {
                        if (!focusManager.moveFocus(direction) || layerFocused) {
                            // Enter the menu from its edge without stopping on the layer itself.
                            contentFocus.requestFocus(if (it.key == Key.DirectionDown) FocusDirection.Down else FocusDirection.Up)
                        }
                    } finally { arrowDirection = null }
                    true
                } else false
            }.onFocusChanged { layerFocused = it.isFocused }.focusRequester(focus).focusable()
        )) {
            if (!tooltip) {
                Box(Modifier.matchParentSize()
                    .background(if (config.kind in setOf(PluginOverlayKind.Modal, PluginOverlayKind.Drawer)) MaterialTheme.colorScheme.scrim.copy(alpha = .35f) else androidx.compose.ui.graphics.Color.Transparent)
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = interaction, indication = null) { if (config.dismissOnBackdrop) config.onDismiss() })
            }
            Layout(content = {
                Surface(Modifier.focusRequester(contentFocus).focusGroup().testTag("plugin-overlay-surface").semantics {
                    contentDescription = if (tooltip) "插件页面提示" else "插件页面弹层"
                }, shape = if (config.kind == PluginOverlayKind.Drawer) androidx.compose.ui.graphics.RectangleShape else MaterialTheme.shapes.small,
                    color = if (tooltip) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (tooltip) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                    shadowElevation = if (tooltip) 0.dp else 6.dp,
                ) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) { entry.content.value() }
                }
            }, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
                val inset = if (config.kind == PluginOverlayKind.Drawer) 0 else 8.dp.roundToPx()
                val availableWidth = (constraints.maxWidth - inset * 2).coerceAtLeast(0)
                val availableHeight = (constraints.maxHeight - inset * 2).coerceAtLeast(0)
                val maxWidth = minOf(availableWidth, when (config.kind) {
                    PluginOverlayKind.Modal -> config.maxWidth.roundToPx()
                    PluginOverlayKind.Drawer -> 480.dp.roundToPx()
                    else -> 400.dp.roundToPx()
                })
                val anchorBounds = config.anchor?.bounds?.translate(-host.origin)
                val minWidth = when (config.kind) {
                    PluginOverlayKind.Modal, PluginOverlayKind.Drawer -> maxWidth
                    PluginOverlayKind.Anchored, PluginOverlayKind.Menu -> anchorBounds?.width?.roundToInt()?.coerceIn(0, maxWidth) ?: 0
                    PluginOverlayKind.Tooltip -> 0
                }
                val panel = measurables.single().measure(Constraints(minWidth = minWidth, maxWidth = maxWidth,
                    minHeight = if (config.kind == PluginOverlayKind.Drawer) availableHeight else 0, maxHeight = availableHeight))
                val x = when (config.kind) {
                    PluginOverlayKind.Modal -> (constraints.maxWidth - panel.width) / 2
                    PluginOverlayKind.Drawer -> if (layoutDirection == LayoutDirection.Rtl) 0 else constraints.maxWidth - panel.width
                    else -> (anchorBounds?.left?.roundToInt() ?: inset).coerceIn(inset, (constraints.maxWidth - panel.width - inset).coerceAtLeast(inset))
                }
                val y = when (config.kind) {
                    PluginOverlayKind.Modal -> (constraints.maxHeight - panel.height) / 2
                    PluginOverlayKind.Drawer -> 0
                    else -> {
                        val below = (anchorBounds?.bottom?.roundToInt() ?: inset) + 4.dp.roundToPx()
                        val above = (anchorBounds?.top?.roundToInt() ?: inset) - panel.height - 4.dp.roundToPx()
                        (if (below + panel.height <= constraints.maxHeight - inset) below else above)
                            .coerceIn(inset, (constraints.maxHeight - panel.height - inset).coerceAtLeast(inset))
                    }
                }
                layout(constraints.maxWidth, constraints.maxHeight) { panel.place(x, y) }
            }
        }
        LaunchedEffect(entry, top) { if (!tooltip && entry === top) focus.requestFocus() }
    } }
}

@Composable
internal fun PluginTooltip(
    text: String,
    modifier: Modifier = Modifier,
    interaction: MutableInteractionSource? = null,
    content: @Composable () -> Unit,
) {
    val source = interaction ?: remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    var visible by remember { mutableStateOf(false) }
    val anchor = rememberPluginOverlayAnchor()
    LaunchedEffect(hovered, focused) {
        if (hovered || focused) { delay(500); visible = true } else visible = false
    }
    Box(modifier.then(anchor.modifier).hoverable(source)) { content() }
    PluginOverlay(visible && text.isNotEmpty(), PluginOverlayKind.Tooltip, anchor, onDismiss = { visible = false }) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
    }
}
