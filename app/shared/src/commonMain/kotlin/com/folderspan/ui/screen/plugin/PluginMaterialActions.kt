@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import kotlinx.serialization.json.*

@Composable
internal fun pluginButtonColors(node: PluginUiNode, defaults: ButtonColors): ButtonColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentColor("contentColor"),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledContentColor = node.componentColor("disabledContentColor"),
    )

@Composable
private fun pluginIconButtonColors(
    node: PluginUiNode,
    defaults: IconButtonColors,
): IconButtonColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentColor("contentColor"),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledContentColor = node.componentColor("disabledContentColor"),
    )

@Composable
private fun pluginIconToggleColors(
    node: PluginUiNode,
    defaults: IconToggleButtonColors,
): IconToggleButtonColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentColor("contentColor"),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledContentColor = node.componentColor("disabledContentColor"),
        checkedContainerColor = node.componentColor("checkedContainerColor"),
        checkedContentColor = node.componentColor("checkedContentColor"),
    )

@Composable
internal fun PluginMaterialActions(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val enabled = node.flag("enabled", true)
    val click = { context.emit(node, "onClick") }
    val content: @Composable RowScope.() -> Unit = { context.slot(node, "content") }
    val plainContent: @Composable () -> Unit = { context.slot(node, "content") }
    val height =
        when (node.text("size")) {
            "extraSmall" -> ButtonDefaults.ExtraSmallContainerHeight
            "medium" -> ButtonDefaults.MediumContainerHeight
            "large" -> ButtonDefaults.LargeContainerHeight
            "extraLarge" -> ButtonDefaults.ExtraLargeContainerHeight
            else -> ButtonDefaults.MinHeight
        }
    val sized = if ("size" in node.properties) modifier.heightIn(min = height) else modifier
    when (node.type) {
        "Button" -> {
            val colors = pluginButtonColors(node, ButtonDefaults.buttonColors())
            val padding =
                pluginPadding(
                    node.properties["contentPadding"],
                    if ("size" in node.properties) ButtonDefaults.contentPaddingFor(height)
                    else ButtonDefaults.ContentPadding,
                )
            if (node.flag("expressive") || "size" in node.properties)
                ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                    Button(
                        onClick = click,
                        shapes =
                            ButtonDefaults.shapesFor(height)
                                .copy(
                                    shape =
                                        pluginShape(
                                            node.text("shape"),
                                            ButtonDefaults.shapesFor(height).shape,
                                        )
                                ),
                        modifier = sized,
                        enabled = enabled,
                        colors = colors,
                        contentPadding = padding,
                        content = content,
                    )
                }
            else
                Button(
                    onClick = click,
                    modifier = modifier,
                    enabled = enabled,
                    shape = pluginShape(node.text("shape"), ButtonDefaults.shape),
                    colors = colors,
                    contentPadding = padding,
                    content = content,
                )
        }
        "ElevatedButton" -> {
            val colors = pluginButtonColors(node, ButtonDefaults.elevatedButtonColors())
            val padding =
                pluginPadding(
                    node.properties["contentPadding"],
                    if ("size" in node.properties) ButtonDefaults.contentPaddingFor(height)
                    else ButtonDefaults.ContentPadding,
                )
            if (node.flag("expressive") || "size" in node.properties)
                ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                    ElevatedButton(
                        onClick = click,
                        shapes =
                            ButtonDefaults.shapesFor(height)
                                .copy(
                                    shape =
                                        pluginShape(
                                            node.text("shape"),
                                            ButtonDefaults.shapesFor(height).shape,
                                        )
                                ),
                        modifier = sized,
                        enabled = enabled,
                        colors = colors,
                        contentPadding = padding,
                        content = content,
                    )
                }
            else
                ElevatedButton(
                    onClick = click,
                    modifier = modifier,
                    enabled = enabled,
                    shape = pluginShape(node.text("shape"), ButtonDefaults.elevatedShape),
                    colors = colors,
                    contentPadding = padding,
                    content = content,
                )
        }
        "FilledTonalButton" -> {
            val colors = pluginButtonColors(node, ButtonDefaults.filledTonalButtonColors())
            val padding =
                pluginPadding(
                    node.properties["contentPadding"],
                    if ("size" in node.properties) ButtonDefaults.contentPaddingFor(height)
                    else ButtonDefaults.ContentPadding,
                )
            if (node.flag("expressive") || "size" in node.properties)
                ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                    FilledTonalButton(
                        onClick = click,
                        shapes =
                            ButtonDefaults.shapesFor(height)
                                .copy(
                                    shape =
                                        pluginShape(
                                            node.text("shape"),
                                            ButtonDefaults.shapesFor(height).shape,
                                        )
                                ),
                        modifier = sized,
                        enabled = enabled,
                        colors = colors,
                        contentPadding = padding,
                        content = content,
                    )
                }
            else
                FilledTonalButton(
                    onClick = click,
                    modifier = modifier,
                    enabled = enabled,
                    shape = pluginShape(node.text("shape"), ButtonDefaults.filledTonalShape),
                    colors = colors,
                    contentPadding = padding,
                    content = content,
                )
        }
        "OutlinedButton" -> {
            val colors = pluginButtonColors(node, ButtonDefaults.outlinedButtonColors())
            val padding =
                pluginPadding(
                    node.properties["contentPadding"],
                    if ("size" in node.properties) ButtonDefaults.contentPaddingFor(height)
                    else ButtonDefaults.ContentPadding,
                )
            if (node.flag("expressive") || "size" in node.properties)
                ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                    OutlinedButton(
                        onClick = click,
                        shapes =
                            ButtonDefaults.shapesFor(height)
                                .copy(
                                    shape =
                                        pluginShape(
                                            node.text("shape"),
                                            ButtonDefaults.shapesFor(height).shape,
                                        )
                                ),
                        modifier = sized,
                        enabled = enabled,
                        colors = colors,
                        contentPadding = padding,
                        content = content,
                    )
                }
            else
                OutlinedButton(
                    onClick = click,
                    modifier = modifier,
                    enabled = enabled,
                    shape = pluginShape(node.text("shape"), ButtonDefaults.outlinedShape),
                    colors = colors,
                    contentPadding = padding,
                    content = content,
                )
        }
        "TextButton" -> {
            val colors = pluginButtonColors(node, ButtonDefaults.textButtonColors())
            val padding =
                pluginPadding(
                    node.properties["contentPadding"],
                    if ("size" in node.properties) ButtonDefaults.contentPaddingFor(height)
                    else ButtonDefaults.TextButtonContentPadding,
                )
            if (node.flag("expressive") || "size" in node.properties)
                ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                    TextButton(
                        onClick = click,
                        shapes =
                            ButtonDefaults.shapesFor(height)
                                .copy(
                                    shape =
                                        pluginShape(
                                            node.text("shape"),
                                            ButtonDefaults.shapesFor(height).shape,
                                        )
                                ),
                        modifier = sized,
                        enabled = enabled,
                        colors = colors,
                        contentPadding = padding,
                        content = content,
                    )
                }
            else
                TextButton(
                    onClick = click,
                    modifier = modifier,
                    enabled = enabled,
                    shape = pluginShape(node.text("shape"), ButtonDefaults.textShape),
                    colors = colors,
                    contentPadding = padding,
                    content = content,
                )
        }
        "ToggleButton" ->
            ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                ToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    modifier = sized,
                    enabled = enabled,
                    shapes =
                        ToggleButtonDefaults.shapesFor(height)
                            .copy(
                                shape =
                                    pluginShape(
                                        node.text("shape"),
                                        ToggleButtonDefaults.shapesFor(height).shape,
                                    )
                            ),
                    colors = pluginColors(node, ToggleButtonDefaults.toggleButtonColors()),
                    contentPadding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            ButtonDefaults.contentPaddingFor(height),
                        ),
                    content = content,
                )
            }
        "ElevatedToggleButton" ->
            ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                ElevatedToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    modifier = sized,
                    enabled = enabled,
                    shapes =
                        ToggleButtonDefaults.shapesFor(height)
                            .copy(
                                shape =
                                    pluginShape(
                                        node.text("shape"),
                                        ToggleButtonDefaults.shapesFor(height).shape,
                                    )
                            ),
                    colors = pluginColors(node, ToggleButtonDefaults.elevatedToggleButtonColors()),
                    contentPadding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            ButtonDefaults.contentPaddingFor(height),
                        ),
                    content = content,
                )
            }
        "TonalToggleButton" ->
            ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                TonalToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    modifier = sized,
                    enabled = enabled,
                    shapes =
                        ToggleButtonDefaults.shapesFor(height)
                            .copy(
                                shape =
                                    pluginShape(
                                        node.text("shape"),
                                        ToggleButtonDefaults.shapesFor(height).shape,
                                    )
                            ),
                    colors = pluginColors(node, ToggleButtonDefaults.tonalToggleButtonColors()),
                    contentPadding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            ButtonDefaults.contentPaddingFor(height),
                        ),
                    content = content,
                )
            }
        "OutlinedToggleButton" ->
            ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                OutlinedToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    modifier = sized,
                    enabled = enabled,
                    shapes =
                        ToggleButtonDefaults.shapesFor(height)
                            .copy(
                                shape =
                                    pluginShape(
                                        node.text("shape"),
                                        ToggleButtonDefaults.shapesFor(height).shape,
                                    )
                            ),
                    colors = pluginColors(node, ToggleButtonDefaults.outlinedToggleButtonColors()),
                    contentPadding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            ButtonDefaults.contentPaddingFor(height),
                        ),
                    content = content,
                )
            }
        "IconButton",
        "FilledIconButton",
        "FilledTonalIconButton",
        "OutlinedIconButton",
        "IconToggleButton",
        "FilledIconToggleButton",
        "FilledTonalIconToggleButton",
        "OutlinedIconToggleButton" -> PluginMaterialIconButton(node, context, modifier)
        "FloatingActionButton" ->
            FloatingActionButton(
                onClick = click,
                modifier = modifier,
                shape = pluginShape(node.text("shape"), FloatingActionButtonDefaults.shape),
                containerColor =
                    node.componentColor(
                        "containerColor",
                        FloatingActionButtonDefaults.containerColor,
                    ),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                FloatingActionButtonDefaults.containerColor,
                            )
                        ),
                    ),
                content = plainContent,
            )
        "SmallFloatingActionButton" ->
            SmallFloatingActionButton(
                onClick = click,
                modifier = modifier,
                shape = pluginShape(node.text("shape"), FloatingActionButtonDefaults.smallShape),
                containerColor =
                    node.componentColor(
                        "containerColor",
                        FloatingActionButtonDefaults.containerColor,
                    ),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                FloatingActionButtonDefaults.containerColor,
                            )
                        ),
                    ),
                content = plainContent,
            )
        "MediumFloatingActionButton" ->
            MediumFloatingActionButton(
                onClick = click,
                modifier = modifier,
                shape = pluginShape(node.text("shape"), FloatingActionButtonDefaults.mediumShape),
                containerColor =
                    node.componentColor(
                        "containerColor",
                        FloatingActionButtonDefaults.containerColor,
                    ),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                FloatingActionButtonDefaults.containerColor,
                            )
                        ),
                    ),
                content = plainContent,
            )
        "LargeFloatingActionButton" ->
            LargeFloatingActionButton(
                onClick = click,
                modifier = modifier,
                shape = pluginShape(node.text("shape"), FloatingActionButtonDefaults.largeShape),
                containerColor =
                    node.componentColor(
                        "containerColor",
                        FloatingActionButtonDefaults.containerColor,
                    ),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                FloatingActionButtonDefaults.containerColor,
                            )
                        ),
                    ),
                content = plainContent,
            )
        "ExtendedFloatingActionButton" ->
            ExtendedFloatingActionButton(
                onClick = click,
                text = { context.slot(node, "text") },
                icon = { context.slot(node, "icon") },
                modifier = modifier,
                expanded = node.flag("expanded", true),
                shape =
                    pluginShape(node.text("shape"), FloatingActionButtonDefaults.extendedFabShape),
                containerColor =
                    node.componentColor(
                        "containerColor",
                        FloatingActionButtonDefaults.containerColor,
                    ),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                FloatingActionButtonDefaults.containerColor,
                            )
                        ),
                    ),
            )
        "SmallExtendedFloatingActionButton" ->
            SmallExtendedFloatingActionButton(
                onClick = click,
                text = { context.slot(node, "text") },
                icon = { context.slot(node, "icon") },
                modifier = modifier,
                expanded = node.flag("expanded", true),
                shape =
                    pluginShape(
                        node.text("shape"),
                        FloatingActionButtonDefaults.smallExtendedFabShape,
                    ),
                containerColor =
                    node.componentColor(
                        "containerColor",
                        FloatingActionButtonDefaults.containerColor,
                    ),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                FloatingActionButtonDefaults.containerColor,
                            )
                        ),
                    ),
            )
        "MediumExtendedFloatingActionButton" ->
            MediumExtendedFloatingActionButton(
                onClick = click,
                text = { context.slot(node, "text") },
                icon = { context.slot(node, "icon") },
                modifier = modifier,
                expanded = node.flag("expanded", true),
                shape =
                    pluginShape(
                        node.text("shape"),
                        FloatingActionButtonDefaults.mediumExtendedFabShape,
                    ),
                containerColor =
                    node.componentColor(
                        "containerColor",
                        FloatingActionButtonDefaults.containerColor,
                    ),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                FloatingActionButtonDefaults.containerColor,
                            )
                        ),
                    ),
            )
        "LargeExtendedFloatingActionButton" ->
            LargeExtendedFloatingActionButton(
                onClick = click,
                text = { context.slot(node, "text") },
                icon = { context.slot(node, "icon") },
                modifier = modifier,
                expanded = node.flag("expanded", true),
                shape =
                    pluginShape(
                        node.text("shape"),
                        FloatingActionButtonDefaults.largeExtendedFabShape,
                    ),
                containerColor =
                    node.componentColor(
                        "containerColor",
                        FloatingActionButtonDefaults.containerColor,
                    ),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                FloatingActionButtonDefaults.containerColor,
                            )
                        ),
                    ),
            )
        "ToggleFloatingActionButton" -> {
            val defaultColor = ToggleFloatingActionButtonDefaults.containerColor()
            val unchecked = node.componentColor("uncheckedContainerColor")
            val checked = node.componentColor("checkedContainerColor")
            ToggleFloatingActionButton(
                checked = node.flag("checked"),
                onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                modifier = modifier,
                containerColor = { progress ->
                    if (
                        unchecked == androidx.compose.ui.graphics.Color.Unspecified &&
                            checked == androidx.compose.ui.graphics.Color.Unspecified
                    )
                        defaultColor(progress)
                    else
                        androidx.compose.ui.graphics.lerp(
                            unchecked.takeOrElse { defaultColor(0f) },
                            checked.takeOrElse { defaultColor(1f) },
                            progress,
                        )
                },
            ) {
                context.slot(node, "content")
            }
        }
        "FloatingActionButtonMenu" ->
            FloatingActionButtonMenu(
                expanded = node.flag("expanded"),
                button = { context.slot(node, "button") },
                modifier = modifier,
            ) {
                node.children.forEach { child ->
                    key(child.text("key")) {
                        FloatingActionButtonMenuItem(
                            onClick = { context.emit(child, "onClick") },
                            text = { context.slot(child, "text") },
                            icon = { context.slot(child, "icon") },
                            modifier = nativePluginModifier(child, context, Modifier),
                            containerColor =
                                child.componentColor(
                                    "containerColor",
                                    MaterialTheme.colorScheme.primaryContainer,
                                ),
                            contentColor =
                                child.componentColor(
                                    "contentColor",
                                    contentColorFor(
                                        child.componentColor(
                                            "containerColor",
                                            MaterialTheme.colorScheme.primaryContainer,
                                        )
                                    ),
                                ),
                        )
                    }
                }
            }
        "SingleChoiceSegmentedButtonRow" ->
            SingleChoiceSegmentedButtonRow(
                modifier,
                space = node.number("space", SegmentedButtonDefaults.BorderWidth.value).dp,
            ) {
                node.children.forEachIndexed { index, child ->
                    key(child.text("key")) {
                        SegmentedButton(
                            selected = child.flag("selected"),
                            onClick = { context.emit(child, "onClick") },
                            shape =
                                pluginShape(
                                    child.text("shape"),
                                    SegmentedButtonDefaults.itemShape(index, node.children.size),
                                ),
                            modifier = nativePluginModifier(child, context, Modifier),
                            enabled = child.flag("enabled", true),
                            colors = pluginColors(child, SegmentedButtonDefaults.colors()),
                            contentPadding =
                                pluginPadding(
                                    child.properties["contentPadding"],
                                    SegmentedButtonDefaults.ContentPadding,
                                ),
                            icon = {
                                child.slots["icon"]?.let { context.render(it) }
                                    ?: SegmentedButtonDefaults.Icon(child.flag("selected"))
                            },
                        ) {
                            context.slot(child, "label")
                        }
                    }
                }
            }
        "MultiChoiceSegmentedButtonRow" ->
            MultiChoiceSegmentedButtonRow(
                modifier,
                space = node.number("space", SegmentedButtonDefaults.BorderWidth.value).dp,
            ) {
                node.children.forEachIndexed { index, child ->
                    key(child.text("key")) {
                        SegmentedButton(
                            checked = child.flag("checked"),
                            onCheckedChange = {
                                context.emit(child, "onCheckedChange", JsonPrimitive(it))
                            },
                            shape =
                                pluginShape(
                                    child.text("shape"),
                                    SegmentedButtonDefaults.itemShape(index, node.children.size),
                                ),
                            modifier = nativePluginModifier(child, context, Modifier),
                            enabled = child.flag("enabled", true),
                            colors = pluginColors(child, SegmentedButtonDefaults.colors()),
                            contentPadding =
                                pluginPadding(
                                    child.properties["contentPadding"],
                                    SegmentedButtonDefaults.ContentPadding,
                                ),
                            icon = {
                                child.slots["icon"]?.let { context.render(it) }
                                    ?: SegmentedButtonDefaults.Icon(child.flag("checked"))
                            },
                        ) {
                            context.slot(child, "label")
                        }
                    }
                }
            }
        "ButtonGroup" ->
            if (node.flag("connected"))
                Row(
                    modifier,
                    horizontalArrangement =
                        if ("arrangement" in node.properties) horizontalArrangement(node)
                        else Arrangement.spacedBy(node.number("spacing", 2f).dp),
                    verticalAlignment = verticalAlignment(node.text("alignment")),
                ) {
                    node.children.forEachIndexed { index, child ->
                        key(child.text("key")) {
                            val shapes =
                                when (index) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    node.children.lastIndex ->
                                        ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                }
                            ToggleButton(
                                checked = child.flag("checked"),
                                onCheckedChange = {
                                    context.emit(
                                        child,
                                        if ("onCheckedChange" in child.properties) "onCheckedChange"
                                        else "onClick",
                                        JsonPrimitive(it),
                                    )
                                },
                                modifier =
                                    nativePluginModifier(child, context, Modifier)
                                        .then(
                                            if ("weight" in child.properties)
                                                Modifier.weight(child.number("weight"))
                                            else Modifier
                                        ),
                                enabled = child.flag("enabled", true),
                                shapes = shapes,
                            ) {
                                context.slot(child, "icon")
                                Text(child.text("label"))
                            }
                        }
                    }
                }
            else PluginPageButtonGroup(node, context, modifier)
        "SplitButtonLayout" ->
            SplitButtonLayout(
                leadingButton = { context.slot(node, "leadingButton") },
                trailingButton = { context.slot(node, "trailingButton") },
                modifier = modifier,
                spacing = node.number("spacing", SplitButtonDefaults.Spacing.value).dp,
            )
        "SplitButtonLeadingButton" -> {
            val padding =
                pluginPadding(
                    node.properties["contentPadding"],
                    SplitButtonDefaults.leadingButtonContentPaddingFor(height),
                )
            val shapes = SplitButtonDefaults.leadingButtonShapesFor(height)
            when (node.text("variant")) {
                "tonal" ->
                    SplitButtonDefaults.TonalLeadingButton(
                        click,
                        sized,
                        enabled,
                        shapes,
                        pluginButtonColors(node, ButtonDefaults.filledTonalButtonColors()),
                        contentPadding = padding,
                        content = content,
                    )
                "outlined" ->
                    SplitButtonDefaults.OutlinedLeadingButton(
                        click,
                        sized,
                        enabled,
                        shapes,
                        pluginButtonColors(node, ButtonDefaults.outlinedButtonColors()),
                        contentPadding = padding,
                        content = content,
                    )
                "elevated" ->
                    SplitButtonDefaults.ElevatedLeadingButton(
                        click,
                        sized,
                        enabled,
                        shapes,
                        pluginButtonColors(node, ButtonDefaults.elevatedButtonColors()),
                        contentPadding = padding,
                        content = content,
                    )
                else ->
                    SplitButtonDefaults.LeadingButton(
                        click,
                        sized,
                        enabled,
                        shapes,
                        pluginButtonColors(node, ButtonDefaults.buttonColors()),
                        contentPadding = padding,
                        content = content,
                    )
            }
        }
        "SplitButtonTrailingButton" -> {
            val padding =
                pluginPadding(
                    node.properties["contentPadding"],
                    SplitButtonDefaults.trailingButtonContentPaddingFor(height),
                )
            val shapes = SplitButtonDefaults.trailingButtonShapesFor(height)
            when (node.text("variant")) {
                "tonal" ->
                    SplitButtonDefaults.TonalTrailingButton(
                        checked = node.flag("checked"),
                        onCheckedChange = { click() },
                        modifier = sized,
                        enabled = enabled,
                        shapes = shapes,
                        colors = pluginButtonColors(node, ButtonDefaults.filledTonalButtonColors()),
                        contentPadding = padding,
                        content = content,
                    )
                "outlined" ->
                    SplitButtonDefaults.OutlinedTrailingButton(
                        checked = node.flag("checked"),
                        onCheckedChange = { click() },
                        modifier = sized,
                        enabled = enabled,
                        shapes = shapes,
                        colors = pluginButtonColors(node, ButtonDefaults.outlinedButtonColors()),
                        contentPadding = padding,
                        content = content,
                    )
                "elevated" ->
                    SplitButtonDefaults.ElevatedTrailingButton(
                        checked = node.flag("checked"),
                        onCheckedChange = { click() },
                        modifier = sized,
                        enabled = enabled,
                        shapes = shapes,
                        colors = pluginButtonColors(node, ButtonDefaults.elevatedButtonColors()),
                        contentPadding = padding,
                        content = content,
                    )
                else ->
                    if ("checked" in node.properties)
                        SplitButtonDefaults.TrailingButton(
                            checked = node.flag("checked"),
                            onCheckedChange = { click() },
                            modifier = sized,
                            enabled = enabled,
                            shapes = shapes,
                            colors = pluginButtonColors(node, ButtonDefaults.buttonColors()),
                            contentPadding = padding,
                            content = content,
                        )
                    else
                        SplitButtonDefaults.TrailingButton(
                            click,
                            sized,
                            enabled,
                            shapes,
                            pluginButtonColors(node, ButtonDefaults.buttonColors()),
                            contentPadding = padding,
                            content = content,
                        )
            }
        }
        else -> error("${node.type} requires its native parent scope")
    }
}

