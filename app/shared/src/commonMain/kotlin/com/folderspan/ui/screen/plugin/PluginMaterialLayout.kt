@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.folderspan.plugin.PLUGIN_UI_MAX_NODES
import com.folderspan.plugin.PluginUiNode
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.*

@Composable
internal fun pluginColor(value: String?, default: Color = Color.Unspecified): Color {
    val colors = MaterialTheme.colorScheme
    return when (value) {
        "transparent" -> Color.Transparent
        "primaryFixed" -> colors.primaryFixed
        "primaryFixedDim" -> colors.primaryFixedDim
        "onPrimaryFixed" -> colors.onPrimaryFixed
        "onPrimaryFixedVariant" -> colors.onPrimaryFixedVariant
        "secondaryFixed" -> colors.secondaryFixed
        "secondaryFixedDim" -> colors.secondaryFixedDim
        "onSecondaryFixed" -> colors.onSecondaryFixed
        "onSecondaryFixedVariant" -> colors.onSecondaryFixedVariant
        "tertiaryFixed" -> colors.tertiaryFixed
        "tertiaryFixedDim" -> colors.tertiaryFixedDim
        "onTertiaryFixed" -> colors.onTertiaryFixed
        "onTertiaryFixedVariant" -> colors.onTertiaryFixedVariant
        "primary" -> colors.primary
        "onPrimary" -> colors.onPrimary
        "primaryContainer" -> colors.primaryContainer
        "onPrimaryContainer" -> colors.onPrimaryContainer
        "secondary" -> colors.secondary
        "onSecondary" -> colors.onSecondary
        "secondaryContainer" -> colors.secondaryContainer
        "onSecondaryContainer" -> colors.onSecondaryContainer
        "tertiary" -> colors.tertiary
        "onTertiary" -> colors.onTertiary
        "tertiaryContainer" -> colors.tertiaryContainer
        "onTertiaryContainer" -> colors.onTertiaryContainer
        "error" -> colors.error
        "onError" -> colors.onError
        "errorContainer" -> colors.errorContainer
        "onErrorContainer" -> colors.onErrorContainer
        "surface" -> colors.surface
        "onSurface" -> colors.onSurface
        "surfaceVariant" -> colors.surfaceVariant
        "onSurfaceVariant" -> colors.onSurfaceVariant
        "surfaceDim" -> colors.surfaceDim
        "surfaceBright" -> colors.surfaceBright
        "surfaceContainerLowest" -> colors.surfaceContainerLowest
        "surfaceContainerLow" -> colors.surfaceContainerLow
        "surfaceContainer" -> colors.surfaceContainer
        "surfaceContainerHigh" -> colors.surfaceContainerHigh
        "surfaceContainerHighest" -> colors.surfaceContainerHighest
        "inverseSurface" -> colors.inverseSurface
        "inverseOnSurface" -> colors.inverseOnSurface
        "inversePrimary" -> colors.inversePrimary
        "outline" -> colors.outline
        "outlineVariant" -> colors.outlineVariant
        "scrim" -> colors.scrim
        "background" -> colors.background
        "onBackground" -> colors.onBackground
        else ->
            if (value?.startsWith('#') == true) {
                val raw = value.drop(1).toLong(16)
                if (value.length == 7) Color((raw or 0xff000000).toInt())
                else Color(((raw shr 8) or ((raw and 0xff) shl 24)).toInt())
            } else default
    }
}

@Composable
internal fun pluginShape(value: String?, default: Shape = RectangleShape): Shape =
    when (value) {
        "extraSmall" -> MaterialTheme.shapes.extraSmall
        "small" -> MaterialTheme.shapes.small
        "medium" -> MaterialTheme.shapes.medium
        "large" -> MaterialTheme.shapes.large
        "largeIncreased" -> MaterialTheme.shapes.largeIncreased
        "extraLarge" -> MaterialTheme.shapes.extraLarge
        "extraLargeIncreased" -> MaterialTheme.shapes.extraLargeIncreased
        "extraExtraLarge" -> MaterialTheme.shapes.extraExtraLarge
        "full" -> androidx.compose.foundation.shape.CircleShape
        "none" -> RectangleShape
        else -> default
    }

