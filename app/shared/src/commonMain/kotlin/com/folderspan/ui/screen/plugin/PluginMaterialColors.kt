@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import com.folderspan.plugin.PluginUiNode

@Composable
internal fun pluginColors(
    node: PluginUiNode,
    defaults: WideNavigationRailColors,
): WideNavigationRailColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentColor("contentColor"),
        modalContainerColor = node.componentColor("modalContainerColor"),
        modalScrimColor = node.componentColor("modalScrimColor"),
        modalContentColor = node.componentColor("modalContentColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: RichTooltipColors): RichTooltipColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentColor("contentColor"),
        titleContentColor = node.componentColor("titleContentColor"),
        actionContentColor = node.componentColor("actionContentColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: ToggleButtonColors): ToggleButtonColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentContentColor(),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledContentColor = node.componentColor("disabledContentColor"),
        checkedContainerColor = node.componentColor("checkedContainerColor"),
        checkedContentColor = node.componentContentColor("checkedContentColor", "checkedContainerColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: TimePickerColors): TimePickerColors =
    defaults.copy(
        clockDialColor = node.componentColor("clockDialColor"),
        selectorColor = node.componentColor("selectorColor"),
        containerColor = node.componentColor("containerColor"),
        periodSelectorBorderColor = node.componentColor("periodSelectorBorderColor"),
        clockDialSelectedContentColor = node.componentColor("clockDialSelectedContentColor"),
        clockDialUnselectedContentColor = node.componentColor("clockDialUnselectedContentColor"),
        periodSelectorSelectedContainerColor =
            node.componentColor("periodSelectorSelectedContainerColor"),
        periodSelectorUnselectedContainerColor =
            node.componentColor("periodSelectorUnselectedContainerColor"),
        periodSelectorSelectedContentColor =
            node.componentColor("periodSelectorSelectedContentColor"),
        periodSelectorUnselectedContentColor =
            node.componentColor("periodSelectorUnselectedContentColor"),
        timeSelectorSelectedContainerColor =
            node.componentColor("timeSelectorSelectedContainerColor"),
        timeSelectorUnselectedContainerColor =
            node.componentColor("timeSelectorUnselectedContainerColor"),
        timeSelectorSelectedContentColor = node.componentColor("timeSelectorSelectedContentColor"),
        timeSelectorUnselectedContentColor =
            node.componentColor("timeSelectorUnselectedContentColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: TextFieldColors): TextFieldColors =
    defaults.copy(
        focusedTextColor = node.componentColor("focusedTextColor"),
        unfocusedTextColor = node.componentColor("unfocusedTextColor"),
        disabledTextColor = node.componentColor("disabledTextColor"),
        errorTextColor = node.componentColor("errorTextColor"),
        focusedContainerColor = node.componentColor("focusedContainerColor"),
        unfocusedContainerColor = node.componentColor("unfocusedContainerColor"),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        errorContainerColor = node.componentColor("errorContainerColor"),
        cursorColor = node.componentColor("cursorColor"),
        errorCursorColor = node.componentColor("errorCursorColor"),
        focusedIndicatorColor = node.componentColor("focusedIndicatorColor"),
        unfocusedIndicatorColor = node.componentColor("unfocusedIndicatorColor"),
        disabledIndicatorColor = node.componentColor("disabledIndicatorColor"),
        errorIndicatorColor = node.componentColor("errorIndicatorColor"),
        focusedLeadingIconColor = node.componentColor("focusedLeadingIconColor"),
        unfocusedLeadingIconColor = node.componentColor("unfocusedLeadingIconColor"),
        disabledLeadingIconColor = node.componentColor("disabledLeadingIconColor"),
        errorLeadingIconColor = node.componentColor("errorLeadingIconColor"),
        focusedTrailingIconColor = node.componentColor("focusedTrailingIconColor"),
        unfocusedTrailingIconColor = node.componentColor("unfocusedTrailingIconColor"),
        disabledTrailingIconColor = node.componentColor("disabledTrailingIconColor"),
        errorTrailingIconColor = node.componentColor("errorTrailingIconColor"),
        focusedLabelColor = node.componentColor("focusedLabelColor"),
        unfocusedLabelColor = node.componentColor("unfocusedLabelColor"),
        disabledLabelColor = node.componentColor("disabledLabelColor"),
        errorLabelColor = node.componentColor("errorLabelColor"),
        focusedPlaceholderColor = node.componentColor("focusedPlaceholderColor"),
        unfocusedPlaceholderColor = node.componentColor("unfocusedPlaceholderColor"),
        disabledPlaceholderColor = node.componentColor("disabledPlaceholderColor"),
        errorPlaceholderColor = node.componentColor("errorPlaceholderColor"),
        focusedSupportingTextColor = node.componentColor("focusedSupportingTextColor"),
        unfocusedSupportingTextColor = node.componentColor("unfocusedSupportingTextColor"),
        disabledSupportingTextColor = node.componentColor("disabledSupportingTextColor"),
        errorSupportingTextColor = node.componentColor("errorSupportingTextColor"),
        focusedPrefixColor = node.componentColor("focusedPrefixColor"),
        unfocusedPrefixColor = node.componentColor("unfocusedPrefixColor"),
        disabledPrefixColor = node.componentColor("disabledPrefixColor"),
        errorPrefixColor = node.componentColor("errorPrefixColor"),
        focusedSuffixColor = node.componentColor("focusedSuffixColor"),
        unfocusedSuffixColor = node.componentColor("unfocusedSuffixColor"),
        disabledSuffixColor = node.componentColor("disabledSuffixColor"),
        errorSuffixColor = node.componentColor("errorSuffixColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: SwitchColors): SwitchColors =
    defaults.copy(
        checkedThumbColor = node.componentColor("checkedThumbColor"),
        checkedTrackColor = node.componentColor("checkedTrackColor"),
        checkedBorderColor = node.componentColor("checkedBorderColor"),
        checkedIconColor = node.componentColor("checkedIconColor"),
        uncheckedThumbColor = node.componentColor("uncheckedThumbColor"),
        uncheckedTrackColor = node.componentColor("uncheckedTrackColor"),
        uncheckedBorderColor = node.componentColor("uncheckedBorderColor"),
        uncheckedIconColor = node.componentColor("uncheckedIconColor"),
        disabledCheckedThumbColor = node.componentColor("disabledCheckedThumbColor"),
        disabledCheckedTrackColor = node.componentColor("disabledCheckedTrackColor"),
        disabledCheckedBorderColor = node.componentColor("disabledCheckedBorderColor"),
        disabledCheckedIconColor = node.componentColor("disabledCheckedIconColor"),
        disabledUncheckedThumbColor = node.componentColor("disabledUncheckedThumbColor"),
        disabledUncheckedTrackColor = node.componentColor("disabledUncheckedTrackColor"),
        disabledUncheckedBorderColor = node.componentColor("disabledUncheckedBorderColor"),
        disabledUncheckedIconColor = node.componentColor("disabledUncheckedIconColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: SliderColors): SliderColors =
    defaults.copy(
        thumbColor = node.componentColor("thumbColor"),
        activeTrackColor = node.componentColor("activeTrackColor"),
        activeTickColor = node.componentColor("activeTickColor"),
        inactiveTrackColor = node.componentColor("inactiveTrackColor"),
        inactiveTickColor = node.componentColor("inactiveTickColor"),
        disabledThumbColor = node.componentColor("disabledThumbColor"),
        disabledActiveTrackColor = node.componentColor("disabledActiveTrackColor"),
        disabledActiveTickColor = node.componentColor("disabledActiveTickColor"),
        disabledInactiveTrackColor = node.componentColor("disabledInactiveTrackColor"),
        disabledInactiveTickColor = node.componentColor("disabledInactiveTickColor"),
    )

@Composable
internal fun pluginColors(
    node: PluginUiNode,
    defaults: SegmentedButtonColors,
): SegmentedButtonColors =
    defaults.copy(
        activeContainerColor = node.componentColor("activeContainerColor"),
        activeContentColor = node.componentColor("activeContentColor"),
        activeBorderColor = node.componentColor("activeBorderColor"),
        inactiveContainerColor = node.componentColor("inactiveContainerColor"),
        inactiveContentColor = node.componentColor("inactiveContentColor"),
        inactiveBorderColor = node.componentColor("inactiveBorderColor"),
        disabledActiveContainerColor = node.componentColor("disabledActiveContainerColor"),
        disabledActiveContentColor = node.componentColor("disabledActiveContentColor"),
        disabledActiveBorderColor = node.componentColor("disabledActiveBorderColor"),
        disabledInactiveContainerColor = node.componentColor("disabledInactiveContainerColor"),
        disabledInactiveContentColor = node.componentColor("disabledInactiveContentColor"),
        disabledInactiveBorderColor = node.componentColor("disabledInactiveBorderColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: SearchBarColors): SearchBarColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor", defaults.containerColor),
        dividerColor = node.componentColor("dividerColor", defaults.dividerColor),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: RadioButtonColors): RadioButtonColors =
    defaults.copy(
        selectedColor = node.componentColor("selectedColor"),
        unselectedColor = node.componentColor("unselectedColor"),
        disabledSelectedColor = node.componentColor("disabledSelectedColor"),
        disabledUnselectedColor = node.componentColor("disabledUnselectedColor"),
    )

@Composable
internal fun pluginColors(
    node: PluginUiNode,
    defaults: NavigationRailItemColors,
): NavigationRailItemColors =
    defaults.copy(
        selectedIconColor = node.componentColor("selectedIconColor"),
        selectedTextColor = node.componentColor("selectedTextColor"),
        selectedIndicatorColor = node.componentColor("selectedIndicatorColor"),
        unselectedIconColor = node.componentColor("unselectedIconColor"),
        unselectedTextColor = node.componentColor("unselectedTextColor"),
        disabledIconColor = node.componentColor("disabledIconColor"),
        disabledTextColor = node.componentColor("disabledTextColor"),
    )

@Composable
internal fun pluginColors(
    node: PluginUiNode,
    defaults: NavigationBarItemColors,
): NavigationBarItemColors =
    defaults.copy(
        selectedIconColor = node.componentColor("selectedIconColor"),
        selectedTextColor = node.componentColor("selectedTextColor"),
        selectedIndicatorColor = node.componentColor("selectedIndicatorColor"),
        unselectedIconColor = node.componentColor("unselectedIconColor"),
        unselectedTextColor = node.componentColor("unselectedTextColor"),
        disabledIconColor = node.componentColor("disabledIconColor"),
        disabledTextColor = node.componentColor("disabledTextColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: MenuItemColors): MenuItemColors =
    defaults.copy(
        textColor = node.componentColor("textColor"),
        containerColor = node.componentColor("containerColor"),
        leadingIconColor = node.componentColor("leadingIconColor"),
        trailingIconColor = node.componentColor("trailingIconColor"),
        disabledTextColor = node.componentColor("disabledTextColor"),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledLeadingIconColor = node.componentColor("disabledLeadingIconColor"),
        disabledTrailingIconColor = node.componentColor("disabledTrailingIconColor"),
        selectedTextColor = node.componentColor("selectedTextColor"),
        selectedContainerColor = node.componentColor("selectedContainerColor"),
        selectedLeadingIconColor = node.componentColor("selectedLeadingIconColor"),
        selectedTrailingIconColor = node.componentColor("selectedTrailingIconColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: IconButtonColors): IconButtonColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentContentColor(),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledContentColor = node.componentColor("disabledContentColor"),
    )

@Composable
internal fun pluginColors(
    node: PluginUiNode,
    defaults: IconToggleButtonColors,
): IconToggleButtonColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentContentColor(),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledContentColor = node.componentColor("disabledContentColor"),
        checkedContainerColor = node.componentColor("checkedContainerColor"),
        checkedContentColor = node.componentContentColor("checkedContentColor", "checkedContainerColor"),
    )

@Composable
internal fun pluginColors(
    node: PluginUiNode,
    defaults: FloatingToolbarColors,
): FloatingToolbarColors =
    defaults.copy(
        toolbarContainerColor = node.componentColor("toolbarContainerColor"),
        toolbarContentColor = node.componentColor("toolbarContentColor"),
        fabContainerColor = node.componentColor("fabContainerColor"),
        fabContentColor = node.componentColor("fabContentColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: DatePickerColors): DatePickerColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        titleContentColor = node.componentColor("titleContentColor"),
        headlineContentColor = node.componentColor("headlineContentColor"),
        weekdayContentColor = node.componentColor("weekdayContentColor"),
        subheadContentColor = node.componentColor("subheadContentColor"),
        navigationContentColor = node.componentColor("navigationContentColor"),
        yearContentColor = node.componentColor("yearContentColor"),
        disabledYearContentColor = node.componentColor("disabledYearContentColor"),
        currentYearContentColor = node.componentColor("currentYearContentColor"),
        selectedYearContentColor = node.componentColor("selectedYearContentColor"),
        disabledSelectedYearContentColor = node.componentColor("disabledSelectedYearContentColor"),
        selectedYearContainerColor = node.componentColor("selectedYearContainerColor"),
        disabledSelectedYearContainerColor =
            node.componentColor("disabledSelectedYearContainerColor"),
        dayContentColor = node.componentColor("dayContentColor"),
        disabledDayContentColor = node.componentColor("disabledDayContentColor"),
        selectedDayContentColor = node.componentColor("selectedDayContentColor"),
        disabledSelectedDayContentColor = node.componentColor("disabledSelectedDayContentColor"),
        selectedDayContainerColor = node.componentColor("selectedDayContainerColor"),
        disabledSelectedDayContainerColor =
            node.componentColor("disabledSelectedDayContainerColor"),
        todayContentColor = node.componentColor("todayContentColor"),
        todayDateBorderColor = node.componentColor("todayDateBorderColor"),
        dayInSelectionRangeContainerColor =
            node.componentColor("dayInSelectionRangeContainerColor"),
        dayInSelectionRangeContentColor = node.componentColor("dayInSelectionRangeContentColor"),
        dividerColor = node.componentColor("dividerColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: ChipColors): ChipColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        labelColor = node.componentColor("labelColor"),
        leadingIconContentColor = node.componentColor("leadingIconContentColor"),
        trailingIconContentColor = node.componentColor("trailingIconContentColor"),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledLabelColor = node.componentColor("disabledLabelColor"),
        disabledLeadingIconContentColor = node.componentColor("disabledLeadingIconContentColor"),
        disabledTrailingIconContentColor = node.componentColor("disabledTrailingIconContentColor"),
    )

@Composable
internal fun pluginColors(
    node: PluginUiNode,
    defaults: SelectableChipColors,
): SelectableChipColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        labelColor = node.componentColor("labelColor"),
        leadingIconColor = node.componentColor("leadingIconColor"),
        trailingIconColor = node.componentColor("trailingIconColor"),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledLabelColor = node.componentColor("disabledLabelColor"),
        disabledLeadingIconColor = node.componentColor("disabledLeadingIconColor"),
        disabledTrailingIconColor = node.componentColor("disabledTrailingIconColor"),
        selectedContainerColor = node.componentColor("selectedContainerColor"),
        disabledSelectedContainerColor = node.componentColor("disabledSelectedContainerColor"),
        selectedLabelColor = node.componentColor("selectedLabelColor"),
        selectedLeadingIconColor = node.componentColor("selectedLeadingIconColor"),
        selectedTrailingIconColor = node.componentColor("selectedTrailingIconColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: CheckboxColors): CheckboxColors =
    defaults.copy(
        checkedCheckmarkColor = node.componentColor("checkedCheckmarkColor"),
        uncheckedCheckmarkColor = node.componentColor("uncheckedCheckmarkColor"),
        checkedBoxColor = node.componentColor("checkedBoxColor"),
        uncheckedBoxColor = node.componentColor("uncheckedBoxColor"),
        disabledCheckedBoxColor = node.componentColor("disabledCheckedBoxColor"),
        disabledUncheckedBoxColor = node.componentColor("disabledUncheckedBoxColor"),
        disabledIndeterminateBoxColor = node.componentColor("disabledIndeterminateBoxColor"),
        checkedBorderColor = node.componentColor("checkedBorderColor"),
        uncheckedBorderColor = node.componentColor("uncheckedBorderColor"),
        disabledBorderColor = node.componentColor("disabledBorderColor"),
        disabledUncheckedBorderColor = node.componentColor("disabledUncheckedBorderColor"),
        disabledIndeterminateBorderColor = node.componentColor("disabledIndeterminateBorderColor"),
        disabledCheckmarkColor = node.componentColor("disabledCheckmarkColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: CardColors): CardColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentContentColor(),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledContentColor = node.componentColor("disabledContentColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: ButtonColors): ButtonColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentContentColor(),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledContentColor = node.componentColor("disabledContentColor"),
    )

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: TopAppBarColors): TopAppBarColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        scrolledContainerColor = node.componentColor("scrolledContainerColor"),
        navigationIconContentColor = node.componentColor("navigationIconContentColor"),
        titleContentColor = node.componentColor("titleContentColor"),
        actionIconContentColor = node.componentColor("actionIconContentColor"),
        subtitleContentColor = node.componentColor("subtitleContentColor"),
    )

@Composable
internal fun pluginColors(
    node: PluginUiNode,
    defaults: NavigationItemColors,
): NavigationItemColors =
    defaults.copy(
        selectedIconColor = node.componentColor("selectedIconColor"),
        selectedTextColor = node.componentColor("selectedTextColor"),
        selectedIndicatorColor = node.componentColor("selectedIndicatorColor"),
        unselectedIconColor = node.componentColor("unselectedIconColor"),
        unselectedTextColor = node.componentColor("unselectedTextColor"),
        disabledIconColor = node.componentColor("disabledIconColor"),
        disabledTextColor = node.componentColor("disabledTextColor"),
    )

@Composable
internal fun pluginDrawerItemColors(node: PluginUiNode): NavigationDrawerItemColors {
    val defaults = NavigationDrawerItemDefaults.colors()
    return NavigationDrawerItemDefaults.colors(
        selectedContainerColor =
            node.componentColor("selectedContainerColor", defaults.containerColor(true).value),
        selectedIconColor =
            node.componentColor("selectedIconColor", defaults.iconColor(true).value),
        selectedTextColor =
            node.componentColor("selectedTextColor", defaults.textColor(true).value),
        selectedBadgeColor =
            node.componentColor("selectedBadgeColor", defaults.badgeColor(true).value),
        unselectedContainerColor =
            node.componentColor("unselectedContainerColor", defaults.containerColor(false).value),
        unselectedIconColor =
            node.componentColor("unselectedIconColor", defaults.iconColor(false).value),
        unselectedTextColor =
            node.componentColor("unselectedTextColor", defaults.textColor(false).value),
        unselectedBadgeColor =
            node.componentColor("unselectedBadgeColor", defaults.badgeColor(false).value),
    )
}

@Composable
internal fun pluginColors(node: PluginUiNode, defaults: ListItemColors): ListItemColors =
    defaults.copy(
        containerColor = node.componentColor("containerColor"),
        contentColor = node.componentColor("contentColor"),
        leadingContentColor = node.componentColor("leadingContentColor"),
        trailingContentColor = node.componentColor("trailingContentColor"),
        overlineContentColor = node.componentColor("overlineContentColor"),
        supportingContentColor = node.componentColor("supportingContentColor"),
        disabledContainerColor = node.componentColor("disabledContainerColor"),
        disabledContentColor = node.componentColor("disabledContentColor"),
        disabledLeadingContentColor = node.componentColor("disabledLeadingContentColor"),
        disabledTrailingContentColor = node.componentColor("disabledTrailingContentColor"),
        disabledOverlineContentColor = node.componentColor("disabledOverlineContentColor"),
        disabledSupportingContentColor = node.componentColor("disabledSupportingContentColor"),
        selectedContainerColor = node.componentColor("selectedContainerColor"),
        selectedContentColor = node.componentColor("selectedContentColor"),
        selectedLeadingContentColor = node.componentColor("selectedLeadingContentColor"),
        selectedTrailingContentColor = node.componentColor("selectedTrailingContentColor"),
        selectedOverlineContentColor = node.componentColor("selectedOverlineContentColor"),
        selectedSupportingContentColor = node.componentColor("selectedSupportingContentColor"),
        draggedContainerColor = node.componentColor("draggedContainerColor"),
        draggedContentColor = node.componentColor("draggedContentColor"),
        draggedLeadingContentColor = node.componentColor("draggedLeadingContentColor"),
        draggedTrailingContentColor = node.componentColor("draggedTrailingContentColor"),
        draggedOverlineContentColor = node.componentColor("draggedOverlineContentColor"),
        draggedSupportingContentColor = node.componentColor("draggedSupportingContentColor"),
    )