@Composable
private fun PluginMaterialIconButton(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val width =
        when (node.text("widthOption")) {
            "narrow" -> IconButtonDefaults.IconButtonWidthOption.Narrow
            "wide" -> IconButtonDefaults.IconButtonWidthOption.Wide
            else -> IconButtonDefaults.IconButtonWidthOption.Uniform
        }
    val size =
        when (node.text("size")) {
            "extraSmall" -> IconButtonDefaults.extraSmallContainerSize(width)
            "medium" -> IconButtonDefaults.mediumContainerSize(width)
            "large" -> IconButtonDefaults.largeContainerSize(width)
            "extraLarge" -> IconButtonDefaults.extraLargeContainerSize(width)
            else -> IconButtonDefaults.smallContainerSize(width)
        }
    val actual =
        if ("size" in node.properties || "widthOption" in node.properties) modifier.size(size)
        else modifier
    val content: @Composable () -> Unit = { context.slot(node, "content") }
    when (node.type) {
        "IconButton" ->
            if (node.flag("expressive"))
                IconButton(
                    onClick = { context.emit(node, "onClick") },
                    shapes =
                        IconButtonDefaults.shapes(
                            shape =
                                pluginShape(node.text("shape"), IconButtonDefaults.standardShape)
                        ),
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    colors = pluginColors(node, IconButtonDefaults.iconButtonColors()),
                    content = content,
                )
            else
                IconButton(
                    onClick = { context.emit(node, "onClick") },
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    shape = pluginShape(node.text("shape"), IconButtonDefaults.standardShape),
                    colors = pluginColors(node, IconButtonDefaults.iconButtonColors()),
                    content = content,
                )
        "FilledIconButton" ->
            if (node.flag("expressive"))
                FilledIconButton(
                    onClick = { context.emit(node, "onClick") },
                    shapes =
                        IconButtonDefaults.shapes(
                            shape = pluginShape(node.text("shape"), IconButtonDefaults.filledShape)
                        ),
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    colors = pluginColors(node, IconButtonDefaults.filledIconButtonColors()),
                    content = content,
                )
            else
                FilledIconButton(
                    onClick = { context.emit(node, "onClick") },
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    shape = pluginShape(node.text("shape"), IconButtonDefaults.filledShape),
                    colors = pluginColors(node, IconButtonDefaults.filledIconButtonColors()),
                    content = content,
                )
        "FilledTonalIconButton" ->
            if (node.flag("expressive"))
                FilledTonalIconButton(
                    onClick = { context.emit(node, "onClick") },
                    shapes =
                        IconButtonDefaults.shapes(
                            shape = pluginShape(node.text("shape"), IconButtonDefaults.filledShape)
                        ),
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    colors = pluginColors(node, IconButtonDefaults.filledTonalIconButtonColors()),
                    content = content,
                )
            else
                FilledTonalIconButton(
                    onClick = { context.emit(node, "onClick") },
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    shape = pluginShape(node.text("shape"), IconButtonDefaults.filledShape),
                    colors = pluginColors(node, IconButtonDefaults.filledTonalIconButtonColors()),
                    content = content,
                )
        "OutlinedIconButton" ->
            if (node.flag("expressive"))
                OutlinedIconButton(
                    onClick = { context.emit(node, "onClick") },
                    shapes =
                        IconButtonDefaults.shapes(
                            shape =
                                pluginShape(node.text("shape"), IconButtonDefaults.outlinedShape)
                        ),
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    colors = pluginColors(node, IconButtonDefaults.outlinedIconButtonColors()),
                    content = content,
                )
            else
                OutlinedIconButton(
                    onClick = { context.emit(node, "onClick") },
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    shape = pluginShape(node.text("shape"), IconButtonDefaults.outlinedShape),
                    colors = pluginColors(node, IconButtonDefaults.outlinedIconButtonColors()),
                    content = content,
                )
        "IconToggleButton" ->
            if (node.flag("expressive"))
                IconToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    shapes =
                        IconButtonDefaults.toggleableShapes(
                            shape =
                                pluginShape(node.text("shape"), IconButtonDefaults.standardShape)
                        ),
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    colors = pluginColors(node, IconButtonDefaults.iconToggleButtonColors()),
                    content = content,
                )
            else
                IconToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    shape = pluginShape(node.text("shape"), IconButtonDefaults.standardShape),
                    colors = pluginColors(node, IconButtonDefaults.iconToggleButtonColors()),
                    content = content,
                )
        "FilledIconToggleButton" ->
            if (node.flag("expressive"))
                FilledIconToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    shapes =
                        IconButtonDefaults.toggleableShapes(
                            shape = pluginShape(node.text("shape"), IconButtonDefaults.filledShape)
                        ),
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    colors = pluginColors(node, IconButtonDefaults.filledIconToggleButtonColors()),
                    content = content,
                )
            else
                FilledIconToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    shape = pluginShape(node.text("shape"), IconButtonDefaults.filledShape),
                    colors = pluginColors(node, IconButtonDefaults.filledIconToggleButtonColors()),
                    content = content,
                )
        "FilledTonalIconToggleButton" ->
            if (node.flag("expressive"))
                FilledTonalIconToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    shapes =
                        IconButtonDefaults.toggleableShapes(
                            shape = pluginShape(node.text("shape"), IconButtonDefaults.filledShape)
                        ),
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    colors =
                        pluginColors(node, IconButtonDefaults.filledTonalIconToggleButtonColors()),
                    content = content,
                )
            else
                FilledTonalIconToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    shape = pluginShape(node.text("shape"), IconButtonDefaults.filledShape),
                    colors =
                        pluginColors(node, IconButtonDefaults.filledTonalIconToggleButtonColors()),
                    content = content,
                )
        "OutlinedIconToggleButton" ->
            if (node.flag("expressive"))
                OutlinedIconToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    shapes =
                        IconButtonDefaults.toggleableShapes(
                            shape =
                                pluginShape(node.text("shape"), IconButtonDefaults.outlinedShape)
                        ),
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    colors =
                        pluginColors(node, IconButtonDefaults.outlinedIconToggleButtonColors()),
                    content = content,
                )
            else
                OutlinedIconToggleButton(
                    checked = node.flag("checked"),
                    onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                    modifier = actual,
                    enabled = node.flag("enabled", true),
                    shape = pluginShape(node.text("shape"), IconButtonDefaults.outlinedShape),
                    colors =
                        pluginColors(node, IconButtonDefaults.outlinedIconToggleButtonColors()),
                    content = content,
                )
    }
}