@Composable
internal fun pluginTypography(
    value: String?,
    default: TextStyle = LocalTextStyle.current,
): TextStyle =
    when (value) {
        "displayLarge" -> MaterialTheme.typography.displayLarge
        "displayMedium" -> MaterialTheme.typography.displayMedium
        "displaySmall" -> MaterialTheme.typography.displaySmall
        "headlineLarge" -> MaterialTheme.typography.headlineLarge
        "headlineMedium" -> MaterialTheme.typography.headlineMedium
        "headlineSmall" -> MaterialTheme.typography.headlineSmall
        "titleLarge" -> MaterialTheme.typography.titleLarge
        "titleMedium" -> MaterialTheme.typography.titleMedium
        "titleSmall" -> MaterialTheme.typography.titleSmall
        "bodyLarge" -> MaterialTheme.typography.bodyLarge
        "bodyMedium" -> MaterialTheme.typography.bodyMedium
        "bodySmall" -> MaterialTheme.typography.bodySmall
        "labelLarge" -> MaterialTheme.typography.labelLarge
        "labelMedium" -> MaterialTheme.typography.labelMedium
        "labelSmall" -> MaterialTheme.typography.labelSmall
        else -> default
    }

internal fun pluginPadding(
    value: JsonElement?,
    default: PaddingValues = PaddingValues(0.dp),
): PaddingValues =
    when (value) {
        is JsonObject ->
            PaddingValues(
                value["start"]?.jsonPrimitive?.floatOrNull?.dp ?: 0.dp,
                value["top"]?.jsonPrimitive?.floatOrNull?.dp ?: 0.dp,
                value["end"]?.jsonPrimitive?.floatOrNull?.dp ?: 0.dp,
                value["bottom"]?.jsonPrimitive?.floatOrNull?.dp ?: 0.dp,
            )
        is JsonPrimitive -> PaddingValues(value.float.dp)
        else -> default
    }

@Composable
internal fun PluginUiNode.color(name: String, default: Color = Color.Unspecified) =
    pluginColor((properties[name] as? JsonPrimitive)?.content, default)

@Composable
internal fun PluginUiNode.componentColor(name: String, default: Color = Color.Unspecified) =
    pluginColor((properties["colors"] as? JsonObject)?.get(name)?.jsonPrimitive?.content, default)

@Composable
internal fun PluginUiNode.componentContentColor(
    content: String = "contentColor",
    container: String = "containerColor",
) = componentColor(content, MaterialTheme.colorScheme.contentColorFor(componentColor(container)))

