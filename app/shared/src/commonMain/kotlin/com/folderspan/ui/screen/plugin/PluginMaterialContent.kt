@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.carousel.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.*

@Composable
internal fun PluginMaterialContent(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val content: @Composable () -> Unit = { context.slot(node, "content") }
    when (node.type) {
        "Badge" ->
            Badge(
                modifier,
                containerColor = node.color("containerColor", BadgeDefaults.containerColor),
                contentColor =
                    node.color(
                        "contentColor",
                        contentColorFor(node.color("containerColor", BadgeDefaults.containerColor)),
                    ),
                content =
                    if ("content" in node.slots) {
                        { content() }
                    } else null,
            )
        "BadgedBox" ->
            BadgedBox(badge = { context.slot(node, "badge") }, modifier = modifier) { content() }
        "LoadingIndicator" -> {
            val color = node.color("color", LoadingIndicatorDefaults.indicatorColor)
            if ("progress" in node.properties)
                LoadingIndicator(progress = { node.number("progress") }, modifier, color)
            else LoadingIndicator(modifier, color)
        }
        "ContainedLoadingIndicator" -> {
            val container =
                node.color("containerColor", LoadingIndicatorDefaults.containedContainerColor)
            val indicator =
                node.color("indicatorColor", LoadingIndicatorDefaults.containedIndicatorColor)
            val shape = pluginShape(node.text("shape"), LoadingIndicatorDefaults.containerShape)
            if ("progress" in node.properties)
                ContainedLoadingIndicator(
                    progress = { node.number("progress") },
                    modifier,
                    container,
                    indicator,
                    shape,
                )
            else ContainedLoadingIndicator(modifier, container, indicator, shape)
        }
        "CircularProgressIndicator" -> {
            val color = node.color("color", ProgressIndicatorDefaults.circularColor)
            val width =
                node.number("strokeWidth", ProgressIndicatorDefaults.CircularStrokeWidth.value).dp
            val gap =
                node
                    .number(
                        "gapSize",
                        ProgressIndicatorDefaults.CircularIndicatorTrackGapSize.value,
                    )
                    .dp
            if ("progress" in node.properties)
                CircularProgressIndicator(
                    progress = { node.number("progress") },
                    modifier,
                    color,
                    width,
                    trackColor =
                        node.color(
                            "trackColor",
                            ProgressIndicatorDefaults.circularDeterminateTrackColor,
                        ),
                    gapSize = gap,
                )
            else
                CircularProgressIndicator(
                    modifier,
                    color,
                    width,
                    trackColor =
                        node.color(
                            "trackColor",
                            ProgressIndicatorDefaults.circularIndeterminateTrackColor,
                        ),
                    gapSize = gap,
                )
        }
        "LinearProgressIndicator" -> {
            val color = node.color("color", ProgressIndicatorDefaults.linearColor)
            val track = node.color("trackColor", ProgressIndicatorDefaults.linearTrackColor)
            val gap =
                node
                    .number("gapSize", ProgressIndicatorDefaults.LinearIndicatorTrackGapSize.value)
                    .dp
            if ("progress" in node.properties)
                LinearProgressIndicator(
                    progress = { node.number("progress") },
                    modifier,
                    color,
                    trackColor = track,
                    gapSize = gap,
                )
            else LinearProgressIndicator(modifier, color, trackColor = track, gapSize = gap)
        }
        "CircularWavyProgressIndicator",
        "LinearWavyProgressIndicator" -> PluginMaterialWavyProgress(node, modifier)
        "Snackbar" ->
            Snackbar(
                modifier,
                action = context.slotContent(node, "action"),
                dismissAction = context.slotContent(node, "dismissAction"),
                actionOnNewLine = node.flag("actionOnNewLine"),
                shape = pluginShape(node.text("shape"), SnackbarDefaults.shape),
                containerColor = node.componentColor("containerColor", SnackbarDefaults.color),
                contentColor = node.componentColor("contentColor", SnackbarDefaults.contentColor),
                actionContentColor =
                    node.componentColor("actionContentColor", SnackbarDefaults.actionContentColor),
                dismissActionContentColor =
                    node.componentColor(
                        "dismissActionContentColor",
                        SnackbarDefaults.dismissActionContentColor,
                    ),
                content = content,
            )
        "SnackbarHost" -> {
            val state = remember { SnackbarHostState() }
            PluginControllerEffect(
                node,
                context,
                {
                    controllerState(
                        "message" to
                            (state.currentSnackbarData?.visuals?.message?.let(::JsonPrimitive)
                                ?: JsonNull)
                    )
                },
            ) { method, args ->
                if (method == "dismiss") {
                    state.currentSnackbarData?.dismiss()
                    JsonNull
                } else {
                    val options = args as JsonObject
                    val result =
                        state.showSnackbar(
                            options.string("message"),
                            (options["actionLabel"] as? JsonPrimitive)?.content,
                            options.flag("withDismissAction"),
                            when (options.string("duration")) {
                                "long" -> SnackbarDuration.Long
                                "indefinite" -> SnackbarDuration.Indefinite
                                "short" -> SnackbarDuration.Short
                                else ->
                                    if ("actionLabel" in options) SnackbarDuration.Indefinite
                                    else SnackbarDuration.Short
                            },
                        )
                    JsonPrimitive(
                        if (result == SnackbarResult.ActionPerformed) "actionPerformed"
                        else "dismissed"
                    )
                }
            }
            SnackbarHost(state, modifier)
        }
        "TooltipBox" -> {
            val state =
                rememberTooltipState(
                    initialIsVisible = node.initial().flag("visible"),
                    isPersistent = node.flag("isPersistent"),
                )
            PluginControllerEffect(
                node,
                context,
                { controllerState("visible" to JsonPrimitive(state.isVisible)) },
            ) { method, _ ->
                if (method == "show") state.show() else state.dismiss()
                JsonNull
            }
            PluginOverlayRegistration(context.overlays, node, state.isVisible) { state.dismiss() }
            PluginPageTooltipBox(node, context, state, modifier, content)
        }
        "PlainTooltip" ->
            Surface(
                modifier =
                    modifier.sizeIn(
                        minWidth = 40.dp,
                        minHeight = 24.dp,
                        maxWidth = TooltipDefaults.plainTooltipMaxWidth,
                    ),
                shape = pluginShape(node.text("shape"), TooltipDefaults.plainTooltipContainerShape),
                color =
                    node.componentColor(
                        "containerColor",
                        TooltipDefaults.plainTooltipContainerColor,
                    ),
                contentColor =
                    node.componentColor("contentColor", TooltipDefaults.plainTooltipContentColor),
            ) {
                Box(
                    Modifier.verticalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    ProvideTextStyle(MaterialTheme.typography.bodySmall, content)
                }
            }
        "RichTooltip" -> {
            val colors = pluginColors(node, TooltipDefaults.richTooltipColors())
            Surface(
                modifier =
                    modifier.sizeIn(
                        minWidth = 40.dp,
                        minHeight = 24.dp,
                        maxWidth = TooltipDefaults.richTooltipMaxWidth,
                    ),
                shape = pluginShape(node.text("shape"), TooltipDefaults.richTooltipContainerShape),
                color = colors.containerColor,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    if ("title" in node.slots)
                        Box(Modifier.paddingFromBaseline(top = 28.dp)) {
                            CompositionLocalProvider(
                                LocalContentColor provides colors.titleContentColor,
                                LocalTextStyle provides MaterialTheme.typography.titleSmall,
                            ) {
                                context.slot(node, "title")
                            }
                        }
                    Box(
                        if ("title" !in node.slots && "action" !in node.slots)
                            Modifier.padding(vertical = 4.dp)
                        else
                            Modifier.paddingFromBaseline(
                                    top = if ("title" in node.slots) 24.dp else 28.dp
                                )
                                .padding(bottom = 16.dp)
                    ) {
                        CompositionLocalProvider(
                            LocalContentColor provides colors.contentColor,
                            LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                            content = content,
                        )
                    }
                    if ("action" in node.slots)
                        Box(Modifier.heightIn(min = 36.dp).padding(bottom = 8.dp)) {
                            CompositionLocalProvider(
                                LocalContentColor provides colors.actionContentColor,
                                LocalTextStyle provides MaterialTheme.typography.labelLarge,
                            ) {
                                context.slot(node, "action")
                            }
                        }
                }
            }
        }
        "Card" -> {
            val colors =
                CardDefaults.cardColors()
                    .copy(
                        containerColor = node.componentColor("containerColor"),
                        contentColor = node.componentColor("contentColor"),
                        disabledContainerColor = node.componentColor("disabledContainerColor"),
                        disabledContentColor = node.componentColor("disabledContentColor"),
                    )
            val shape = pluginShape(node.text("shape"), CardDefaults.shape)
            if ("onClick" in node.properties)
                Card(
                    onClick = { context.emit(node, "onClick") },
                    modifier = modifier,
                    enabled = node.flag("enabled", true),
                    shape = shape,
                    colors = colors,
                ) {
                    content()
                }
            else Card(modifier = modifier, shape = shape, colors = colors) { content() }
        }
        "ElevatedCard" -> {
            val colors =
                CardDefaults.elevatedCardColors()
                    .copy(
                        containerColor = node.componentColor("containerColor"),
                        contentColor = node.componentColor("contentColor"),
                        disabledContainerColor = node.componentColor("disabledContainerColor"),
                        disabledContentColor = node.componentColor("disabledContentColor"),
                    )
            val shape = pluginShape(node.text("shape"), CardDefaults.elevatedShape)
            if ("onClick" in node.properties)
                ElevatedCard(
                    onClick = { context.emit(node, "onClick") },
                    modifier = modifier,
                    enabled = node.flag("enabled", true),
                    shape = shape,
                    colors = colors,
                ) {
                    content()
                }
            else ElevatedCard(modifier = modifier, shape = shape, colors = colors) { content() }
        }
        "OutlinedCard" -> {
            val colors =
                CardDefaults.outlinedCardColors()
                    .copy(
                        containerColor = node.componentColor("containerColor"),
                        contentColor = node.componentColor("contentColor"),
                        disabledContainerColor = node.componentColor("disabledContainerColor"),
                        disabledContentColor = node.componentColor("disabledContentColor"),
                    )
            val shape = pluginShape(node.text("shape"), CardDefaults.outlinedShape)
            if ("onClick" in node.properties)
                OutlinedCard(
                    onClick = { context.emit(node, "onClick") },
                    modifier = modifier,
                    enabled = node.flag("enabled", true),
                    shape = shape,
                    colors = colors,
                ) {
                    content()
                }
            else OutlinedCard(modifier = modifier, shape = shape, colors = colors) { content() }
        }
        "HorizontalMultiBrowseCarousel",
        "HorizontalUncontainedCarousel",
        "HorizontalCenteredHeroCarousel" -> {
            val itemCount = (node.properties["itemCount"] as? JsonPrimitive)?.intOrNull
            val count by rememberUpdatedState(itemCount ?: node.children.size)
            val state = rememberCarouselState(node.initial().integer("currentItem")) { count }
            val currentNode by rememberUpdatedState(node)
            val currentContext by rememberUpdatedState(context)
            LaunchedEffect(state, itemCount) {
                if (itemCount == null || itemCount == 0) return@LaunchedEffect
                snapshotFlow { state.currentItem }.collect { index ->
                    val start = ((index - 16).coerceAtLeast(0) / 16) * 16
                    val end = minOf(itemCount, start + 64)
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
                { controllerState("currentItem" to JsonPrimitive(state.currentItem)) },
            ) { method, args ->
                val index = (args as JsonObject).integer("index")
                require(index in 0 until count) { "Carousel item outside range" }
                if (method == "animateScrollToItem") state.animateScrollToItem(index)
                else state.scrollToItem(index)
                JsonNull
            }
            val items: @Composable CarouselItemScope.(Int) -> Unit = { index ->
                val child = node.children.getOrNull(index - node.integer("firstItemIndex"))
                key(if (itemCount == null) child?.text("key", "$index") else "${node.text("key")}/item:$index") {
                    if (child == null) Spacer(Modifier.width(node.number("itemWidth", 180f).dp).defaultMinSize(minHeight = node.number("estimatedItemSize", 56f).dp).fillMaxHeight())
                    else {
                        val mask = child.operations().firstOrNull { it.string("op") == "carouselMask" }
                        context.render(
                            child,
                            if (mask == null) Modifier
                            else Modifier.maskClip(pluginShape(mask.string("shape"))),
                        )
                    }
                }
            }
            val spacing = node.number("itemSpacing").dp
            val padding = pluginPadding(node.properties["contentPadding"])
            val fling =
                if (node.text("flingBehavior") == "multiBrowse")
                    CarouselDefaults.multiBrowseFlingBehavior(state)
                else CarouselDefaults.singleAdvanceFlingBehavior(state)
            when (node.type) {
                "HorizontalMultiBrowseCarousel" ->
                    HorizontalMultiBrowseCarousel(
                        state,
                        node.number("itemWidth").dp,
                        modifier,
                        itemSpacing = spacing,
                        flingBehavior = fling,
                        userScrollEnabled = node.flag("userScrollEnabled", true),
                        contentPadding = padding,
                        content = items,
                    )
                "HorizontalCenteredHeroCarousel" ->
                    HorizontalCenteredHeroCarousel(
                        state,
                        modifier,
                        maxItemWidth = node.number("itemWidth").dp,
                        itemSpacing = spacing,
                        flingBehavior = fling,
                        userScrollEnabled = node.flag("userScrollEnabled", true),
                        contentPadding = padding,
                        content = items,
                    )
                else ->
                    if ("flingBehavior" in node.properties)
                        HorizontalUncontainedCarousel(
                            state,
                            node.number("itemWidth").dp,
                            modifier,
                            itemSpacing = spacing,
                            flingBehavior = fling,
                            userScrollEnabled = node.flag("userScrollEnabled", true),
                            contentPadding = padding,
                            content = items,
                        )
                    else
                        HorizontalUncontainedCarousel(
                            state,
                            node.number("itemWidth").dp,
                            modifier,
                            itemSpacing = spacing,
                            userScrollEnabled = node.flag("userScrollEnabled", true),
                            contentPadding = padding,
                            content = items,
                        )
            }
        }
        "AlertDialog",
        "BasicAlertDialog" -> {
            val dismiss = { context.emit(node, "onDismissRequest") }
            PluginOverlayRegistration(context.overlays, node, true, dismiss)
            if (node.type == "AlertDialog")
                AlertDialog(
                    onDismissRequest = dismiss,
                    confirmButton = { context.slot(node, "confirmButton") },
                    modifier = modifier,
                    dismissButton = context.slotContent(node, "dismissButton"),
                    icon = context.slotContent(node, "icon"),
                    title = context.slotContent(node, "title"),
                    text = context.slotContent(node, "text"),
                    shape = pluginShape(node.text("shape"), AlertDialogDefaults.shape),
                    containerColor =
                        node.componentColor("containerColor", AlertDialogDefaults.containerColor),
                    iconContentColor =
                        node.componentColor(
                            "iconContentColor",
                            AlertDialogDefaults.iconContentColor,
                        ),
                    titleContentColor =
                        node.componentColor(
                            "titleContentColor",
                            AlertDialogDefaults.titleContentColor,
                        ),
                    textContentColor =
                        node.componentColor(
                            "textContentColor",
                            AlertDialogDefaults.textContentColor,
                        ),
                    properties = pluginDialogProperties(node),
                )
            else
                BasicAlertDialog(
                    onDismissRequest = dismiss,
                    modifier = modifier,
                    properties = pluginDialogProperties(node),
                    content = content,
                )
        }
        "HorizontalDivider" ->
            HorizontalDivider(
                modifier,
                node.number("thickness", DividerDefaults.Thickness.value).dp,
                node.color("color", DividerDefaults.color),
            )
        "VerticalDivider" ->
            VerticalDivider(
                modifier,
                node.number("thickness", DividerDefaults.Thickness.value).dp,
                node.color("color", DividerDefaults.color),
            )
        "ListItem" -> PluginMaterialListItem(node, context, modifier)
    }
}