@Composable
private fun PluginPageButtonGroup(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val (anchor, anchorModifier) = pluginPageAnchor(context.overlays)
    val placed = remember { mutableStateMapOf<Int, Rect>() }
    val direction = LocalLayoutDirection.current
    PluginOverlayRegistration(context.overlays, node, expanded) { expanded = false }
    ButtonGroup(
        overflowIndicator = {
            IconButton({ expanded = true }, anchorModifier) {
                context.slot(node, "overflowIndicator")
            }
        },
        modifier = modifier.wrapContentWidth(Alignment.Start),
        expandedRatio = node.number("expandedRatio", ButtonGroupDefaults.ExpandedRatio),
        horizontalArrangement =
            if ("spacing" in node.properties || "arrangement" in node.properties)
                horizontalArrangement(node)
            else ButtonGroupDefaults.HorizontalArrangement,
        verticalAlignment = verticalAlignment(node.text("alignment")),
    ) {
        node.children.forEachIndexed { index, child ->
            customItem(
                buttonGroupContent = {
                    val interaction = remember { MutableInteractionSource() }
                    val padding =
                        if ("icon" in child.slots) ButtonDefaults.ButtonWithIconContentPadding
                        else ButtonDefaults.ContentPadding
                    val measured =
                        Modifier.onGloballyPositioned { coordinates ->
                            val root = context.overlays.coordinates
                            if (root != null && root.isAttached && coordinates.isAttached)
                                placed[index] =
                                    root.localBoundingBoxOf(coordinates, clipBounds = false)
                        }
                    val childModifier =
                        nativePluginModifier(child, context, measured)
                            .animateWidth(interaction, padding)
                            .then(
                                if ("weight" in child.properties)
                                    Modifier.weight(child.number("weight"))
                                else Modifier
                            )
                    val label: @Composable RowScope.() -> Unit = {
                        if ("icon" in child.slots) {
                            context.slot(child, "icon")
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(child.text("label"))
                    }
                    if (child.type != "ButtonGroupItem") context.render(child, childModifier)
                    else if ("checked" in child.properties)
                        ToggleButton(
                            checked = child.flag("checked"),
                            onCheckedChange = {
                                context.emit(child, "onCheckedChange", JsonPrimitive(it))
                            },
                            modifier = childModifier,
                            enabled = child.flag("enabled", true),
                            interactionSource = interaction,
                            contentPadding = padding,
                            content = label,
                        )
                    else
                        Button(
                            onClick = { context.emit(child, "onClick") },
                            modifier = childModifier,
                            enabled = child.flag("enabled", true),
                            interactionSource = interaction,
                            contentPadding = padding,
                            content = label,
                        )
                },
                menuContent = {},
            )
        }
    }
    PluginPageMenu(context.overlays, anchor, { expanded = false }, expanded = expanded) {
        node.children.forEachIndexed { index, child ->
            val rect = placed[index]
            val visible =
                rect != null &&
                    if (direction == LayoutDirection.Ltr) rect.right <= anchor.value.left + 1
                    else rect.left >= anchor.value.right - 1
            if (!visible) {
                val action = {
                    if ("onCheckedChange" in child.properties)
                        context.emit(
                            child,
                            "onCheckedChange",
                            JsonPrimitive(!child.flag("checked")),
                        )
                    else context.emit(child, "onClick")
                    expanded = false
                }
                if ("checked" in child.properties)
                    DropdownMenuItem(
                        checked = child.flag("checked"),
                        onCheckedChange = { action() },
                        shapes = MenuDefaults.itemShapes(),
                        text = { Text(child.text("label")) },
                        enabled = child.flag("enabled", true),
                    )
                else
                    DropdownMenuItem(
                        text = {
                            if (child.type == "ButtonGroupItem") Text(child.text("label"))
                            else context.slot(child, "content")
                        },
                        onClick = action,
                        enabled = child.flag("enabled", true),
                    )
            }
        }
    }
}
