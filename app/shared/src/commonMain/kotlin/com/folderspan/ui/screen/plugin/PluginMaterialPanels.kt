@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

@Composable
internal fun PluginMaterialPanels(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    when (node.type) {
        "ModalBottomSheet",
        "BottomSheetScaffold" -> {
            val initialValue =
                when (node.initial().string("value")) {
                    "expanded" -> SheetValue.Expanded
                    "partial" -> SheetValue.PartiallyExpanded
                    else -> SheetValue.Hidden
                }
            val state =
                rememberBottomSheetState(
                    initialValue = initialValue,
                    enabledValues =
                        if (node.flag("skipPartiallyExpanded"))
                            setOf(SheetValue.Hidden, SheetValue.Expanded)
                        else
                            setOf(
                                SheetValue.Hidden,
                                SheetValue.PartiallyExpanded,
                                SheetValue.Expanded,
                            ),
                )
            var present by remember { mutableStateOf(initialValue != SheetValue.Hidden) }
            val dismiss = {
                scope.launch {
                    state.hide()
                    present = false
                    context.emit(node, "onDismissRequest")
                }
                Unit
            }
            PluginControllerEffect(
                node,
                context,
                {
                    controllerState(
                        "value" to
                            JsonPrimitive(
                                when (state.currentValue) {
                                    SheetValue.Hidden -> "hidden"
                                    SheetValue.PartiallyExpanded -> "partial"
                                    else -> "expanded"
                                }
                            )
                    )
                },
            ) { method, _ ->
                if (node.type == "ModalBottomSheet" && method != "hide" && !present) {
                    present = true
                    snapshotFlow { state.isVisible }.first { it }
                }
                when (method) {
                    "hide" -> {
                        state.hide()
                        present = false
                    }
                    "expand" -> state.expand()
                    "partialExpand" -> state.partialExpand()
                    "show" -> if (node.type == "BottomSheetScaffold") state.show()
                }
                JsonNull
            }
            PluginOverlayRegistration(context.overlays, node, state.isVisible, dismiss)
            val handle =
                context.slotContent(node, "dragHandle") ?: { BottomSheetDefaults.DragHandle() }
            val shape = pluginShape(node.text("shape"), BottomSheetDefaults.ExpandedShape)
            val color = node.componentColor("containerColor", BottomSheetDefaults.ContainerColor)
            if (node.type == "ModalBottomSheet") {
                if (present) {
                    PluginPageModal(
                        context.overlays,
                        dismiss,
                        node.flag("dismissOnClickOutside", true),
                        node.color("scrimColor", BottomSheetDefaults.ScrimColor),
                        Alignment.TopCenter,
                    ) {
                        BottomSheet(
                            onDismissRequest = {
                                present = false
                                context.emit(node, "onDismissRequest")
                            },
                            modifier = modifier,
                            state = state,
                            maxWidth =
                                node.number("maxWidth", BottomSheetDefaults.SheetMaxWidth.value).dp,
                            gesturesEnabled = node.flag("gesturesEnabled", true),
                            backHandlerEnabled = false,
                            contentWindowInsets = { WindowInsets(0) },
                            shape = shape,
                            containerColor = color,
                            contentColor =
                                node.componentColor("contentColor", contentColorFor(color)),
                            dragHandle = handle,
                        ) {
                            context.slot(node, "content")
                        }
                        LaunchedEffect(state) { if (!state.isVisible) state.show() }
                    }
                }
            } else
                BottomSheetScaffold(
                    sheetContent = { context.slot(node, "sheetContent") },
                    modifier = modifier,
                    scaffoldState = rememberBottomSheetScaffoldState(bottomSheetState = state),
                    sheetPeekHeight =
                        node
                            .number("sheetPeekHeight", BottomSheetDefaults.SheetPeekHeight.value)
                            .dp,
                    sheetMaxWidth =
                        node.number("maxWidth", BottomSheetDefaults.SheetMaxWidth.value).dp,
                    sheetShape = shape,
                    sheetContainerColor = color,
                    sheetContentColor = node.componentColor("contentColor", contentColorFor(color)),
                    sheetSwipeEnabled = node.flag("gesturesEnabled", true),
                    sheetDragHandle = handle,
                    topBar = context.slotContent(node, "topBar"),
                    snackbarHost = {
                        if ("snackbarHost" in node.slots) context.slot(node, "snackbarHost")
                        else SnackbarHost(it)
                    },
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                        context.slot(node, "content")
                    }
                }
        }
        "StandardSideSheet",
        "ModalSideSheet" -> PluginMaterialSideSheet(node, context, modifier)
        "ModalNavigationDrawer",
        "DismissibleNavigationDrawer" -> {
            val state =
                rememberDrawerState(
                    if (node.initial().string("value") == "open") DrawerValue.Open
                    else DrawerValue.Closed
                )
            PluginControllerEffect(
                node,
                context,
                {
                    controllerState(
                        "value" to JsonPrimitive(if (state.isOpen) "open" else "closed")
                    )
                },
            ) { method, _ ->
                if (method == "open") state.open() else state.close()
                JsonNull
            }
            PluginOverlayRegistration(context.overlays, node, state.isOpen) {
                scope.launch { state.close() }
                Unit
            }
            if (node.type == "ModalNavigationDrawer")
                ModalNavigationDrawer(
                    drawerContent = { context.slot(node, "drawerContent") },
                    modifier = modifier,
                    drawerState = state,
                    gesturesEnabled = node.flag("gesturesEnabled", true),
                    scrimColor = node.color("scrimColor", DrawerDefaults.scrimColor),
                ) {
                    context.slot(node, "content")
                }
            else
                DismissibleNavigationDrawer(
                    drawerContent = { context.slot(node, "drawerContent") },
                    modifier = modifier,
                    drawerState = state,
                    gesturesEnabled = node.flag("gesturesEnabled", true),
                ) {
                    context.slot(node, "content")
                }
        }
        "PermanentNavigationDrawer" ->
            PermanentNavigationDrawer(
                drawerContent = { context.slot(node, "drawerContent") },
                modifier = modifier,
            ) {
                context.slot(node, "content")
            }
        "ModalDrawerSheet" ->
            ModalDrawerSheet(
                modifier,
                drawerShape = pluginShape(node.text("shape"), DrawerDefaults.shape),
                drawerContainerColor =
                    node.componentColor("containerColor", DrawerDefaults.modalContainerColor),
                drawerContentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                DrawerDefaults.modalContainerColor,
                            )
                        ),
                    ),
            ) {
                context.slot(node, "content")
            }
        "DismissibleDrawerSheet" ->
            DismissibleDrawerSheet(
                modifier,
                drawerShape =
                    pluginShape(node.text("shape"), androidx.compose.ui.graphics.RectangleShape),
                drawerContainerColor =
                    node.componentColor("containerColor", DrawerDefaults.standardContainerColor),
                drawerContentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                DrawerDefaults.standardContainerColor,
                            )
                        ),
                    ),
            ) {
                context.slot(node, "content")
            }
        "PermanentDrawerSheet" ->
            PermanentDrawerSheet(
                modifier,
                drawerShape =
                    pluginShape(node.text("shape"), androidx.compose.ui.graphics.RectangleShape),
                drawerContainerColor =
                    node.componentColor("containerColor", DrawerDefaults.standardContainerColor),
                drawerContentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                DrawerDefaults.standardContainerColor,
                            )
                        ),
                    ),
            ) {
                context.slot(node, "content")
            }
    }
}