@Composable
private fun PluginMaterialListItem(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val colors = pluginColors(node, ListItemDefaults.colors())
    val headline: @Composable () -> Unit = { context.slot(node, "headlineContent") }
    val leading = context.slotContent(node, "leadingContent")
    val trailing = context.slotContent(node, "trailingContent")
    val overline = context.slotContent(node, "overlineContent")
    val supporting = context.slotContent(node, "supportingContent")
    if ("onClick" !in node.properties && "onCheckedChange" !in node.properties) {
        ListItem(
            headline,
            modifier,
            overline,
            supporting,
            leading,
            trailing,
            colors,
            node.number("tonalElevation", ListItemDefaults.Elevation.value).dp,
            node.number("shadowElevation", ListItemDefaults.Elevation.value).dp,
        )
        return
    }
    val enabled = node.flag("enabled", true)
    val defaults = ListItemDefaults.shapes()
    val shapes =
        defaults.copy(
            shape = pluginShape(node.text("shape"), defaults.shape),
            selectedShape = pluginShape(node.text("selectedShape"), defaults.selectedShape),
            pressedShape = pluginShape(node.text("pressedShape"), defaults.pressedShape),
            focusedShape = pluginShape(node.text("focusedShape"), defaults.focusedShape),
            hoveredShape = pluginShape(node.text("hoveredShape"), defaults.hoveredShape),
            draggedShape = pluginShape(node.text("draggedShape"), defaults.draggedShape),
        )
    val padding = pluginPadding(node.properties["contentPadding"], ListItemDefaults.ContentPadding)
    val alignment =
        if ("alignment" in node.properties) verticalAlignment(node.text("alignment"))
        else ListItemDefaults.verticalAlignment()
    val longClick: (() -> Unit)? =
        if ("onLongClick" in node.properties) {
            { context.emit(node, "onLongClick") }
        } else null
    val longLabel = node.properties["onLongClickLabel"]?.jsonPrimitive?.content
    val click = { context.emit(node, "onClick") }
    when {
        "checked" in node.properties ->
            ListItem(
                checked = node.flag("checked"),
                onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                modifier = modifier,
                enabled = enabled,
                leadingContent = leading,
                trailingContent = trailing,
                overlineContent = overline,
                supportingContent = supporting,
                verticalAlignment = alignment,
                onLongClick = longClick,
                onLongClickLabel = longLabel,
                shapes = shapes,
                colors = colors,
                contentPadding = padding,
                content = headline,
            )
        "selected" in node.properties ->
            ListItem(
                selected = node.flag("selected"),
                onClick = click,
                modifier = modifier,
                enabled = enabled,
                leadingContent = leading,
                trailingContent = trailing,
                overlineContent = overline,
                supportingContent = supporting,
                verticalAlignment = alignment,
                onLongClick = longClick,
                onLongClickLabel = longLabel,
                shapes = shapes,
                colors = colors,
                contentPadding = padding,
                content = headline,
            )
        else ->
            ListItem(
                onClick = click,
                modifier = modifier,
                enabled = enabled,
                leadingContent = leading,
                trailingContent = trailing,
                overlineContent = overline,
                supportingContent = supporting,
                verticalAlignment = alignment,
                onLongClick = longClick,
                onLongClickLabel = longLabel,
                shapes = shapes,
                colors = colors,
                contentPadding = padding,
                content = headline,
            )
    }
}

