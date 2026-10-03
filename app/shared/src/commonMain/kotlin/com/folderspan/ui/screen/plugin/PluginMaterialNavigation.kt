@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal val LocalPluginRowScope = staticCompositionLocalOf<RowScope?> { null }
internal val LocalPluginMenuGroupShapes = staticCompositionLocalOf<MenuGroupShapes?> { null }
internal val LocalPluginMenuItemShapes = staticCompositionLocalOf<MenuItemShapes?> { null }
internal val LocalPluginRailExpanded = staticCompositionLocalOf { false }

@Composable
private fun pluginNavigationIcon(node: PluginUiNode, context: PluginRenderContext) {
    val icon: @Composable () -> Unit = {
        context.slot(
            node,
            if (node.flag("selected") && "selectedIcon" in node.slots) "selectedIcon" else "icon",
        )
    }
    if ("badge" in node.slots) BadgedBox(badge = { context.slot(node, "badge") }) { icon() }
    else icon()
}

@Composable
internal fun PluginMaterialNavigation(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val click = { context.emit(node, "onClick") }
    val enabled = node.flag("enabled", true)
    when (node.type) {
        "TopAppBar" ->
            if ("subtitle" in node.slots)
                TopAppBar(
                    colors = pluginColors(node, TopAppBarDefaults.topAppBarColors()),
                    title = { context.slot(node, "title") },
                    subtitle = { context.slot(node, "subtitle") },
                    modifier = modifier,
                    navigationIcon = { context.slot(node, "navigationIcon") },
                    actions = { context.slot(node, "actions") },
                    scrollBehavior =
                        LocalPluginAppBarScrollBehavior.current ?: pluginAppBarScrollBehavior(node),
                    expandedHeight =
                        node
                            .number(
                                "expandedHeight",
                                TopAppBarDefaults.TopAppBarExpandedHeight.value,
                            )
                            .dp,
                )
            else
                TopAppBar(
                    colors = pluginColors(node, TopAppBarDefaults.topAppBarColors()),
                    title = { context.slot(node, "title") },
                    modifier = modifier,
                    navigationIcon = { context.slot(node, "navigationIcon") },
                    actions = { context.slot(node, "actions") },
                    scrollBehavior =
                        LocalPluginAppBarScrollBehavior.current ?: pluginAppBarScrollBehavior(node),
                    expandedHeight =
                        node
                            .number(
                                "expandedHeight",
                                TopAppBarDefaults.TopAppBarExpandedHeight.value,
                            )
                            .dp,
                )
        "CenterAlignedTopAppBar" ->
            CenterAlignedTopAppBar(
                colors = pluginColors(node, TopAppBarDefaults.topAppBarColors()),
                title = { context.slot(node, "title") },
                modifier = modifier,
                navigationIcon = { context.slot(node, "navigationIcon") },
                actions = { context.slot(node, "actions") },
                scrollBehavior =
                    LocalPluginAppBarScrollBehavior.current ?: pluginAppBarScrollBehavior(node),
                expandedHeight =
                    node
                        .number("expandedHeight", TopAppBarDefaults.TopAppBarExpandedHeight.value)
                        .dp,
            )
        "MediumTopAppBar" ->
            MediumTopAppBar(
                colors = pluginColors(node, TopAppBarDefaults.topAppBarColors()),
                title = { context.slot(node, "title") },
                modifier = modifier,
                navigationIcon = { context.slot(node, "navigationIcon") },
                actions = { context.slot(node, "actions") },
                scrollBehavior =
                    LocalPluginAppBarScrollBehavior.current ?: pluginAppBarScrollBehavior(node),
                expandedHeight =
                    node
                        .number(
                            "expandedHeight",
                            TopAppBarDefaults.MediumAppBarExpandedHeight.value,
                        )
                        .dp,
                collapsedHeight =
                    node
                        .number(
                            "collapsedHeight",
                            TopAppBarDefaults.MediumAppBarCollapsedHeight.value,
                        )
                        .dp,
            )
        "LargeTopAppBar" ->
            LargeTopAppBar(
                colors = pluginColors(node, TopAppBarDefaults.topAppBarColors()),
                title = { context.slot(node, "title") },
                modifier = modifier,
                navigationIcon = { context.slot(node, "navigationIcon") },
                actions = { context.slot(node, "actions") },
                scrollBehavior =
                    LocalPluginAppBarScrollBehavior.current ?: pluginAppBarScrollBehavior(node),
                expandedHeight =
                    node
                        .number("expandedHeight", TopAppBarDefaults.LargeAppBarExpandedHeight.value)
                        .dp,
                collapsedHeight =
                    node
                        .number(
                            "collapsedHeight",
                            TopAppBarDefaults.LargeAppBarCollapsedHeight.value,
                        )
                        .dp,
            )
        "MediumFlexibleTopAppBar" ->
            MediumFlexibleTopAppBar(
                colors = pluginColors(node, TopAppBarDefaults.topAppBarColors()),
                title = { context.slot(node, "title") },
                modifier = modifier,
                navigationIcon = { context.slot(node, "navigationIcon") },
                actions = { context.slot(node, "actions") },
                scrollBehavior =
                    LocalPluginAppBarScrollBehavior.current ?: pluginAppBarScrollBehavior(node),
                subtitle = context.slotContent(node, "subtitle"),
                collapsedHeight =
                    node
                        .number(
                            "collapsedHeight",
                            TopAppBarDefaults.MediumAppBarCollapsedHeight.value,
                        )
                        .dp,
                expandedHeight =
                    node
                        .number(
                            "expandedHeight",
                            (if ("subtitle" in node.slots)
                                    TopAppBarDefaults.MediumFlexibleAppBarWithSubtitleExpandedHeight
                                else
                                    TopAppBarDefaults
                                        .MediumFlexibleAppBarWithoutSubtitleExpandedHeight)
                                .value,
                        )
                        .dp,
            )
        "LargeFlexibleTopAppBar" ->
            LargeFlexibleTopAppBar(
                colors = pluginColors(node, TopAppBarDefaults.topAppBarColors()),
                title = { context.slot(node, "title") },
                modifier = modifier,
                navigationIcon = { context.slot(node, "navigationIcon") },
                actions = { context.slot(node, "actions") },
                scrollBehavior =
                    LocalPluginAppBarScrollBehavior.current ?: pluginAppBarScrollBehavior(node),
                subtitle = context.slotContent(node, "subtitle"),
                collapsedHeight =
                    node
                        .number(
                            "collapsedHeight",
                            TopAppBarDefaults.LargeAppBarCollapsedHeight.value,
                        )
                        .dp,
                expandedHeight =
                    node
                        .number(
                            "expandedHeight",
                            (if ("subtitle" in node.slots)
                                    TopAppBarDefaults.LargeFlexibleAppBarWithSubtitleExpandedHeight
                                else
                                    TopAppBarDefaults
                                        .LargeFlexibleAppBarWithoutSubtitleExpandedHeight)
                                .value,
                        )
                        .dp,
            )
        "BottomAppBar" -> {
            if ("floatingActionButton" in node.slots)
                BottomAppBar(
                    actions = { context.slot(node, "content") },
                    floatingActionButton = { context.slot(node, "floatingActionButton") },
                    modifier = modifier,
                    containerColor =
                        node.componentColor("containerColor", BottomAppBarDefaults.containerColor),
                    contentColor =
                        node.componentColor(
                            "contentColor",
                            contentColorFor(
                                node.componentColor(
                                    "containerColor",
                                    BottomAppBarDefaults.containerColor,
                                )
                            ),
                        ),
                    contentPadding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            BottomAppBarDefaults.ContentPadding,
                        ),
                )
            else
                BottomAppBar(
                    modifier,
                    containerColor =
                        node.componentColor("containerColor", BottomAppBarDefaults.containerColor),
                    contentColor =
                        node.componentColor(
                            "contentColor",
                            contentColorFor(
                                node.componentColor(
                                    "containerColor",
                                    BottomAppBarDefaults.containerColor,
                                )
                            ),
                        ),
                    contentPadding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            BottomAppBarDefaults.ContentPadding,
                        ),
                ) {
                    context.slot(node, "content")
                }
        }
        "ShortNavigationBar" ->
            ShortNavigationBar(
                modifier,
                containerColor =
                    node.componentColor(
                        "containerColor",
                        ShortNavigationBarDefaults.containerColor,
                    ),
                contentColor =
                    node.componentColor("contentColor", ShortNavigationBarDefaults.contentColor),
                arrangement =
                    if (node.text("arrangement") == "centered")
                        ShortNavigationBarArrangement.Centered
                    else ShortNavigationBarArrangement.EqualWeight,
            ) {
                context.children(node)
            }
        "ShortNavigationBarItem" ->
            ShortNavigationBarItem(
                node.flag("selected"),
                click,
                icon = { pluginNavigationIcon(node, context) },
                label = context.slotContent(node, "label"),
                modifier = modifier,
                enabled = enabled,
                iconPosition =
                    if (node.text("iconPosition") == "start") NavigationItemIconPosition.Start
                    else NavigationItemIconPosition.Top,
                colors = pluginColors(node, ShortNavigationBarItemDefaults.colors()),
            )
        "NavigationBar" ->
            NavigationBar(
                modifier,
                containerColor =
                    node.componentColor("containerColor", NavigationBarDefaults.containerColor),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                NavigationBarDefaults.containerColor,
                            )
                        ),
                    ),
                tonalElevation =
                    node.number("tonalElevation", NavigationBarDefaults.Elevation.value).dp,
            ) {
                CompositionLocalProvider(LocalPluginRowScope provides this) {
                    context.children(node)
                }
            }
        "NavigationBarItem" ->
            with(
                requireNotNull(LocalPluginRowScope.current) {
                    "NavigationBarItem requires NavigationBar"
                }
            ) {
                NavigationBarItem(
                    selected = node.flag("selected"),
                    onClick = click,
                    icon = { pluginNavigationIcon(node, context) },
                    modifier = modifier,
                    enabled = enabled,
                    label = context.slotContent(node, "label"),
                    alwaysShowLabel = node.flag("alwaysShowLabel", true),
                    colors = pluginColors(node, NavigationBarItemDefaults.colors()),
                )
            }
        "NavigationDrawerItem" ->
            NavigationDrawerItem(
                label = { context.slot(node, "label") },
                selected = node.flag("selected"),
                onClick = click,
                modifier = modifier,
                icon = context.slotContent(node, "icon"),
                badge = context.slotContent(node, "badge"),
                shape =
                    pluginShape(node.text("shape"), androidx.compose.foundation.shape.CircleShape),
                colors = pluginDrawerItemColors(node),
            )
        "NavigationRail" ->
            NavigationRail(
                modifier,
                containerColor =
                    node.componentColor("containerColor", NavigationRailDefaults.ContainerColor),
                contentColor =
                    node.componentColor(
                        "contentColor",
                        contentColorFor(
                            node.componentColor(
                                "containerColor",
                                NavigationRailDefaults.ContainerColor,
                            )
                        ),
                    ),
                header =
                    if ("header" in node.slots) {
                        { context.slot(node, "header") }
                    } else null,
            ) {
                context.children(node)
            }
        "NavigationRailItem" ->
            NavigationRailItem(
                node.flag("selected"),
                click,
                icon = { pluginNavigationIcon(node, context) },
                modifier = modifier,
                enabled = enabled,
                label = context.slotContent(node, "label"),
                alwaysShowLabel = node.flag("alwaysShowLabel", true),
                colors = pluginColors(node, NavigationRailItemDefaults.colors()),
            )
        "WideNavigationRail",
        "ModalWideNavigationRail" -> {
            val scope = rememberCoroutineScope()
            val state =
                rememberWideNavigationRailState(
                    if (node.flag("expanded")) WideNavigationRailValue.Expanded
                    else WideNavigationRailValue.Collapsed
                )
            LaunchedEffect(node.flag("expanded")) {
                if (node.flag("expanded")) state.expand() else state.collapse()
            }
            if (node.type == "ModalWideNavigationRail") {
                PluginOverlayRegistration(
                    context.overlays,
                    node,
                    state.currentValue == WideNavigationRailValue.Expanded,
                ) {
                    scope.launch {
                        state.collapse()
                        context.emit(node, "onDismissRequest")
                    }
                    Unit
                }
                LaunchedEffect(state.currentValue) {
                    if (
                        !node.flag("expanded") ||
                            state.currentValue == WideNavigationRailValue.Expanded
                    )
                        return@LaunchedEffect
                    context.emit(node, "onDismissRequest")
                }
                ModalWideNavigationRail(
                    modifier = modifier,
                    state = state,
                    collapsedShape =
                        pluginShape(
                            node.text("shape"),
                            WideNavigationRailDefaults.modalCollapsedShape,
                        ),
                    expandedShape =
                        pluginShape(
                            node.text("shape"),
                            WideNavigationRailDefaults.modalExpandedShape,
                        ),
                    colors =
                        pluginColors(node, WideNavigationRailDefaults.colors())
                            .copy(
                                modalScrimColor =
                                    node.color(
                                        "scrimColor",
                                        androidx.compose.ui.graphics.Color.Unspecified,
                                    )
                            ),
                    header = context.slotContent(node, "header"),
                ) {
                    CompositionLocalProvider(
                        LocalPluginRailExpanded provides
                            (state.targetValue == WideNavigationRailValue.Expanded)
                    ) {
                        context.children(node)
                    }
                }
            } else
                WideNavigationRail(
                    modifier = modifier,
                    state = state,
                    colors = pluginColors(node, WideNavigationRailDefaults.colors()),
                    header = context.slotContent(node, "header"),
                    shape = pluginShape(node.text("shape"), WideNavigationRailDefaults.shape),
                    contentPadding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            WideNavigationRailDefaults.ContentPadding,
                        ),
                ) {
                    CompositionLocalProvider(
                        LocalPluginRailExpanded provides
                            (state.targetValue == WideNavigationRailValue.Expanded)
                    ) {
                        context.children(node)
                    }
                }
        }
        "WideNavigationRailItem" ->
            WideNavigationRailItem(
                node.flag("selected"),
                click,
                icon = { pluginNavigationIcon(node, context) },
                label = context.slotContent(node, "label"),
                railExpanded = node.flag("expanded", LocalPluginRailExpanded.current),
                modifier = modifier,
                enabled = enabled,
                colors = pluginColors(node, WideNavigationRailItemDefaults.colors()),
            )
        "SearchBar",
        "DockedSearchBar" -> {
            var expanded by remember { mutableStateOf(node.initial().flag("expanded")) }
            val change = { value: Boolean -> expanded = value }
            PluginControllerEffect(
                node,
                context,
                { controllerState("expanded" to JsonPrimitive(expanded)) },
            ) { method, _ ->
                expanded = method == "expand"
                JsonNull
            }
            PluginOverlayRegistration(context.overlays, node, expanded) { expanded = false }
            val input: @Composable (Boolean) -> Unit = { fieldExpanded ->
                SearchBarDefaults.InputField(
                    query = node.text("query"),
                    onQueryChange = { context.emit(node, "onQueryChange", JsonPrimitive(it)) },
                    onSearch = { context.emit(node, "onSearch", JsonPrimitive(it)) },
                    expanded = fieldExpanded,
                    onExpandedChange = change,
                    enabled = enabled,
                    placeholder = context.slotContent(node, "placeholder"),
                    leadingIcon = context.slotContent(node, "leadingIcon"),
                    trailingIcon = context.slotContent(node, "trailingIcon"),
                )
            }
            val colors = pluginColors(node, SearchBarDefaults.colors())
            val docked = node.type == "DockedSearchBar"
            val shape =
                pluginShape(
                    node.text("shape"),
                    if (docked) SearchBarDefaults.dockedShape else SearchBarDefaults.inputFieldShape,
                )
            val (anchor, anchorModifier) = pluginPageAnchor(context.overlays)
            if (docked)
                DockedSearchBar(
                    inputField = { input(false) },
                    expanded = false,
                    onExpandedChange = change,
                    modifier = modifier.then(anchorModifier),
                    colors = colors,
                    shape = shape,
                ) {}
            else
                SearchBar(
                    inputField = { input(false) },
                    expanded = false,
                    onExpandedChange = change,
                    modifier = modifier.then(anchorModifier),
                    colors = colors,
                    shape = shape,
                ) {}
            if (expanded) {
                val dismiss = { expanded = false }
                val content: @Composable () -> Unit = {
                    if (docked)
                        DockedSearchBar(
                            inputField = { input(true) },
                            expanded = true,
                            onExpandedChange = change,
                            modifier = Modifier.fillMaxWidth(),
                            colors = colors,
                            shape = shape,
                        ) {
                            context.slot(node, "content")
                        }
                    else
                        SearchBar(
                            inputField = { input(true) },
                            expanded = true,
                            onExpandedChange = change,
                            modifier = Modifier.fillMaxWidth(),
                            colors = colors,
                            shape = shape,
                            windowInsets = WindowInsets(0),
                        ) {
                            context.slot(node, "content")
                        }
                }
                if (docked)
                    PluginPageAnchoredLayer(context.overlays, anchor, dismiss, content = content)
                else
                    PluginPageModal(
                        context.overlays,
                        dismiss,
                        scrim = androidx.compose.ui.graphics.Color.Transparent,
                    ) {
                        content()
                    }
            }
        }
        "TopSearchBar",
        "ExpandedFullScreenSearchBar",
        "ExpandedFullScreenContainedSearchBar",
        "ExpandedDockedSearchBar",
        "ExpandedDockedSearchBarWithGap" -> {
            val initial =
                if (node.initial().flag("expanded")) SearchBarValue.Expanded
                else SearchBarValue.Collapsed
            val state =
                when (node.type) {
                    "ExpandedFullScreenContainedSearchBar" ->
                        rememberContainedSearchBarState(initial)
                    "ExpandedDockedSearchBarWithGap" -> rememberSearchBarWithGapState(initial)
                    else -> rememberSearchBarState(initial)
                }
            val input = rememberTextFieldState(node.text("query"))
            val latestContext by rememberUpdatedState(context)
            val latestNode by rememberUpdatedState(node)
            var controlled by remember { mutableStateOf(node.text("query")) }
            SideEffect {
                if (node.text("query") != controlled) {
                    controlled = node.text("query")
                    if (input.text.toString() != controlled)
                        input.setTextAndPlaceCursorAtEnd(controlled)
                }
            }
            LaunchedEffect(input) {
                snapshotFlow { input.text.toString() }
                    .collect {
                        if (it != controlled)
                            latestContext.emit(latestNode, "onQueryChange", JsonPrimitive(it))
                    }
            }
            val scope = rememberCoroutineScope()
            PluginControllerEffect(
                node,
                context,
                {
                    controllerState(
                        "expanded" to JsonPrimitive(state.currentValue == SearchBarValue.Expanded)
                    )
                },
            ) { method, _ ->
                if (method == "expand") state.animateToExpanded() else state.animateToCollapsed()
                JsonNull
            }
            PluginOverlayRegistration(
                context.overlays,
                node,
                state.currentValue == SearchBarValue.Expanded,
            ) {
                scope.launch { state.animateToCollapsed() }
                Unit
            }
            val field: @Composable () -> Unit = {
                SearchBarDefaults.InputField(
                    textFieldState = input,
                    searchBarState = state,
                    onSearch = { context.emit(node, "onSearch", JsonPrimitive(it)) },
                    enabled = enabled,
                    placeholder = context.slotContent(node, "placeholder"),
                    leadingIcon = context.slotContent(node, "leadingIcon"),
                    trailingIcon = context.slotContent(node, "trailingIcon"),
                )
            }
            val colors =
                pluginColors(
                    node,
                    if (node.type == "ExpandedFullScreenContainedSearchBar")
                        SearchBarDefaults.containedColors(state)
                    else SearchBarDefaults.colors(),
                )
            val (anchor, anchorModifier) = pluginPageAnchor(context.overlays)
            if (node.type == "TopSearchBar")
                TopSearchBar(
                    state,
                    field,
                    modifier.then(anchorModifier),
                    shape = pluginShape(node.text("shape"), SearchBarDefaults.inputFieldShape),
                    colors = colors,
                )
            else
                SearchBar(
                    state,
                    field,
                    modifier.then(anchorModifier),
                    shape = pluginShape(node.text("shape"), SearchBarDefaults.inputFieldShape),
                    colors = colors,
                )
            val expanded =
                state.currentValue == SearchBarValue.Expanded ||
                    state.targetValue == SearchBarValue.Expanded
            if (expanded) {
                val collapse = {
                    scope.launch { state.animateToCollapsed() }
                    Unit
                }
                val docked =
                    node.type in setOf("ExpandedDockedSearchBar", "ExpandedDockedSearchBarWithGap")
                val expandedContent: @Composable () -> Unit = {
                    if (docked)
                        DockedSearchBar(
                            inputField = field,
                            expanded = true,
                            onExpandedChange = { if (!it) collapse() },
                            modifier = Modifier.fillMaxWidth(),
                            colors = colors,
                            shape = pluginShape(node.text("shape"), SearchBarDefaults.dockedShape),
                        ) {
                            context.slot(node, "content")
                        }
                    else
                        SearchBar(
                            inputField = field,
                            expanded = true,
                            onExpandedChange = { if (!it) collapse() },
                            modifier =
                                Modifier.fillMaxWidth()
                                    .then(
                                        if (node.type == "ExpandedFullScreenContainedSearchBar")
                                            Modifier.padding(16.dp)
                                        else Modifier
                                    ),
                            colors = colors,
                            windowInsets = WindowInsets(0),
                            shape =
                                pluginShape(node.text("shape"), SearchBarDefaults.inputFieldShape),
                        ) {
                            context.slot(node, "content")
                        }
                }
                if (docked)
                    PluginPageAnchoredLayer(
                        context.overlays,
                        anchor,
                        collapse,
                        offset =
                            DpOffset(
                                0.dp,
                                if (node.type == "ExpandedDockedSearchBarWithGap") 8.dp else 0.dp,
                            ),
                        content = expandedContent,
                    )
                else
                    PluginPageModal(
                        context.overlays,
                        collapse,
                        scrim = androidx.compose.ui.graphics.Color.Transparent,
                    ) {
                        expandedContent()
                    }
            }
        }
        "PrimaryTabRow" ->
            PrimaryTabRow(
                selectedTabIndex = node.integer("selectedTabIndex"),
                modifier = modifier,
                containerColor =
                    node.componentColor("containerColor", TabRowDefaults.primaryContainerColor),
                contentColor =
                    node.componentColor("contentColor", TabRowDefaults.primaryContentColor),
            ) {
                context.children(node)
            }
        "SecondaryTabRow" ->
            SecondaryTabRow(
                selectedTabIndex = node.integer("selectedTabIndex"),
                modifier = modifier,
                containerColor =
                    node.componentColor("containerColor", TabRowDefaults.secondaryContainerColor),
                contentColor =
                    node.componentColor("contentColor", TabRowDefaults.secondaryContentColor),
            ) {
                context.children(node)
            }
        "PrimaryScrollableTabRow" ->
            PrimaryScrollableTabRow(
                selectedTabIndex = node.integer("selectedTabIndex"),
                modifier = modifier,
                containerColor =
                    node.componentColor("containerColor", TabRowDefaults.primaryContainerColor),
                contentColor =
                    node.componentColor("contentColor", TabRowDefaults.primaryContentColor),
                edgePadding =
                    node
                        .number(
                            "edgePadding",
                            TabRowDefaults.ScrollableTabRowEdgeStartPadding.value,
                        )
                        .dp,
            ) {
                context.children(node)
            }
        "SecondaryScrollableTabRow" ->
            SecondaryScrollableTabRow(
                selectedTabIndex = node.integer("selectedTabIndex"),
                modifier = modifier,
                containerColor =
                    node.componentColor("containerColor", TabRowDefaults.secondaryContainerColor),
                contentColor =
                    node.componentColor("contentColor", TabRowDefaults.secondaryContentColor),
                edgePadding =
                    node
                        .number(
                            "edgePadding",
                            TabRowDefaults.ScrollableTabRowEdgeStartPadding.value,
                        )
                        .dp,
            ) {
                context.children(node)
            }
        "Tab" ->
            if ("content" in node.slots)
                Tab(node.flag("selected"), click, modifier, enabled) {
                    context.slot(node, "content")
                }
            else
                Tab(
                    selected = node.flag("selected"),
                    onClick = click,
                    modifier = modifier,
                    enabled = enabled,
                    text = context.slotContent(node, "text"),
                    icon = context.slotContent(node, "icon"),
                )
        "LeadingIconTab" ->
            LeadingIconTab(
                selected = node.flag("selected"),
                onClick = click,
                text = { context.slot(node, "text") },
                icon = { context.slot(node, "icon") },
                modifier = modifier,
                enabled = enabled,
            )
        "DropdownMenu" -> {
            val dismiss = { context.emit(node, "onDismissRequest") }
            PluginOverlayRegistration(context.overlays, node, node.flag("expanded"), dismiss)
            val (anchor, anchorModifier) = pluginPageAnchor(context.overlays)
            Box(modifier.then(anchorModifier)) { context.slot(node, "anchor") }
            val offset = node.properties["offset"] as? JsonObject
            PluginPageMenu(
                expanded = node.flag("expanded"),
                host = context.overlays,
                anchor = anchor,
                dismiss = dismiss,
                offset =
                    DpOffset(
                        (offset?.get("x")?.jsonPrimitive?.float ?: 0f).dp,
                        (offset?.get("y")?.jsonPrimitive?.float ?: 0f).dp,
                    ),
                shape = pluginShape(node.text("shape"), MenuDefaults.shape),
                tonalElevation =
                    node.number("tonalElevation", MenuDefaults.TonalElevation.value).dp,
                shadowElevation =
                    node.number("shadowElevation", MenuDefaults.ShadowElevation.value).dp,
                color = node.componentColor("containerColor", MenuDefaults.containerColor),
            ) {
                pluginMenuChildren(node, context)
            }
        }
        "DropdownMenuItem" -> PluginMaterialMenuItem(node, context, modifier)
        "DropdownMenuGroup" -> {
            val defaults = LocalPluginMenuGroupShapes.current ?: MenuDefaults.groupShapes()
            DropdownMenuGroup(
                shapes =
                    defaults.copy(
                        shape = pluginShape(node.text("shape"), defaults.shape),
                        inactiveShape =
                            pluginShape(node.text("inactiveShape"), defaults.inactiveShape),
                    ),
                modifier = modifier,
                containerColor =
                    node.componentColor(
                        "containerColor",
                        if (node.flag("vibrant")) MenuDefaults.groupVibrantContainerColor
                        else MenuDefaults.groupStandardContainerColor,
                    ),
                tonalElevation =
                    node.number("tonalElevation", MenuDefaults.TonalElevation.value).dp,
                shadowElevation =
                    node.number("shadowElevation", MenuDefaults.ShadowElevation.value).dp,
                contentPadding =
                    pluginPadding(
                        node.properties["contentPadding"],
                        MenuDefaults.DropdownMenuGroupContentPadding,
                    ),
            ) {
                val items = node.children.filter { it.type == "DropdownMenuItem" }
                node.children.forEach { child ->
                    CompositionLocalProvider(
                        LocalPluginMenuItemShapes provides
                            if (child.type == "DropdownMenuItem")
                                MenuDefaults.itemShape(items.indexOf(child), items.size)
                            else null
                    ) {
                        context.render(child)
                    }
                }
            }
        }
        "DropdownMenuLabel" ->
            Box(modifier) {
                MenuDefaults.Label(
                    contentAlignment =
                        when (node.text("alignment")) {
                            "center" -> Alignment.Center
                            "end" -> Alignment.CenterEnd
                            else -> Alignment.CenterStart
                        },
                    padding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            MenuDefaults.DropdownMenuGroupLabelHorizontalPadding,
                        ),
                ) {
                    context.slot(node, "content")
                }
            }
        "ExposedDropdownMenuBox" -> {
            PluginOverlayRegistration(context.overlays, node, node.flag("expanded")) {
                context.emit(node, "onExpandedChange", JsonPrimitive(false))
            }
            val (anchor, anchorModifier) = pluginPageAnchor(context.overlays)
            ExposedDropdownMenuBox(
                node.flag("expanded"),
                { context.emit(node, "onExpandedChange", JsonPrimitive(it)) },
                modifier.then(anchorModifier),
            ) {
                node.slots["anchor"]?.let {
                    context.render(
                        it,
                        Modifier.menuAnchor(
                            when (node.text("anchorType")) {
                                "primaryNotEditable" ->
                                    ExposedDropdownMenuAnchorType.PrimaryNotEditable
                                "secondaryEditable" ->
                                    ExposedDropdownMenuAnchorType.SecondaryEditable
                                else -> ExposedDropdownMenuAnchorType.PrimaryEditable
                            }
                        ),
                    )
                }
                PluginPageMenu(
                    context.overlays,
                    anchor,
                    dismiss = { context.emit(node, "onExpandedChange", JsonPrimitive(false)) },
                    expanded = node.flag("expanded"),
                ) {
                    pluginMenuChildren(node, context)
                }
            }
        }
        "HorizontalFloatingToolbar",
        "VerticalFloatingToolbar" -> {
            val colors =
                pluginColors(
                    node,
                    if (node.flag("vibrant")) FloatingToolbarDefaults.vibrantFloatingToolbarColors()
                    else FloatingToolbarDefaults.standardFloatingToolbarColors(),
                )
            val shape = pluginShape(node.text("shape"), FloatingToolbarDefaults.ContainerShape)
            val padding =
                pluginPadding(
                    node.properties["contentPadding"],
                    FloatingToolbarDefaults.ContentPadding,
                )
            if (node.type == "HorizontalFloatingToolbar") {
                if ("floatingActionButton" in node.slots)
                    HorizontalFloatingToolbar(
                        expanded = node.flag("expanded"),
                        floatingActionButton = { context.slot(node, "floatingActionButton") },
                        modifier = modifier,
                        colors = colors,
                        contentPadding = padding,
                        shape = shape,
                    ) {
                        context.slot(node, "content")
                    }
                else
                    HorizontalFloatingToolbar(
                        expanded = node.flag("expanded"),
                        modifier = modifier,
                        colors = colors,
                        contentPadding = padding,
                        shape = shape,
                        leadingContent =
                            if ("leadingContent" in node.slots) {
                                { context.slot(node, "leadingContent") }
                            } else null,
                        trailingContent =
                            if ("trailingContent" in node.slots) {
                                { context.slot(node, "trailingContent") }
                            } else null,
                    ) {
                        context.slot(node, "content")
                    }
            } else {
                if ("floatingActionButton" in node.slots)
                    VerticalFloatingToolbar(
                        expanded = node.flag("expanded"),
                        floatingActionButton = { context.slot(node, "floatingActionButton") },
                        modifier = modifier,
                        colors = colors,
                        contentPadding = padding,
                        shape = shape,
                    ) {
                        context.slot(node, "content")
                    }
                else
                    VerticalFloatingToolbar(
                        expanded = node.flag("expanded"),
                        modifier = modifier,
                        colors = colors,
                        contentPadding = padding,
                        shape = shape,
                        leadingContent =
                            if ("leadingContent" in node.slots) {
                                { context.slot(node, "leadingContent") }
                            } else null,
                        trailingContent =
                            if ("trailingContent" in node.slots) {
                                { context.slot(node, "trailingContent") }
                            } else null,
                    ) {
                        context.slot(node, "content")
                    }
            }
        }
        else -> error("Unsupported Material 3 UI component: ${node.type}")
    }
}

