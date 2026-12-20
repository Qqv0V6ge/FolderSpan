@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3ComponentOverrideApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import com.folderspan.plugin.PluginUiNode
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Layers share the plugin's owner, constraints and clipping, including nested modal content. */
internal class PluginPageLayer {
    var modal by mutableStateOf(true)
    var content by mutableStateOf<@Composable () -> Unit>({}, neverEqualPolicy())
}

@Composable
internal fun PluginPageLayer(host: PluginOverlayHost, modal: Boolean = true, content: @Composable () -> Unit) {
    val locals = currentCompositionLocalContext
    val layer = remember(host) { PluginPageLayer() }
    layer.modal = modal
    layer.content = { CompositionLocalProvider(locals, content = content) }
    DisposableEffect(host, layer) {
        host.layers.add(layer)
        onDispose { host.layers.remove(layer) }
    }
}

@Composable
internal fun PluginPageLayers(host: PluginOverlayHost, page: (@Composable () -> Unit)? = null) {
    val restoreTarget = host.focusRestoreTarget
    LaunchedEffect(host, restoreTarget) {
        if (restoreTarget != null) {
            // Restore after the removed layer's focus nodes have detached.
            withFrameNanos {}
            if (
                host.coordinates?.isAttached == true &&
                    restoreTarget == (host.focusStack.lastOrNull() ?: host.pageFocus)
            ) {
                if (!restoreTarget.restoreFocusedChild()) restoreTarget.requestFocus()
            }
            host.focusRestoreTarget = null
        }
    }
    // Keep covered content mounted for focus restoration, but expose only reachable actions.
    val layers = host.layers.toList()
    val topModal = layers.indexOfLast { it.modal }
    val covered = Modifier.clearAndSetSemantics { hideFromAccessibility() }
    if (page != null) Box(if (topModal >= 0) covered else Modifier) { page() }
    layers.forEachIndexed { index, layer ->
        key(layer) { Box(if (index < topModal) covered else Modifier) { layer.content() } }
    }
}

@Composable
internal fun PluginPageModal(
    host: PluginOverlayHost,
    dismiss: () -> Unit,
    dismissOnClickOutside: Boolean = true,
    scrim: Color = MaterialTheme.colorScheme.scrim.copy(alpha = .32f),
    alignment: Alignment = Alignment.Center,
    horizontalMargin: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    PluginPageLayer(host) {
        val focus = pluginLayerFocus(host)
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Box(
                Modifier.matchParentSize().background(scrim).pointerInput(
                    dismissOnClickOutside,
                    dismiss,
                ) {
                    detectTapGestures { if (dismissOnClickOutside) dismiss() }
                }
            )
            Box(
                Modifier.align(alignment)
                    .padding(horizontal = horizontalMargin)
                    .pluginModalFocus(focus)
                    .semantics { dialog() }
                    .pointerInput(Unit) { detectTapGestures {} },
                content = content,
            )
        }
    }
}

private fun Modifier.pluginModalFocus(focus: FocusRequester): Modifier =
    focusRequester(focus).focusProperties {
        onExit = {
            if (requestedFocusDirection == FocusDirection.Next || requestedFocusDirection == FocusDirection.Previous)
                cancelFocusChange()
        }
    }.focusable()

@Composable
private fun pluginLayerFocus(host: PluginOverlayHost): FocusRequester {
    val focus = remember { FocusRequester() }
    DisposableEffect(host, focus) {
        val previous = host.focusStack.lastOrNull() ?: host.pageFocus
        previous.saveFocusedChild()
        host.focusRestoreTarget = null
        host.focusStack.add(focus)
        onDispose {
            val wasTop = host.focusStack.lastOrNull() == focus
            host.focusStack.remove(focus)
            if (wasTop && host.coordinates?.isAttached == true)
                host.focusRestoreTarget = host.focusStack.lastOrNull() ?: host.pageFocus
        }
    }
    LaunchedEffect(focus) { focus.requestFocus() }
    return focus
}