@Composable
private fun PluginMaterialWavyProgress(node: PluginUiNode, modifier: Modifier) {
    val circular = node.type == "CircularWavyProgressIndicator"
    val determinate = "progress" in node.properties
    val color = node.color("color", WavyProgressIndicatorDefaults.indicatorColor)
    val trackColor = node.color("trackColor", WavyProgressIndicatorDefaults.trackColor)
    val defaultStroke =
        if (circular) WavyProgressIndicatorDefaults.circularIndicatorStroke
        else WavyProgressIndicatorDefaults.linearIndicatorStroke
    val defaultTrackStroke =
        if (circular) WavyProgressIndicatorDefaults.circularTrackStroke
        else WavyProgressIndicatorDefaults.linearTrackStroke
    val cap =
        when (node.text("strokeCap")) {
            "butt" -> StrokeCap.Butt
            "square" -> StrokeCap.Square
            "round" -> StrokeCap.Round
            else -> defaultStroke.cap
        }
    val stroke =
        with(LocalDensity.current) {
            Stroke(
                if ("strokeWidth" in node.properties) node.number("strokeWidth").dp.toPx()
                else defaultStroke.width,
                cap = cap,
            )
        }
    val trackStroke =
        with(LocalDensity.current) {
            Stroke(
                if ("trackStrokeWidth" in node.properties) node.number("trackStrokeWidth").dp.toPx()
                else defaultTrackStroke.width,
                cap = if ("strokeCap" in node.properties) cap else defaultTrackStroke.cap,
            )
        }
    val gap =
        node
            .number(
                "gapSize",
                (if (circular) WavyProgressIndicatorDefaults.CircularIndicatorTrackGapSize
                    else WavyProgressIndicatorDefaults.LinearIndicatorTrackGapSize)
                    .value,
            )
            .dp
    val wavelength =
        node
            .number(
                "wavelength",
                (if (circular) WavyProgressIndicatorDefaults.CircularWavelength
                    else if (determinate) WavyProgressIndicatorDefaults.LinearDeterminateWavelength
                    else WavyProgressIndicatorDefaults.LinearIndeterminateWavelength)
                    .value,
            )
            .dp
    require(wavelength.value in 1f..16384f) { "Wavy wavelength must be in 1..16384 dp" }
    val speed = node.number("waveSpeed", wavelength.value).dp
    val amplitude: (Float) -> Float =
        if ("amplitude" in node.properties) {
            { node.number("amplitude") }
        } else WavyProgressIndicatorDefaults.indicatorAmplitude
    if (circular) {
        if (determinate)
            CircularWavyProgressIndicator(
                progress = { node.number("progress") },
                modifier = modifier,
                color = color,
                trackColor = trackColor,
                stroke = stroke,
                trackStroke = trackStroke,
                gapSize = gap,
                amplitude = amplitude,
                wavelength = wavelength,
                waveSpeed = speed,
            )
        else
            CircularWavyProgressIndicator(
                modifier = modifier,
                color = color,
                trackColor = trackColor,
                stroke = stroke,
                trackStroke = trackStroke,
                gapSize = gap,
                amplitude = node.number("amplitude", 1f),
                wavelength = wavelength,
                waveSpeed = speed,
            )
    } else {
        if (determinate)
            LinearWavyProgressIndicator(
                progress = { node.number("progress") },
                modifier = modifier,
                color = color,
                trackColor = trackColor,
                stroke = stroke,
                trackStroke = trackStroke,
                gapSize = gap,
                stopSize =
                    node
                        .number(
                            "stopSize",
                            WavyProgressIndicatorDefaults.LinearTrackStopIndicatorSize.value,
                        )
                        .dp,
                amplitude = amplitude,
                wavelength = wavelength,
                waveSpeed = speed,
            )
        else
            LinearWavyProgressIndicator(
                modifier = modifier,
                color = color,
                trackColor = trackColor,
                stroke = stroke,
                trackStroke = trackStroke,
                gapSize = gap,
                amplitude = node.number("amplitude", 1f),
                wavelength = wavelength,
                waveSpeed = speed,
            )
    }
}