@Composable
private fun pluginMenuChildren(node: PluginUiNode, context: PluginRenderContext) {
    val groups = node.children.filter { it.type == "DropdownMenuGroup" }
    node.children.forEach { child ->
        CompositionLocalProvider(
            LocalPluginMenuGroupShapes provides
                if (child.type == "DropdownMenuGroup")
                    MenuDefaults.groupShape(groups.indexOf(child), groups.size)
                else null
        ) {
            context.render(child)
        }
    }
}

@Composable
private fun PluginMaterialMenuItem(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val enabled = node.flag("enabled", true)
    val text: @Composable () -> Unit = { context.slot(node, "text") }
    val leading = context.slotContent(node, "leadingIcon")
    val trailing = context.slotContent(node, "trailingIcon")
    val supporting = context.slotContent(node, "supportingText")
    val defaults = LocalPluginMenuItemShapes.current ?: MenuDefaults.itemShapes()
    val shapes =
        defaults.copy(
            shape = pluginShape(node.text("shape"), defaults.shape),
            selectedShape = pluginShape(node.text("selectedShape"), defaults.selectedShape),
        )
    val selectable = "selected" in node.properties || "checked" in node.properties
    val colors =
        pluginColors(
            node,
            if (selectable) MenuDefaults.selectableItemColors() else MenuDefaults.itemColors(),
        )
    val padding =
        pluginPadding(
            node.properties["contentPadding"],
            if (
                selectable ||
                    supporting != null ||
                    "shape" in node.properties ||
                    LocalPluginMenuItemShapes.current != null
            )
                MenuDefaults.DropdownMenuSelectableItemContentPadding
            else MenuDefaults.DropdownMenuItemContentPadding,
        )
    when {
        "checked" in node.properties ->
            DropdownMenuItem(
                checked = node.flag("checked"),
                onCheckedChange = { context.emit(node, "onCheckedChange", JsonPrimitive(it)) },
                text = text,
                shapes = shapes,
                modifier = modifier,
                enabled = enabled,
                leadingIcon = leading,
                checkedLeadingIcon = context.slotContent(node, "checkedLeadingIcon"),
                trailingIcon = trailing,
                supportingText = supporting,
                colors = colors,
                contentPadding = padding,
            )
        "selected" in node.properties ->
            DropdownMenuItem(
                selected = node.flag("selected"),
                onClick = { context.emit(node, "onClick") },
                text = text,
                shapes = shapes,
                modifier = modifier,
                enabled = enabled,
                leadingIcon = leading,
                selectedLeadingIcon = context.slotContent(node, "selectedLeadingIcon"),
                trailingIcon = trailing,
                supportingText = supporting,
                colors = colors,
                contentPadding = padding,
            )
        supporting != null ||
            "shape" in node.properties ||
            LocalPluginMenuItemShapes.current != null ->
            DropdownMenuItem(
                onClick = { context.emit(node, "onClick") },
                text = text,
                shape = shapes.shape,
                modifier = modifier,
                enabled = enabled,
                leadingIcon = leading,
                trailingIcon = trailing,
                supportingText = supporting,
                colors = colors,
                contentPadding = padding,
            )
        else ->
            DropdownMenuItem(
                text = text,
                onClick = { context.emit(node, "onClick") },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = leading,
                trailingIcon = trailing,
                colors = colors,
                contentPadding = padding,
            )
    }
}