internal class PluginPageDialogOverride(private val host: PluginOverlayHost) :
    BasicAlertDialogOverride {
    @Composable
    override fun BasicAlertDialogOverrideScope.BasicAlertDialog() {
        val defaultWidth = properties.usePlatformDefaultWidth
        PluginPageModal(
            host, onDismissRequest, properties.dismissOnClickOutside,
            horizontalMargin = if (defaultWidth) 16.dp else 0.dp,
        ) {
            Box(
                Modifier
                    .clipToBounds()
                    .focusRestorer()
                    // Fixed-width pickers opt out of the default dialog width.
                    .then(if (defaultWidth) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                    .sizeIn(minWidth = 280.dp, maxWidth = 560.dp)
                    .then(modifier),
                propagateMinConstraints = true,
            ) {
                content()
            }
        }
    }
}

internal class PluginPageRailOverride(private val host: PluginOverlayHost) :
    ModalWideNavigationRailOverride {
    @Composable
    override fun ModalWideNavigationRailOverrideScope.ModalWideNavigationRail() {
        val scope = rememberCoroutineScope()
        val expanded =
            state.targetValue == WideNavigationRailValue.Expanded ||
                state.currentValue == WideNavigationRailValue.Expanded
        if (!shouldHideOnCollapse && !expanded) {
            WideNavigationRail(
                modifier,
                state,
                collapsedShape,
                colors,
                header,
                windowInsets = WindowInsets(0),
                arrangement = arrangement,
                contentPadding = contentPadding,
                content = content,
            )
        }
        if (expanded)
            PluginPageModal(
                host,
                { scope.launch { state.collapse() } },
                scrim = colors.modalScrimColor,
                alignment = Alignment.CenterStart,
            ) {
                WideNavigationRail(
                    modifier.fillMaxHeight(),
                    state,
                    expandedShape,
                    colors,
                    header,
                    WindowInsets(0),
                    arrangement,
                    contentPadding,
                    content,
                )
            }
    }
}

/** Anchor coordinates are relative to this page, never to the application window. */
@Composable
internal fun pluginPageAnchor(host: PluginOverlayHost): Pair<State<Rect>, Modifier> {
    val bounds = remember { mutableStateOf(Rect.Zero) }
    val modifier =
        Modifier.onGloballyPositioned { coordinates ->
            val root = host.coordinates
            if (root != null && root.isAttached && coordinates.isAttached)
                bounds.value = root.localBoundingBoxOf(coordinates, clipBounds = false)
        }
    return bounds to modifier
}

@Composable
internal fun PluginPageAnchoredLayer(
    host: PluginOverlayHost,
    anchor: State<Rect>,
    dismiss: () -> Unit,
    modal: Boolean = true,
    position: String = "below",
    offset: DpOffset = DpOffset.Zero,
    scrim: Color = Color.Transparent,
    content: @Composable () -> Unit,
) {
    PluginPageLayer(host, modal = modal) {
        val direction = LocalLayoutDirection.current
        val focus = if (modal) pluginLayerFocus(host) else null
        Box(Modifier.fillMaxSize().clipToBounds()) {
            if (modal)
                Box(
                    Modifier.matchParentSize().background(scrim).pointerInput(dismiss) {
                        detectTapGestures { dismiss() }
                    }
                )
            Layout(
                content = {
                    Box(
                        Modifier.clipToBounds()
                            .then(
                                if (focus != null)
                                    Modifier.pluginModalFocus(focus)
                                else Modifier
                            )
                            .pointerInput(Unit) { detectTapGestures {} }
                    ) {
                        content()
                    }
                }
            ) { measurables, constraints ->
                val rect = anchor.value
                val anchorWidth = rect.width.roundToInt().coerceIn(0, constraints.maxWidth)
                val item = measurables.single().measure(
                    constraints.copy(
                        minWidth = 0,
                        minHeight = 0,
                        maxWidth = if (position == "over" && anchorWidth > 0) anchorWidth else constraints.maxWidth,
                    )
                )
                val gapX = offset.x.roundToPx()
                val gapY = offset.y.roundToPx()
                val x =
                    when (position) {
                        "left" -> rect.left.toInt() - item.width - gapX
                        "right" -> rect.right.toInt() + gapX
                        "above",
                        "tooltipBelow" -> ((rect.left + rect.right - item.width) / 2).toInt()
                        else ->
                            if (direction == LayoutDirection.Ltr) rect.left.toInt() + gapX
                            else rect.right.toInt() - item.width - gapX
                    }
                val y =
                    when (position) {
                        "over" -> rect.top.toInt() + gapY
                        "above" -> rect.top.toInt() - item.height - gapY
                        "left",
                        "right" -> ((rect.top + rect.bottom - item.height) / 2).toInt()
                        else ->
                            if (
                                rect.bottom + item.height + gapY <= constraints.maxHeight ||
                                    position == "tooltipBelow"
                            )
                                rect.bottom.toInt() + gapY
                            else rect.top.toInt() - item.height - gapY
                    }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    item.place(
                        x.coerceIn(0, (constraints.maxWidth - item.width).coerceAtLeast(0)),
                        y.coerceIn(0, (constraints.maxHeight - item.height).coerceAtLeast(0)),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PluginPageMenu(
    host: PluginOverlayHost,
    anchor: State<Rect>,
    dismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    shape: Shape = MenuDefaults.shape,
    color: Color = MenuDefaults.containerColor,
    tonalElevation: Dp = MenuDefaults.TonalElevation,
    shadowElevation: Dp = MenuDefaults.ShadowElevation,
    expanded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = expanded
    val transition = rememberTransition(visible, label = "Plugin menu")
    val scaleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val alphaSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val scale by transition.animateFloat(transitionSpec = { scaleSpec }) { if (it) 1f else .8f }
    val alpha by transition.animateFloat(transitionSpec = { alphaSpec }) { if (it) 1f else 0f }
    val direction = LocalLayoutDirection.current
    if (!visible.currentState && !visible.targetState) return
    PluginPageAnchoredLayer(host, anchor, dismiss, offset = offset) {
        Surface(
            modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                transformOrigin =
                    TransformOrigin(if (direction == LayoutDirection.Ltr) 0f else 1f, 0f)
            },
            shape,
            color,
            tonalElevation = tonalElevation,
            shadowElevation = shadowElevation,
        ) {
            Column(
                Modifier.width(IntrinsicSize.Max)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun PluginPageTooltipBox(
    node: PluginUiNode,
    context: PluginRenderContext,
    state: TooltipState,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    DisposableEffect(state) { onDispose { state.onDispose() } }
    val scope = rememberCoroutineScope()
    val (anchor, anchorModifier) = pluginPageAnchor(context.overlays)
    var inputModifier: Modifier = Modifier
    if (node.flag("enableUserInput", true)) {
        inputModifier =
            Modifier.pointerInput(state) {
                    coroutineScope {
                        awaitEachGesture {
                            val down =
                                awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial,
                                )
                            if (down.type != PointerType.Mouse) {
                                val up =
                                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                        waitForUpOrCancellation(pass = PointerEventPass.Initial)
                                    }
                                if (up == null && currentEvent.changes.any { it.pressed }) {
                                    scope.launch { state.show() }
                                    waitForUpOrCancellation(pass = PointerEventPass.Initial)
                                        ?.consume()
                                }
                            }
                        }
                    }
                }
                .pointerInput(state) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Enter) scope.launch { state.show() }
                            else if (event.type == PointerEventType.Exit && !state.isPersistent)
                                state.dismiss()
                        }
                    }
                }
                .onFocusChanged {
                    if (it.hasFocus) scope.launch { state.show() }
                    else if (!state.isPersistent) state.dismiss()
                }
                .semantics {
                    onLongClick {
                        scope.launch { state.show() }
                        true
                    }
                }
    }
    Box(modifier.then(anchorModifier).then(inputModifier)) { content() }
    val transition = rememberTransition(state.transition, label = "Plugin tooltip")
    val scaleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val alphaSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val scale by transition.animateFloat(transitionSpec = { scaleSpec }) { if (it) 1f else .8f }
    val alpha by transition.animateFloat(transitionSpec = { alphaSpec }) { if (it) 1f else 0f }
    if (state.isVisible)
        PluginPageAnchoredLayer(
            context.overlays,
            anchor,
            { state.dismiss() },
            modal = node.slots["tooltip"]?.slots?.containsKey("action") == true,
            position =
                if (node.text("position") == "below") "tooltipBelow"
                else node.text("position", "above"),
            offset = DpOffset(node.number("spacing", 4f).dp, node.number("spacing", 4f).dp),
        ) {
            Box(
                Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                }
            ) {
                context.slot(node, "tooltip")
            }
        }
}