/**
 * Official side-sheet tokens: docked 256dp; detached 16dp margin; standard surface/0dp, modal
 * surfaceContainerLow/1dp and large corners on the inner edge.
 * https://github.com/material-components/material-components-android/tree/master/lib/java/com/google/android/material/sidesheet/res/values
 */
@Composable
private fun PluginMaterialSideSheet(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val modal = node.type == "ModalSideSheet"
    val detached = node.flag("detached")
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val start = node.text("edge", "end") == "start"
    val sign = if (start == (direction == LayoutDirection.Ltr)) -1 else 1
    val progress = remember {
        Animatable(if (node.initial().string("value") == "hidden") 0f else 1f)
    }
    var target by remember { mutableStateOf(if (progress.value == 0f) "hidden" else "expanded") }
    val animation = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    suspend fun move(open: Boolean) {
        target = if (open) "expanded" else "hidden"
        progress.animateTo(if (open) 1f else 0f, animation)
    }
    val dismiss = {
        scope.launch {
            move(false)
            context.emit(node, "onDismissRequest")
        }
        Unit
    }
    PluginControllerEffect(
        node,
        context,
        {
            controllerState(
                "value" to
                    JsonPrimitive(
                        if (progress.isRunning) target
                        else if (progress.value == 0f) "hidden" else "expanded"
                    )
            )
        },
        settled = { !progress.isRunning },
    ) { method, _ ->
        require(method != "partialExpand") { "Side sheets have no partially expanded state" }
        move(method != "hide")
        JsonNull
    }
    PluginOverlayRegistration(context.overlays, node, progress.value > 0f, dismiss)
    val defaultShape =
        if (detached) MaterialTheme.shapes.large
        else if (!modal) androidx.compose.ui.graphics.RectangleShape
        else {
            val corners = MaterialTheme.shapes.large
            if (start)
                RoundedCornerShape(
                    topStart = androidx.compose.foundation.shape.CornerSize(0.dp),
                    bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp),
                    topEnd = corners.topEnd,
                    bottomEnd = corners.bottomEnd,
                )
            else
                RoundedCornerShape(
                    topStart = corners.topStart,
                    bottomStart = corners.bottomStart,
                    topEnd = androidx.compose.foundation.shape.CornerSize(0.dp),
                    bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp),
                )
        }
    val shape = pluginShape(node.text("shape"), defaultShape)
    val width = node.number("maxWidth", 256f).dp
    val widthPx = with(density) { width.toPx() }
    val drag = rememberDraggableState { delta ->
        scope.launch { progress.snapTo((progress.value - sign * delta / widthPx).coerceIn(0f, 1f)) }
    }
    val surface: @Composable () -> Unit = {
        Surface(
            modifier
                .then(if (detached) Modifier.padding(16.dp) else Modifier)
                .width(width)
                .fillMaxHeight()
                .offset { IntOffset((sign * (1f - progress.value) * widthPx).roundToInt(), 0) }
                .then(
                    if (node.flag("gesturesEnabled", true))
                        Modifier.draggable(
                            drag,
                            Orientation.Horizontal,
                            onDragStopped = { velocity ->
                                move(
                                    if (kotlin.math.abs(velocity) > 400f) sign * velocity < 0
                                    else progress.value >= 0.5f
                                )
                                if (progress.value == 0f) context.emit(node, "onDismissRequest")
                            },
                        )
                    else Modifier
                )
                .semantics {
                    paneTitle = "Side sheet"
                    dismiss {
                        dismiss()
                        true
                    }
                },
            shape = shape,
            color =
                node.componentColor(
                    "containerColor",
                    if (modal) MaterialTheme.colorScheme.surfaceContainerLow
                    else MaterialTheme.colorScheme.surface,
                ),
            contentColor = node.componentColor("contentColor", MaterialTheme.colorScheme.onSurface),
            shadowElevation = if (modal) 1.dp else 0.dp,
        ) {
            context.slot(node, "content")
        }
    }
    if (modal) {
        if (progress.value > 0f || target == "expanded")
            PluginPageModal(
                context.overlays,
                dismiss,
                node.flag("dismissOnClickOutside", true),
                node.color("scrimColor", MaterialTheme.colorScheme.scrim.copy(alpha = .32f)).let {
                    it.copy(alpha = it.alpha * progress.value)
                },
                if (start) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                surface()
            }
    } else if (progress.value > 0f || target == "expanded")
        Box(Modifier.width(width * progress.value).fillMaxHeight().clipToBounds()) { surface() }
}
