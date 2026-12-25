@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import strings.AppStrings

@Composable
internal fun PluginMaterialSearch(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val gap = node.type == "ExpandedDockedSearchBarWithGap"
    val docked = gap || node.type == "DockedSearchBar" || node.type == "ExpandedDockedSearchBar"
    val contained = node.type == "ExpandedFullScreenContainedSearchBar"
    val initial = if (node.initial().flag("expanded")) SearchBarValue.Expanded else SearchBarValue.Collapsed
    val state = when {
        contained -> rememberContainedSearchBarState(initial)
        gap -> rememberSearchBarWithGapState(initial)
        else -> rememberSearchBarState(initial)
    }
    val expanded = state.currentValue == SearchBarValue.Expanded
    val targetExpanded = state.targetValue == SearchBarValue.Expanded
    val layerVisible = expanded || targetExpanded
    val scope = rememberCoroutineScope()
    val expand: () -> Unit = {
        scope.launch {
            if (state.targetValue == SearchBarValue.Collapsed) state.animateToExpanded()
        }
    }
    val collapse: () -> Unit = {
        scope.launch {
            if (state.targetValue == SearchBarValue.Expanded) state.animateToCollapsed()
        }
    }
    PluginControllerEffect(
        node,
        context,
        state = {
            controllerState("expanded" to JsonPrimitive(state.currentValue == SearchBarValue.Expanded))
        },
        settled = { !state.isAnimating },
    ) { method, _ ->
        if (method == "expand") state.animateToExpanded() else state.animateToCollapsed()
        JsonNull
    }
    PluginOverlayRegistration(context.overlays, node, layerVisible, collapse)

    val query = node.text("query")
    val input = rememberTextFieldState(query)
    var controlledQuery by remember { mutableStateOf(query) }
    val latestContext by rememberUpdatedState(context)
    val latestNode by rememberUpdatedState(node)
    SideEffect {
        if (query != controlledQuery) {
            controlledQuery = query
            if (input.text.toString() != query) input.setTextAndPlaceCursorAtEnd(query)
        }
    }
    LaunchedEffect(input) {
        snapshotFlow { input.text.toString() }.collect {
            if (it != controlledQuery) {
                if (state.currentValue == SearchBarValue.Collapsed && state.targetValue == SearchBarValue.Collapsed) {
                    expand()
                }
                latestContext.emit(latestNode, "onQueryChange", JsonPrimitive(it))
            }
        }
    }

    val enabled = node.flag("enabled", true)
    val onSearch: (String) -> Unit = { context.emit(node, "onSearch", JsonPrimitive(it)) }
    val placeholder = context.slotContent(node, "placeholder")
    val leading = context.slotContent(node, "leadingIcon")
    val trailing = context.slotContent(node, "trailingIcon")
    val colors = pluginColors(node, if (contained) SearchBarDefaults.containedColors(state) else SearchBarDefaults.colors())
    val shape = pluginShape(node.text("shape"), SearchBarDefaults.inputFieldShape)
    val (anchor, anchorModifier) = pluginPageAnchor(context.overlays)
    val collapsedInteractions = remember { MutableInteractionSource() }
    // Restoring focus after closing the layer must not reopen it. Expand on actual input.
    LaunchedEffect(collapsedInteractions) {
        collapsedInteractions.interactions.collect { if (it is PressInteraction.Release) expand() }
    }

    // Measure the collapsed bar even while its anchor is covered, so the list never reflows.
    val anchorSemantics =
        if (layerVisible) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
    Layout(modifier = modifier.then(anchorModifier).then(anchorSemantics), content = {
        val field: @Composable () -> Unit = {
            SearchBarDefaults.InputField(
                state = input,
                onSearch = onSearch,
                expanded = false,
                onExpandedChange = {},
                modifier = Modifier
                    .onPreviewKeyEvent { event ->
                        val down = event.key == Key.DirectionDown || event.key == Key.NumPadDirectionDown
                        if (event.type != KeyEventType.KeyDown || !down) return@onPreviewKeyEvent false
                        expand()
                        true
                    }
                    .semantics {
                        if (enabled && !layerVisible) onClick {
                            expand()
                            true
                        }
                    },
                enabled = enabled && !layerVisible,
                placeholder = placeholder,
                leadingIcon = leading ?: { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = trailing,
                shape = shape,
                colors = colors.inputFieldColors,
                interactionSource = collapsedInteractions,
            )
        }
        if (node.type == "TopSearchBar") {
            TopSearchBar(state, field, shape = shape, colors = colors, windowInsets = WindowInsets(0))
        } else {
            SearchBar(state, field, shape = shape, colors = colors)
        }
    }) { measurables, constraints ->
        val bar = measurables.single().measure(constraints)
        layout(bar.width, bar.height) {
            if (!layerVisible) bar.placeRelative(0, 0)
        }
    }

    if (!layerVisible) return

    val expandedField: @Composable () -> Unit = {
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val closing = state.targetValue == SearchBarValue.Collapsed
        LaunchedEffect(enabled) {
            if (enabled) {
                withFrameNanos { }
                focus.requestFocus()
            }
        }
        LaunchedEffect(closing) { if (closing) keyboard?.hide() }
        SearchBarDefaults.InputField(
            state = input,
            onSearch = onSearch,
            expanded = true,
            onExpandedChange = {},
            modifier = Modifier.focusRequester(focus),
            enabled = enabled,
            placeholder = placeholder,
            leadingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = collapse) {
                        Icon(Icons.AutoMirrored.Default.ArrowBack, AppStrings.ui_cancel_search)
                    }
                    leading?.invoke()
                }
            },
            trailingIcon = trailing,
            shape = shape,
            colors = colors.inputFieldColors,
        )
    }
    // Material's Dialog/Popup variants use the application viewport. Its inline variants can
    // expand within the page layer, where the plugin owns clipping, focus and back dispatch.
    if (docked) {
        PluginPageAnchoredLayer(
            context.overlays,
            anchor,
            collapse,
            position = "over",
            scrim = if (gap) SearchBarDefaults.dockedDropdownScrimColor else Color.Transparent,
        ) {
            val dockedShape = pluginShape(node.text("shape"), SearchBarDefaults.dockedShape)
            val showResults = state.targetValue == SearchBarValue.Expanded
            if (gap) {
                Column(Modifier.fillMaxWidth()) {
                    DockedSearchBar(
                        inputField = expandedField,
                        expanded = false,
                        onExpandedChange = {},
                        modifier = Modifier.fillMaxWidth(),
                        colors = colors,
                        shape = dockedShape,
                    ) {}
                    AnimatedVisibility(visible = showResults) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(top = SearchBarDefaults.dockedDropdownGapSize),
                            shape = SearchBarDefaults.dockedDropdownShape,
                            color = colors.containerColor,
                        ) { context.slot(node, "content") }
                    }
                }
            } else {
                DockedSearchBar(
                    inputField = expandedField,
                    expanded = showResults,
                    onExpandedChange = { if (!it) collapse() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = colors,
                    shape = dockedShape,
                ) { context.slot(node, "content") }
            }
        }
    } else {
        PluginPageModal(
            context.overlays,
            collapse,
            scrim = colors.containerColor,
            dismissOnClickOutside = false,
            alignment = Alignment.TopStart,
        ) {
            SearchBar(
                inputField = {
                    if (contained) Box(Modifier.padding(horizontal = 8.dp), propagateMinConstraints = true) { expandedField() }
                    else expandedField()
                },
                expanded = state.targetValue == SearchBarValue.Expanded,
                onExpandedChange = { if (!it) collapse() },
                colors = if (contained) colors.copy(dividerColor = Color.Transparent) else colors,
                shape = shape,
                windowInsets = WindowInsets(0),
            ) { context.slot(node, "content") }
        }
    }
}