internal fun PluginUiNode.operations() =
    (properties["modifier"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

internal fun PluginUiNode.weight() = operations().firstOrNull { it.string("op") == "weight" }

internal fun PluginUiNode.align() =
    operations().firstOrNull { it.string("op") == "align" }?.string("value")

internal fun horizontalAlignment(value: String?) =
    when (value) {
        "center" -> Alignment.CenterHorizontally
        "end" -> Alignment.End
        else -> Alignment.Start
    }

internal fun verticalAlignment(value: String?) =
    when (value) {
        "center" -> Alignment.CenterVertically
        "end" -> Alignment.Bottom
        else -> Alignment.Top
    }

internal fun boxAlignment(value: String?) =
    when (value) {
        "topCenter" -> Alignment.TopCenter
        "topEnd" -> Alignment.TopEnd
        "centerStart" -> Alignment.CenterStart
        "center" -> Alignment.Center
        "centerEnd" -> Alignment.CenterEnd
        "bottomStart" -> Alignment.BottomStart
        "bottomCenter" -> Alignment.BottomCenter
        "bottomEnd", "end" -> Alignment.BottomEnd
        else -> Alignment.TopStart
    }

internal fun horizontalArrangement(node: PluginUiNode): Arrangement.Horizontal =
    when (node.text("arrangement")) {
        "spaceBetween" -> Arrangement.SpaceBetween
        "spaceAround" -> Arrangement.SpaceAround
        "spaceEvenly" -> Arrangement.SpaceEvenly
        else ->
            Arrangement.spacedBy(
                node.number("spacing").dp,
                horizontalAlignment(node.text("arrangement")),
            )
    }

internal fun verticalArrangement(node: PluginUiNode): Arrangement.Vertical =
    when (node.text("arrangement")) {
        "spaceBetween" -> Arrangement.SpaceBetween
        "spaceAround" -> Arrangement.SpaceAround
        "spaceEvenly" -> Arrangement.SpaceEvenly
        else ->
            Arrangement.spacedBy(
                node.number("spacing").dp,
                verticalAlignment(node.text("arrangement")),
            )
    }

@Composable
internal fun nativePluginModifier(
    node: PluginUiNode,
    context: PluginRenderContext,
    base: Modifier,
): Modifier {
    var modifier = base
    node.operations().forEach { operation ->
        val value = (operation["value"] as? JsonPrimitive)?.floatOrNull ?: 0f
        modifier =
            when (operation.string("op")) {
                "width" -> modifier.width(value.dp)
                "height" -> modifier.height(value.dp)
                "size" -> modifier.size(value.dp)
                "widthIn" ->
                    modifier.widthIn(
                        operation.getValue("min").jsonPrimitive.float.dp,
                        operation.getValue("max").jsonPrimitive.float.dp,
                    )
                "heightIn" ->
                    modifier.heightIn(
                        operation.getValue("min").jsonPrimitive.float.dp,
                        operation.getValue("max").jsonPrimitive.float.dp,
                    )
                "sizeIn" -> modifier.sizeIn(
                    operation.getValue("minWidth").jsonPrimitive.float.dp,
                    operation.getValue("minHeight").jsonPrimitive.float.dp,
                    operation.getValue("maxWidth").jsonPrimitive.float.dp,
                    operation.getValue("maxHeight").jsonPrimitive.float.dp,
                )
                "requiredWidth" -> modifier.requiredWidth(value.dp)
                "requiredHeight" -> modifier.requiredHeight(value.dp)
                "requiredSize" -> modifier.requiredSize(
                    operation.getValue("width").jsonPrimitive.float.dp,
                    operation.getValue("height").jsonPrimitive.float.dp,
                )
                "requiredWidthIn" -> modifier.requiredWidthIn(
                    operation.getValue("min").jsonPrimitive.float.dp,
                    operation.getValue("max").jsonPrimitive.float.dp,
                )
                "requiredHeightIn" -> modifier.requiredHeightIn(
                    operation.getValue("min").jsonPrimitive.float.dp,
                    operation.getValue("max").jsonPrimitive.float.dp,
                )
                "requiredSizeIn" -> modifier.requiredSizeIn(
                    operation.getValue("minWidth").jsonPrimitive.float.dp,
                    operation.getValue("minHeight").jsonPrimitive.float.dp,
                    operation.getValue("maxWidth").jsonPrimitive.float.dp,
                    operation.getValue("maxHeight").jsonPrimitive.float.dp,
                )
                "wrapContentWidth" -> modifier.wrapContentWidth(
                    horizontalAlignment(operation.string("align")), operation.flag("unbounded"),
                )
                "wrapContentHeight" -> modifier.wrapContentHeight(
                    verticalAlignment(operation.string("align")), operation.flag("unbounded"),
                )
                "wrapContentSize" -> modifier.wrapContentSize(
                    boxAlignment(operation.string("align")), operation.flag("unbounded"),
                )
                "defaultMinSize" -> modifier.defaultMinSize(
                    operation.getValue("minWidth").jsonPrimitive.float.dp,
                    operation.getValue("minHeight").jsonPrimitive.float.dp,
                )
                "fillMaxWidth" ->
                    modifier.fillMaxWidth(operation.getValue("fraction").jsonPrimitive.float)
                "fillMaxHeight" ->
                    modifier.fillMaxHeight(operation.getValue("fraction").jsonPrimitive.float)
                "fillMaxSize" ->
                    modifier.fillMaxSize(operation.getValue("fraction").jsonPrimitive.float)
                "padding" -> modifier.padding(pluginPadding(operation["value"]))
                "offset" ->
                    modifier.offset(
                        operation.getValue("x").jsonPrimitive.float.dp,
                        operation.getValue("y").jsonPrimitive.float.dp,
                    )
                "aspectRatio" -> modifier.aspectRatio(value)
                "alpha" -> modifier.alpha(value)
                "shadow" -> modifier.shadow(
                    operation.getValue("elevation").jsonPrimitive.float.dp,
                    pluginShape(operation.string("shape")), operation.flag("clip"),
                )
                "zIndex" -> modifier.zIndex(value)
                "rotate" -> modifier.rotate(operation.getValue("degrees").jsonPrimitive.float)
                "scale" -> modifier.scale(
                    operation.getValue("scaleX").jsonPrimitive.float,
                    operation.getValue("scaleY").jsonPrimitive.float,
                )
                "graphicsLayer" -> {
                    val options = operation.getValue("value") as JsonObject
                    val layerShape = pluginShape(options.string("shape"))
                    fun number(name: String, default: Float = 0f) =
                        (options[name] as? JsonPrimitive)?.floatOrNull ?: default
                    modifier.graphicsLayer {
                        scaleX = number("scaleX", 1f)
                        scaleY = number("scaleY", 1f)
                        alpha = number("alpha", 1f)
                        translationX = number("translationX").dp.toPx()
                        translationY = number("translationY").dp.toPx()
                        rotationZ = number("rotationZ")
                        shadowElevation = number("shadowElevation").dp.toPx()
                        shape = layerShape
                        clip = options.flag("clip")
                        transformOrigin = TransformOrigin(number("transformOriginX", .5f), number("transformOriginY", .5f))
                    }
                }
                "background" ->
                    modifier.background(
                        pluginColor(operation.string("color")),
                        pluginShape(operation.string("shape")),
                    )
                "border" ->
                    modifier.border(
                        operation.getValue("width").jsonPrimitive.float.dp,
                        pluginColor(operation.string("color")),
                        pluginShape(operation.string("shape")),
                    )
                "clip" -> modifier.clip(pluginShape(operation.string("shape")))
                "verticalScroll" ->
                    modifier.guardBoundedHeight(context).verticalScroll(
                        context.viewState.scrolls.getOrPut(node.text("key")) { ScrollState(0) }
                    )
                "horizontalScroll" ->
                    modifier.guardBoundedWidth(context).horizontalScroll(
                        context.viewState.scrolls.getOrPut(node.text("key")) { ScrollState(0) }
                    )
                "semantics" -> {
                    val props = operation.getValue("value") as JsonObject
                    modifier.semantics {
                        props["contentDescription"]?.let {
                            contentDescription = it.jsonPrimitive.content
                        }
                        props["stateDescription"]?.let {
                            stateDescription = it.jsonPrimitive.content
                        }
                        if (props.flag("heading")) heading()
                        props["selected"]?.let { selected = it.jsonPrimitive.boolean }
                        props["liveRegion"]?.let {
                            liveRegion =
                                if (it.jsonPrimitive.content == "assertive")
                                    LiveRegionMode.Assertive
                                else LiveRegionMode.Polite
                        }
                        props["testTag"]?.let { testTag = it.jsonPrimitive.content }
                    }
                }
                else ->
                    modifier // Scope-specific parent data and carousel masking are applied by the
            // parent.
            }
    }
    return modifier
}

internal fun Modifier.guardBoundedWidth(context: PluginRenderContext): Modifier =
    layout { measurable, constraints ->
        val safe =
            if (constraints.hasBoundedWidth) constraints
            else {
                val fallback = context.overlays.coordinates?.size?.width?.takeIf { it > 0 } ?: 560.dp.roundToPx()
                constraints.copy(maxWidth = fallback.coerceAtLeast(constraints.minWidth))
            }
        val placeable = measurable.measure(safe)
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }

internal fun Modifier.guardBoundedHeight(context: PluginRenderContext): Modifier =
    layout { measurable, constraints ->
        val safe =
            if (constraints.hasBoundedHeight) constraints
            else {
                val fallback = context.overlays.coordinates?.size?.height?.takeIf { it > 0 } ?: 560.dp.roundToPx()
                constraints.copy(maxHeight = fallback.coerceAtLeast(constraints.minHeight))
            }
        val placeable = measurable.measure(safe)
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }

internal val LocalPluginAppBarScrollBehavior =
    staticCompositionLocalOf<TopAppBarScrollBehavior?> { null }

@Composable
internal fun pluginAppBarScrollBehavior(node: PluginUiNode?): TopAppBarScrollBehavior? =
    when (node?.text("scrollBehavior")) {
        "pinned" -> TopAppBarDefaults.pinnedScrollBehavior()
        "enterAlways" -> TopAppBarDefaults.enterAlwaysScrollBehavior()
        "exitUntilCollapsed" -> TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        else -> null
    }

internal fun pluginLazyWindowRange(itemCount: Int, firstVisible: Int, lastVisible: Int): Pair<Int, Int> {
    if (itemCount == 0) return 0 to 0
    val first = firstVisible.coerceIn(0, itemCount - 1)
    val last = lastVisible.coerceIn(first, itemCount - 1)
    val visibleEnd = last + 1
    // The window container itself also consumes one node. Overscan must not displace visible items.
    val capacity = PLUGIN_UI_MAX_NODES - 1
    if (visibleEnd - first > capacity) {
        // Preserve the real request so the SDK/tree budget reports an error instead of a partial window.
        return first to visibleEnd
    }
    val start = maxOf(((first - 16).coerceAtLeast(0) / 16) * 16, visibleEnd - capacity)
    val end = minOf(itemCount, start + capacity, maxOf(visibleEnd, start + 64, ((last + 32) / 16) * 16))
    return start to end
}

@Composable
internal fun PluginMaterialLayout(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val enabled = node.flag("enabled", true)
    when (node.type) {
        "Box" ->
            Box(modifier, contentAlignment = boxAlignment(node.text("alignment"))) {
                node.children.forEach { child ->
                    context.render(
                        child,
                        child.align()?.let { Modifier.align(boxAlignment(it)) } ?: Modifier,
                    )
                }
            }
        "Row" ->
            Row(
                modifier,
                horizontalArrangement = horizontalArrangement(node),
                verticalAlignment = verticalAlignment(node.text("alignment")),
            ) {
                node.children.forEach { child ->
                    var parentData: Modifier = Modifier
                    child.weight()?.let {
                        parentData =
                            parentData.weight(
                                it.getValue("value").jsonPrimitive.float,
                                it.flag("fill", true),
                            )
                    }
                    child.align()?.let { parentData = parentData.align(verticalAlignment(it)) }
                    context.render(child, parentData)
                }
            }
        "Column" ->
            Column(
                modifier,
                verticalArrangement = verticalArrangement(node),
                horizontalAlignment = horizontalAlignment(node.text("alignment")),
            ) {
                node.children.forEach { child ->
                    var parentData: Modifier = Modifier
                    child.weight()?.let {
                        parentData =
                            parentData.weight(
                                it.getValue("value").jsonPrimitive.float,
                                it.flag("fill", true),
                            )
                    }
                    child.align()?.let { parentData = parentData.align(horizontalAlignment(it)) }
                    context.render(child, parentData)
                }
            }
        "LazyColumn",
        "LazyRow" -> {
            val initial = node.initial()
            val state =
                context.viewState.lists.getOrPut(node.text("key")) {
                    LazyListState(initial.integer("index"), initial.integer("offset"))
                }
            val itemCount = (node.properties["itemCount"] as? JsonPrimitive)?.intOrNull
            val firstItemIndex = node.integer("firstItemIndex")
            val estimatedItemSize = node.number("estimatedItemSize", 56f).dp
            val currentNode by rememberUpdatedState(node)
            val currentContext by rememberUpdatedState(context)
            LaunchedEffect(state, itemCount) {
                if (itemCount == null || itemCount == 0) return@LaunchedEffect
                snapshotFlow {
                    val visible = state.layoutInfo.visibleItemsInfo
                    (visible.minOfOrNull { it.index } ?: 0) to (visible.maxOfOrNull { it.index } ?: 0)
                }.collect { (first, last) ->
                    val (start, end) = pluginLazyWindowRange(itemCount, first, last)
                    val loadedStart = currentNode.integer("firstItemIndex")
                    if (start < loadedStart || end > loadedStart + currentNode.children.size)
                        currentContext.emit(currentNode, "onRangeChange", buildJsonObject {
                            put("start", start); put("end", end)
                        })
                }
            }
            PluginControllerEffect(
                node,
                context,
                {
                    controllerState(
                        "index" to JsonPrimitive(state.firstVisibleItemIndex),
                        "offset" to JsonPrimitive(state.firstVisibleItemScrollOffset),
                    )
                },
                settled = { !state.isScrollInProgress },
            ) { method, args ->
                val params = args as JsonObject
                if (method == "animateScrollTo")
                    state.animateScrollToItem(params.integer("index"), params.integer("offset"))
                else state.scrollToItem(params.integer("index"), params.integer("offset"))
                JsonNull
            }
            val content: LazyListScope.() -> Unit = {
                if (itemCount != null) items(
                    count = itemCount,
                    key = { index -> "${node.text("key")}/item:$index" },
                    contentType = { index -> node.children.getOrNull(index - firstItemIndex)?.type ?: "placeholder" },
                ) { index ->
                    val child = node.children.getOrNull(index - firstItemIndex)
                    if (child != null) context.render(child)
                    else Spacer(if (node.type == "LazyColumn") Modifier.fillMaxWidth().height(estimatedItemSize)
                        else Modifier.fillMaxHeight().width(estimatedItemSize))
                } else itemsIndexed(
                    node.children,
                    key = { i, child -> child.text("key", "$i") },
                    contentType = { _, child -> child.type },
                ) { _, child ->
                    context.render(child)
                }
            }
            if (node.type == "LazyColumn")
                LazyColumn(
                    modifier.guardBoundedHeight(context),
                    state,
                    pluginPadding(node.properties["contentPadding"]),
                    node.flag("reverseLayout"),
                    verticalArrangement(node),
                    horizontalAlignment(node.text("alignment")),
                    userScrollEnabled = node.flag("userScrollEnabled", true),
                    content = content,
                )
            else
                LazyRow(
                    modifier.guardBoundedWidth(context),
                    state,
                    pluginPadding(node.properties["contentPadding"]),
                    node.flag("reverseLayout"),
                    horizontalArrangement(node),
                    verticalAlignment(node.text("alignment")),
                    userScrollEnabled = node.flag("userScrollEnabled", true),
                    content = content,
                )
        }
        "LazyVerticalGrid",
        "LazyHorizontalGrid" -> {
            val initial = node.initial()
            val state =
                context.viewState.grids.getOrPut(node.text("key")) {
                    LazyGridState(initial.integer("index"), initial.integer("offset"))
                }
            val itemCount = (node.properties["itemCount"] as? JsonPrimitive)?.intOrNull
            val firstItemIndex = node.integer("firstItemIndex")
            val estimatedItemSize = node.number("estimatedItemSize", 56f).dp
            val currentNode by rememberUpdatedState(node)
            val currentContext by rememberUpdatedState(context)
            LaunchedEffect(state, itemCount) {
                if (itemCount == null || itemCount == 0) return@LaunchedEffect
                snapshotFlow {
                    val visible = state.layoutInfo.visibleItemsInfo
                    (visible.minOfOrNull { it.index } ?: 0) to (visible.maxOfOrNull { it.index } ?: 0)
                }.collect { (first, last) ->
                    val (start, end) = pluginLazyWindowRange(itemCount, first, last)
                    val loadedStart = currentNode.integer("firstItemIndex")
                    if (start < loadedStart || end > loadedStart + currentNode.children.size)
                        currentContext.emit(currentNode, "onRangeChange", buildJsonObject {
                            put("start", start); put("end", end)
                        })
                }
            }
            PluginControllerEffect(
                node,
                context,
                {
                    controllerState(
                        "index" to JsonPrimitive(state.firstVisibleItemIndex),
                        "offset" to JsonPrimitive(state.firstVisibleItemScrollOffset),
                    )
                },
                settled = { !state.isScrollInProgress },
            ) { method, args ->
                val params = args as JsonObject
                if (method == "animateScrollTo")
                    state.animateScrollToItem(params.integer("index"), params.integer("offset"))
                else state.scrollToItem(params.integer("index"), params.integer("offset"))
                JsonNull
            }
            val iconNames =
                (node.properties["iconNames"] as? JsonArray)?.map { it.jsonPrimitive.content }
            val content: LazyGridScope.() -> Unit = {
                if (itemCount != null) {
                    items(
                        count = itemCount,
                        key = { index -> "${node.text("key")}/item:$index" },
                        contentType = { index -> node.children.getOrNull(index - firstItemIndex)?.type ?: "placeholder" },
                    ) { index ->
                        val child = node.children.getOrNull(index - firstItemIndex)
                        if (child != null) context.render(child)
                        else Spacer(if (node.type == "LazyVerticalGrid") Modifier.fillMaxWidth().height(estimatedItemSize)
                            else Modifier.fillMaxHeight().width(estimatedItemSize))
                    }
                } else if (iconNames != null) {
                    items(iconNames, key = { it }, contentType = { "icon" }) { name ->
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                name,
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                            )
                            val packaged = name.startsWith("assets/")
                            for (filled in if (packaged) listOf(false) else listOf(false, true)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (style in
                                        if (packaged) listOf("outlined")
                                        else listOf("outlined", "rounded", "sharp")) {
                                        IconButton(
                                            onClick = {
                                                context.emit(
                                                    node,
                                                    "onIconClick",
                                                    buildJsonObject {
                                                        put("name", name)
                                                        put("style", style)
                                                        put("filled", filled)
                                                    },
                                                )
                                            }
                                        ) {
                                            PluginIcon(
                                                name,
                                                context.images[name],
                                                Modifier.size(32.dp),
                                                "$name:$style:$filled",
                                                style = style,
                                                filled = filled,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    gridItemsIndexed(
                        node.children,
                        key = { i, child -> child.text("key", "$i") },
                        contentType = { _, child -> child.type },
                    ) { _, child ->
                        context.render(child)
                    }
                }
            }
            if (node.type == "LazyVerticalGrid")
                LazyVerticalGrid(
                    GridCells.Fixed(node.integer("columns")),
                    modifier.guardBoundedHeight(context),
                    state,
                    pluginPadding(node.properties["contentPadding"]),
                    node.flag("reverseLayout"),
                    verticalArrangement(node),
                    horizontalArrangement(node),
                    userScrollEnabled = node.flag("userScrollEnabled", true),
                    content = content,
                )
            else
                LazyHorizontalGrid(
                    GridCells.Fixed(node.integer("rows")),
                    modifier.guardBoundedWidth(context),
                    state,
                    pluginPadding(node.properties["contentPadding"]),
                    node.flag("reverseLayout"),
                    horizontalArrangement(node),
                    verticalArrangement(node),
                    userScrollEnabled = node.flag("userScrollEnabled", true),
                    content = content,
                )
        }
        "Spacer" -> Spacer(modifier)
        "Surface" -> {
            val shape = pluginShape(node.text("shape"))
            val color = node.color("color", MaterialTheme.colorScheme.surface)
            val contentColor = node.color("contentColor", contentColorFor(color))
            val border =
                if ("borderWidth" in node.properties)
                    BorderStroke(
                        node.number("borderWidth").dp,
                        node.color("borderColor", MaterialTheme.colorScheme.outline),
                    )
                else null
            val content: @Composable () -> Unit = { context.slot(node, "content") }
            when {
                "onCheckedChange" in node.properties ->
                    Surface(
                        checked = node.flag("checked"),
                        onCheckedChange = {
                            context.emit(node, "onCheckedChange", JsonPrimitive(it))
                        },
                        modifier,
                        enabled,
                        shape,
                        color,
                        contentColor,
                        node.number("tonalElevation").dp,
                        node.number("shadowElevation").dp,
                        border,
                        content = content,
                    )
                "selected" in node.properties ->
                    Surface(
                        selected = node.flag("selected"),
                        onClick = { context.emit(node, "onClick") },
                        modifier,
                        enabled,
                        shape,
                        color,
                        contentColor,
                        node.number("tonalElevation").dp,
                        node.number("shadowElevation").dp,
                        border,
                        content = content,
                    )
                "onClick" in node.properties ->
                    Surface(
                        onClick = { context.emit(node, "onClick") },
                        modifier,
                        enabled,
                        shape,
                        color,
                        contentColor,
                        node.number("tonalElevation").dp,
                        node.number("shadowElevation").dp,
                        border,
                        content = content,
                    )
                else ->
                    Surface(
                        modifier,
                        shape,
                        color,
                        contentColor,
                        node.number("tonalElevation").dp,
                        node.number("shadowElevation").dp,
                        border,
                        content,
                    )
            }
        }
        "Scaffold" -> {
            val scrollBehavior = pluginAppBarScrollBehavior(node.slots["topBar"])
            CompositionLocalProvider(LocalPluginAppBarScrollBehavior provides scrollBehavior) {
                Scaffold(
                    modifier.then(
                        scrollBehavior?.let { Modifier.nestedScroll(it.nestedScrollConnection) }
                            ?: Modifier
                    ),
                    topBar = { context.slot(node, "topBar") },
                    bottomBar = { context.slot(node, "bottomBar") },
                    floatingActionButton = { context.slot(node, "floatingActionButton") },
                    snackbarHost = { context.slot(node, "snackbarHost") },
                    floatingActionButtonPosition =
                        when (node.text("floatingActionButtonPosition")) {
                            "start" -> FabPosition.Start
                            "center" -> FabPosition.Center
                            "endOverlay" -> FabPosition.EndOverlay
                            else -> FabPosition.End
                        },
                    containerColor =
                        node.color("containerColor", MaterialTheme.colorScheme.background),
                    contentColor =
                        node.color(
                            "contentColor",
                            contentColorFor(
                                node.color("containerColor", MaterialTheme.colorScheme.background)
                            ),
                        ),
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                        context.slot(node, "content")
                    }
                }
            }
        }
        "Text" ->
            Text(
                node.text("text"),
                modifier,
                color = node.color("color"),
                style = pluginTypography(node.text("typography")),
                maxLines = node.integer("maxLines", Int.MAX_VALUE),
                minLines = node.integer("minLines", 1),
                overflow =
                    when (node.text("overflow")) {
                        "ellipsis" -> TextOverflow.Ellipsis
                        "visible" -> TextOverflow.Visible
                        else -> TextOverflow.Clip
                    },
                softWrap = node.flag("softWrap", true),
                textAlign =
                    when (node.text("textAlign")) {
                        "start" -> TextAlign.Start
                        "center" -> TextAlign.Center
                        "end" -> TextAlign.End
                        "justify" -> TextAlign.Justify
                        else -> TextAlign.Unspecified
                    },
            )
        "Icon" ->
            PluginIcon(
                node.text("icon"),
                context.images[node.text("icon")],
                modifier.size(24.dp),
                (node.properties["contentDescription"] as? JsonPrimitive)?.contentOrNull,
                node.color("tint", LocalContentColor.current),
                node.text("style", "outlined"),
                node.flag("filled"),
            )
        "Image" -> {
            val bytes = context.images[node.text("src")]
            val bitmap = remember(bytes) { decodePluginImage(bytes) }
            bitmap?.let {
                Image(
                    it,
                    (node.properties["contentDescription"] as? JsonPrimitive)?.contentOrNull,
                    modifier,
                    contentScale =
                        when (node.text("contentScale")) {
                            "crop" -> ContentScale.Crop
                            "fillBounds" -> ContentScale.FillBounds
                            "inside" -> ContentScale.Inside
                            "none" -> ContentScale.None
                            else -> ContentScale.Fit
                        },
                )
            }
        }
    }
}
