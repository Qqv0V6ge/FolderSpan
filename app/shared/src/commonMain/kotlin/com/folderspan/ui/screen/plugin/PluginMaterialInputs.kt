@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.folderspan.plugin.PluginUiNode
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.*

@Composable
internal fun PluginMaterialInputs(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val enabled = node.flag("enabled", true)
    val click = { context.emit(node, "onClick") }
    when (node.type) {
        "Checkbox" ->
            Checkbox(
                node.flag("checked"),
                if ("onCheckedChange" in node.properties) {
                    { context.emit(node, "onCheckedChange", JsonPrimitive(it)) }
                } else null,
                modifier,
                enabled,
                colors = pluginColors(node, CheckboxDefaults.colors()),
            )
        "TriStateCheckbox" ->
            TriStateCheckbox(
                when (node.text("state")) {
                    "on" -> ToggleableState.On
                    "indeterminate" -> ToggleableState.Indeterminate
                    else -> ToggleableState.Off
                },
                if ("onClick" in node.properties) click else null,
                modifier,
                enabled,
                colors = pluginColors(node, CheckboxDefaults.colors()),
            )
        "RadioButton" ->
            RadioButton(
                node.flag("selected"),
                if ("onClick" in node.properties) click else null,
                modifier,
                enabled,
                colors = pluginColors(node, RadioButtonDefaults.colors()),
            )
        "Switch" ->
            Switch(
                node.flag("checked"),
                if ("onCheckedChange" in node.properties) {
                    { context.emit(node, "onCheckedChange", JsonPrimitive(it)) }
                } else null,
                modifier,
                thumbContent = context.slotContent(node, "thumbContent"),
                enabled = enabled,
                colors = pluginColors(node, SwitchDefaults.colors()),
            )
        "AssistChip" ->
            AssistChip(
                onClick = click,
                label = { context.slot(node, "label") },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = context.slotContent(node, "leadingIcon"),
                trailingIcon = context.slotContent(node, "trailingIcon"),
                shape = pluginShape(node.text("shape"), AssistChipDefaults.shape),
                colors = pluginColors(node, AssistChipDefaults.assistChipColors()),
            )
        "ElevatedAssistChip" ->
            ElevatedAssistChip(
                onClick = click,
                label = { context.slot(node, "label") },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = context.slotContent(node, "leadingIcon"),
                trailingIcon = context.slotContent(node, "trailingIcon"),
                shape = pluginShape(node.text("shape"), AssistChipDefaults.shape),
                colors = pluginColors(node, AssistChipDefaults.elevatedAssistChipColors()),
            )
        "SuggestionChip" ->
            SuggestionChip(
                onClick = click,
                label = { context.slot(node, "label") },
                modifier = modifier,
                enabled = enabled,
                icon = context.slotContent(node, "leadingIcon"),
                shape = pluginShape(node.text("shape"), SuggestionChipDefaults.shape),
                colors = pluginColors(node, SuggestionChipDefaults.suggestionChipColors()),
            )
        "ElevatedSuggestionChip" ->
            ElevatedSuggestionChip(
                onClick = click,
                label = { context.slot(node, "label") },
                modifier = modifier,
                enabled = enabled,
                icon = context.slotContent(node, "leadingIcon"),
                shape = pluginShape(node.text("shape"), SuggestionChipDefaults.shape),
                colors = pluginColors(node, SuggestionChipDefaults.elevatedSuggestionChipColors()),
            )
        "FilterChip" ->
            FilterChip(
                selected = node.flag("selected"),
                onClick = click,
                label = { context.slot(node, "label") },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = context.slotContent(node, "leadingIcon"),
                trailingIcon = context.slotContent(node, "trailingIcon"),
                shape = pluginShape(node.text("shape"), FilterChipDefaults.shape),
                colors = pluginColors(node, FilterChipDefaults.filterChipColors()),
            )
        "ElevatedFilterChip" ->
            ElevatedFilterChip(
                selected = node.flag("selected"),
                onClick = click,
                label = { context.slot(node, "label") },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = context.slotContent(node, "leadingIcon"),
                trailingIcon = context.slotContent(node, "trailingIcon"),
                shape = pluginShape(node.text("shape"), FilterChipDefaults.shape),
                colors = pluginColors(node, FilterChipDefaults.elevatedFilterChipColors()),
            )
        "InputChip" ->
            InputChip(
                selected = node.flag("selected"),
                onClick = click,
                label = { context.slot(node, "label") },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = context.slotContent(node, "leadingIcon"),
                trailingIcon = context.slotContent(node, "trailingIcon"),
                avatar = context.slotContent(node, "avatar"),
                shape = pluginShape(node.text("shape"), InputChipDefaults.shape),
                colors = pluginColors(node, InputChipDefaults.inputChipColors()),
            )
        "TextField",
        "OutlinedTextField" -> {
            val input =
                context.viewState.inputs.getOrPut(node.text("key")) {
                    PluginInputState(node.text("value"))
                }
            val acknowledged = context.eventSequence
            SideEffect {
                if ("value" in node.properties)
                    input.accept(node.text("value"), acknowledged)
            }
            val change: (TextFieldValue) -> Unit = {
                input.value = it
                context.emit(node, "onValueChange", JsonPrimitive(it.text))
            }
            val keyboard =
                KeyboardOptions(
                    keyboardType =
                        when (node.text("keyboardType")) {
                            "ascii" -> KeyboardType.Ascii
                            "number" -> KeyboardType.Number
                            "phone" -> KeyboardType.Phone
                            "uri" -> KeyboardType.Uri
                            "email" -> KeyboardType.Email
                            "password" -> KeyboardType.Password
                            "numberPassword" -> KeyboardType.NumberPassword
                            "decimal" -> KeyboardType.Decimal
                            else -> KeyboardType.Text
                        },
                    imeAction =
                        when (node.text("imeAction")) {
                            "none" -> ImeAction.None
                            "go" -> ImeAction.Go
                            "search" -> ImeAction.Search
                            "send" -> ImeAction.Send
                            "previous" -> ImeAction.Previous
                            "next" -> ImeAction.Next
                            "done" -> ImeAction.Done
                            else -> ImeAction.Default
                        },
                )
            val actions =
                if ("onKeyboardAction" in node.properties)
                    KeyboardActions(onAny = { context.emit(node, "onKeyboardAction") })
                else KeyboardActions.Default
            val transformation =
                if (node.flag("password")) PasswordVisualTransformation()
                else VisualTransformation.None
            if (node.type == "TextField")
                TextField(
                    value = input.value,
                    onValueChange = change,
                    modifier = modifier,
                    enabled = enabled,
                    readOnly = node.flag("readOnly"),
                    textStyle =
                        if ("textStyle" in node.properties) pluginTypography(node.text("textStyle"))
                        else LocalTextStyle.current,
                    label = context.slotContent(node, "label"),
                    placeholder = context.slotContent(node, "placeholder"),
                    leadingIcon = context.slotContent(node, "leadingIcon"),
                    trailingIcon = context.slotContent(node, "trailingIcon"),
                    prefix = context.slotContent(node, "prefix"),
                    suffix = context.slotContent(node, "suffix"),
                    supportingText = context.slotContent(node, "supportingText"),
                    isError = node.flag("isError"),
                    visualTransformation = transformation,
                    keyboardOptions = keyboard,
                    keyboardActions = actions,
                    singleLine = node.flag("singleLine"),
                    maxLines =
                        node.integer("maxLines", if (node.flag("singleLine")) 1 else Int.MAX_VALUE),
                    minLines = node.integer("minLines", 1),
                    shape = pluginShape(node.text("shape"), TextFieldDefaults.shape),
                    colors = pluginColors(node, TextFieldDefaults.colors()),
                )
            else
                OutlinedTextField(
                    value = input.value,
                    onValueChange = change,
                    modifier = modifier,
                    enabled = enabled,
                    readOnly = node.flag("readOnly"),
                    textStyle =
                        if ("textStyle" in node.properties) pluginTypography(node.text("textStyle"))
                        else LocalTextStyle.current,
                    label = context.slotContent(node, "label"),
                    placeholder = context.slotContent(node, "placeholder"),
                    leadingIcon = context.slotContent(node, "leadingIcon"),
                    trailingIcon = context.slotContent(node, "trailingIcon"),
                    prefix = context.slotContent(node, "prefix"),
                    suffix = context.slotContent(node, "suffix"),
                    supportingText = context.slotContent(node, "supportingText"),
                    isError = node.flag("isError"),
                    visualTransformation = transformation,
                    keyboardOptions = keyboard,
                    keyboardActions = actions,
                    singleLine = node.flag("singleLine"),
                    maxLines =
                        node.integer("maxLines", if (node.flag("singleLine")) 1 else Int.MAX_VALUE),
                    minLines = node.integer("minLines", 1),
                    shape = pluginShape(node.text("shape"), OutlinedTextFieldDefaults.shape),
                    colors = pluginColors(node, OutlinedTextFieldDefaults.colors()),
                )
        }
        "SecureTextField",
        "OutlinedSecureTextField" -> {
            val input =
                context.viewState.secureInputs.getOrPut(node.text("key")) {
                    TextFieldState(node.text("value"))
                }
            val accepted =
                context.viewState.inputs.getOrPut(node.text("key")) {
                    PluginInputState(node.text("value"))
                }
            val latestContext by rememberUpdatedState(context)
            val latestNode by rememberUpdatedState(node)
            val acknowledged = context.eventSequence
            SideEffect {
                if (
                    accepted.accept(node.text("value"), acknowledged) &&
                        input.text.toString() != accepted.controlled
                ) {
                    input.setTextAndPlaceCursorAtEnd(accepted.controlled)
                }
            }
            LaunchedEffect(input) {
                snapshotFlow { input.text.toString() }
                    .collect {
                        if (it != accepted.controlled)
                            latestContext.emit(latestNode, "onValueChange", JsonPrimitive(it))
                    }
            }
            val label: (@Composable TextFieldLabelScope.() -> Unit)? =
                if ("label" in node.slots) {
                    { context.slot(node, "label") }
                } else null
            val obfuscation =
                when (node.text("textObfuscationMode")) {
                    "hidden" -> TextObfuscationMode.Hidden
                    "visible" -> TextObfuscationMode.Visible
                    else -> TextObfuscationMode.RevealLastTyped
                }
            val character = node.text("textObfuscationCharacter", "\u2022").single()
            if (node.type == "SecureTextField")
                SecureTextField(
                    state = input,
                    modifier = modifier,
                    enabled = enabled,
                    textStyle =
                        if ("textStyle" in node.properties) pluginTypography(node.text("textStyle"))
                        else LocalTextStyle.current,
                    label = label,
                    placeholder = context.slotContent(node, "placeholder"),
                    leadingIcon = context.slotContent(node, "leadingIcon"),
                    trailingIcon = context.slotContent(node, "trailingIcon"),
                    prefix = context.slotContent(node, "prefix"),
                    suffix = context.slotContent(node, "suffix"),
                    supportingText = context.slotContent(node, "supportingText"),
                    isError = node.flag("isError"),
                    textObfuscationMode = obfuscation,
                    textObfuscationCharacter = character,
                    contentPadding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            if (label == null) TextFieldDefaults.contentPaddingWithoutLabel()
                            else TextFieldDefaults.contentPaddingWithLabel(),
                        ),
                    shape = pluginShape(node.text("shape"), TextFieldDefaults.shape),
                    colors = pluginColors(node, TextFieldDefaults.colors()),
                    onKeyboardAction =
                        if ("onKeyboardAction" in node.properties) {
                            { context.emit(node, "onKeyboardAction") }
                        } else null,
                )
            else
                OutlinedSecureTextField(
                    state = input,
                    modifier = modifier,
                    enabled = enabled,
                    textStyle =
                        if ("textStyle" in node.properties) pluginTypography(node.text("textStyle"))
                        else LocalTextStyle.current,
                    label = label,
                    placeholder = context.slotContent(node, "placeholder"),
                    leadingIcon = context.slotContent(node, "leadingIcon"),
                    trailingIcon = context.slotContent(node, "trailingIcon"),
                    prefix = context.slotContent(node, "prefix"),
                    suffix = context.slotContent(node, "suffix"),
                    supportingText = context.slotContent(node, "supportingText"),
                    isError = node.flag("isError"),
                    textObfuscationMode = obfuscation,
                    textObfuscationCharacter = character,
                    contentPadding =
                        pluginPadding(
                            node.properties["contentPadding"],
                            OutlinedTextFieldDefaults.contentPadding(),
                        ),
                    shape = pluginShape(node.text("shape"), OutlinedTextFieldDefaults.shape),
                    colors = pluginColors(node, OutlinedTextFieldDefaults.colors()),
                    onKeyboardAction =
                        if ("onKeyboardAction" in node.properties) {
                            { context.emit(node, "onKeyboardAction") }
                        } else null,
                )
        }
        "Slider",
        "RangeSlider" -> {
            val range = node.properties["valueRange"] as? JsonArray
            val limits =
                (range?.get(0)?.jsonPrimitive?.float ?: 0f)..(range?.get(1)?.jsonPrimitive?.float
                        ?: 1f)
            val desired = node.properties.getValue("value")
            var current by remember(node.type) { mutableStateOf(desired) }
            var editedAt by remember(node.type) { mutableLongStateOf(0) }
            val acknowledged = context.eventSequence
            SideEffect {
                if (acknowledged >= editedAt) {
                    current = desired
                }
            }
            val change: (JsonElement) -> Unit = {
                current = it
                context.emit(node, "onValueChange", it)
                editedAt = context.viewState.sequence
            }
            val finished =
                if ("onValueChangeFinished" in node.properties) {
                    { context.emit(node, "onValueChangeFinished") }
                } else null
            val colors = pluginColors(node, SliderDefaults.colors())
            if (node.type == "Slider") {
                val interaction = remember { MutableInteractionSource() }
                Slider(
                    value = current.jsonPrimitive.float,
                    onValueChange = { change(JsonPrimitive(it)) },
                    modifier = modifier,
                    enabled = enabled,
                    valueRange = limits,
                    steps = node.integer("steps"),
                    onValueChangeFinished = finished,
                    colors = colors,
                    interactionSource = interaction,
                    thumb = {
                        if ("thumb" in node.slots) context.slot(node, "thumb")
                        else
                            SliderDefaults.Thumb(
                                interactionSource = interaction,
                                colors = colors,
                                enabled = enabled,
                            )
                    },
                    track = {
                        if ("track" in node.slots) context.slot(node, "track")
                        else
                            SliderDefaults.Track(
                                sliderState = it,
                                colors = colors,
                                enabled = enabled,
                            )
                    },
                )
            } else {
                val value = current as JsonArray
                val startInteraction = remember { MutableInteractionSource() }
                val endInteraction = remember { MutableInteractionSource() }
                RangeSlider(
                    value = value[0].jsonPrimitive.float..value[1].jsonPrimitive.float,
                    onValueChange = {
                        change(
                            JsonArray(
                                listOf(JsonPrimitive(it.start), JsonPrimitive(it.endInclusive))
                            )
                        )
                    },
                    modifier = modifier,
                    enabled = enabled,
                    valueRange = limits,
                    steps = node.integer("steps"),
                    onValueChangeFinished = finished,
                    colors = colors,
                    startInteractionSource = startInteraction,
                    endInteractionSource = endInteraction,
                    startThumb = {
                        if ("startThumb" in node.slots) context.slot(node, "startThumb")
                        else
                            SliderDefaults.Thumb(
                                interactionSource = startInteraction,
                                colors = colors,
                                enabled = enabled,
                            )
                    },
                    endThumb = {
                        if ("endThumb" in node.slots) context.slot(node, "endThumb")
                        else
                            SliderDefaults.Thumb(
                                interactionSource = endInteraction,
                                colors = colors,
                                enabled = enabled,
                            )
                    },
                    track = {
                        if ("track" in node.slots) context.slot(node, "track")
                        else
                            SliderDefaults.Track(
                                rangeSliderState = it,
                                colors = colors,
                                enabled = enabled,
                            )
                    },
                )
            }
        }
        "VerticalSlider" -> {
            val limits =
                (node.properties["valueRange"] as? JsonArray)?.let {
                    it[0].jsonPrimitive.float..it[1].jsonPrimitive.float
                } ?: 0f..1f
            val steps = node.integer("steps")
            val finished by rememberUpdatedState({ context.emit(node, "onValueChangeFinished") })
            val state =
                key(limits, steps) {
                    rememberSliderState(node.number("value"), steps, { finished() }, limits)
                }
            SideEffect {
                state.value = node.number("value")
                state.onValueChange = {
                    state.value = it
                    context.emit(node, "onValueChange", JsonPrimitive(it))
                }
            }
            val interaction = remember { MutableInteractionSource() }
            val colors = pluginColors(node, SliderDefaults.colors())
            VerticalSlider(
                state,
                modifier,
                enabled,
                reverseDirection = node.flag("reverseDirection"),
                colors = colors,
                interactionSource = interaction,
                thumb = {
                    if ("thumb" in node.slots) context.slot(node, "thumb")
                    else
                        SliderDefaults.Thumb(
                            interactionSource = interaction,
                            sliderState = it,
                            colors = colors,
                            enabled = enabled,
                            thumbSize = DpSize(44.dp, 4.dp),
                        )
                },
                track = {
                    if ("track" in node.slots) context.slot(node, "track")
                    else SliderDefaults.Track(sliderState = it, colors = colors, enabled = enabled)
                },
            )
        }
        "DatePicker",
        "DateRangePicker" -> PluginMaterialDate(node, context, modifier)
        "DatePickerDialog" -> {
            val dismiss = { context.emit(node, "onDismissRequest") }
            PluginOverlayRegistration(context.overlays, node, true) {
                if (node.flag("dismissOnBackPress", true)) dismiss()
            }
            DatePickerDialog(
                onDismissRequest = dismiss,
                confirmButton = { context.slot(node, "confirmButton") },
                modifier = modifier,
                dismissButton = context.slotContent(node, "dismissButton"),
                shape = pluginShape(node.text("shape"), DatePickerDefaults.shape),
                colors = pluginColors(node, DatePickerDefaults.colors()),
                properties = pluginDialogProperties(node),
            ) {
                context.slot(node, "content")
            }
        }
        "TimePickerDialog" -> {
            val dismiss = { context.emit(node, "onDismissRequest") }
            PluginOverlayRegistration(context.overlays, node, true) {
                if (node.flag("dismissOnBackPress", true)) dismiss()
            }
            PluginPageModal(context.overlays, dismiss, node.flag("dismissOnClickOutside", true)) {
                Surface(
                    modifier = modifier.clipToBounds(),
                    shape = pluginShape(node.text("shape"), TimePickerDialogDefaults.shape),
                    color =
                        node.componentColor(
                            "containerColor",
                            TimePickerDialogDefaults.containerColor,
                        ),
                    tonalElevation = 6.dp,
                ) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState())
                            .sizeIn(minWidth = 280.dp, maxWidth = 560.dp, maxHeight = 560.dp)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        context.slot(node, "title")
                        // Only the clock can overflow. Keep the action row within the page width.
                        Box(Modifier.align(Alignment.CenterHorizontally).horizontalScroll(rememberScrollState())) {
                            context.slot(node, "content")
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            context.slot(node, "modeToggleButton")
                            Spacer(Modifier.weight(1f))
                            context.slot(node, "dismissButton")
                            context.slot(node, "confirmButton")
                        }
                    }
                }
            }
        }
        "TimePicker",
        "TimeInput" -> {
            val initial = node.initial()
            val state =
                rememberTimePickerState(
                    initial.integer("hour"),
                    initial.integer("minute"),
                    initial.flag("is24Hour"),
                )
            PluginControllerEffect(
                node,
                context,
                {
                    controllerState(
                        "hour" to JsonPrimitive(state.hour),
                        "minute" to JsonPrimitive(state.minute),
                        "is24Hour" to JsonPrimitive(state.is24hour),
                    )
                },
            ) { _, args ->
                val params = args as JsonObject
                state.hour = params.integer("hour")
                state.minute = params.integer("minute")
                JsonNull
            }
            if (node.type == "TimeInput")
                TimeInput(state, modifier, colors = pluginColors(node, TimePickerDefaults.colors()))
            else
                TimePicker(
                    state,
                    modifier,
                    colors = pluginColors(node, TimePickerDefaults.colors()),
                    layoutType =
                        when (node.text("layoutType")) {
                            "horizontal" -> TimePickerLayoutType.Horizontal
                            "vertical" -> TimePickerLayoutType.Vertical
                            else -> TimePickerDefaults.layoutType()
                        },
                )
        }
    }
}

internal fun pluginDialogProperties(node: PluginUiNode) =
    DialogProperties(
        dismissOnBackPress = node.flag("dismissOnBackPress", true),
        dismissOnClickOutside = node.flag("dismissOnClickOutside", true),
        usePlatformDefaultWidth =
            node.flag(
                "usePlatformDefaultWidth",
                node.type !in setOf("DatePickerDialog", "TimePickerDialog"),
            ),
    )

@Composable
private fun PluginMaterialDate(
    node: PluginUiNode,
    context: PluginRenderContext,
    modifier: Modifier,
) {
    val initial = node.initial()
    val years =
        (node.properties["yearRange"] as? JsonArray)?.let {
            it[0].jsonPrimitive.int..it[1].jsonPrimitive.int
        } ?: DatePickerDefaults.YearRange
    val mode =
        if (initial.string("displayMode") == "input") DisplayMode.Input else DisplayMode.Picker
    val dates = node.properties["selectableDates"] as? JsonObject
    val selectable =
        remember(dates) {
            val min = dates?.millis("min")
            val max = dates?.millis("max")
            val excluded = (dates?.get("excluded") as? JsonArray).orEmpty()
                .mapTo(mutableSetOf()) { it.jsonPrimitive.long }
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    (min?.let { utcTimeMillis >= it } ?: true) &&
                        (max?.let { utcTimeMillis <= it } ?: true) &&
                        utcTimeMillis !in excluded
            }
        }
    if (node.type == "DatePicker") {
        val previous = remember { arrayOfNulls<DatePickerState>(1) }
        val state = key(years) {
            val retained = remember { previous[0] }
            rememberDatePickerState(
                if (retained == null) initial.millis("selectedDateMillis")
                else retained.selectedDateMillis.inPluginYears(years),
                if (retained == null) initial.millis("displayedMonthMillis")
                else pluginDateMonth(retained.displayedMonthMillis, years),
                years,
                retained?.displayMode ?: mode,
                selectable,
            )
        }
        SideEffect { previous[0] = state }
        PluginControllerEffect(
            node,
            context,
            {
                controllerState(
                    "selectedDateMillis" to
                        (state.selectedDateMillis?.let(::JsonPrimitive) ?: JsonNull),
                    "displayedMonthMillis" to JsonPrimitive(state.displayedMonthMillis),
                    "displayMode" to
                        JsonPrimitive(
                            if (state.displayMode == DisplayMode.Input) "input" else "picker"
                        ),
                )
            },
        ) { method, args ->
            val params = args as JsonObject
            when (method) {
                "select" -> state.selectedDateMillis = params.millis("millis")
                "displayMonth" ->
                    state.displayedMonthMillis = params.getValue("millis").jsonPrimitive.long
                "setDisplayMode" ->
                    state.displayMode =
                        if (params.string("value") == "input") DisplayMode.Input
                        else DisplayMode.Picker
            }
            JsonNull
        }
        when {
            "title" in node.slots && "headline" in node.slots ->
                DatePicker(
                    state,
                    modifier,
                    colors = pluginColors(node, DatePickerDefaults.colors()),
                    showModeToggle = node.flag("showModeToggle", true),
                    title = context.slotContent(node, "title"),
                    headline = context.slotContent(node, "headline"),
                )
            "title" in node.slots ->
                DatePicker(
                    state,
                    modifier,
                    colors = pluginColors(node, DatePickerDefaults.colors()),
                    showModeToggle = node.flag("showModeToggle", true),
                    title = context.slotContent(node, "title"),
                )
            "headline" in node.slots ->
                DatePicker(
                    state,
                    modifier,
                    colors = pluginColors(node, DatePickerDefaults.colors()),
                    showModeToggle = node.flag("showModeToggle", true),
                    headline = context.slotContent(node, "headline"),
                )
            else ->
                DatePicker(
                    state,
                    modifier,
                    colors = pluginColors(node, DatePickerDefaults.colors()),
                    showModeToggle = node.flag("showModeToggle", true),
                )
        }
    } else {
        val previous = remember { arrayOfNulls<DateRangePickerState>(1) }
        val state = key(years) {
            val retained = remember { previous[0] }
            val start = if (retained == null) initial.millis("selectedStartDateMillis")
                else retained.selectedStartDateMillis.inPluginYears(years)
            val end = if (retained == null) initial.millis("selectedEndDateMillis")
                else retained.selectedEndDateMillis.inPluginYears(years).takeIf { start != null }
            rememberDateRangePickerState(
                start,
                end,
                initialDisplayedMonthMillis = if (retained == null) initial.millis("displayedMonthMillis")
                    else pluginDateMonth(retained.displayedMonthMillis, years),
                yearRange = years,
                initialDisplayMode = retained?.displayMode ?: mode,
                selectableDates = selectable,
            )
        }
        SideEffect { previous[0] = state }
        PluginControllerEffect(
            node,
            context,
            {
                controllerState(
                    "selectedStartDateMillis" to
                        (state.selectedStartDateMillis?.let(::JsonPrimitive) ?: JsonNull),
                    "selectedEndDateMillis" to
                        (state.selectedEndDateMillis?.let(::JsonPrimitive) ?: JsonNull),
                    "displayedMonthMillis" to JsonPrimitive(state.displayedMonthMillis),
                    "displayMode" to
                        JsonPrimitive(
                            if (state.displayMode == DisplayMode.Input) "input" else "picker"
                        ),
                )
            },
        ) { method, args ->
            val params = args as JsonObject
            when (method) {
                "displayMonth" ->
                    state.displayedMonthMillis = params.getValue("millis").jsonPrimitive.long
                "setSelection" -> state.setSelection(params.millis("start"), params.millis("end"))
                "setDisplayMode" ->
                    state.displayMode =
                        if (params.string("value") == "input") DisplayMode.Input
                        else DisplayMode.Picker
            }
            JsonNull
        }
        when {
            "title" in node.slots && "headline" in node.slots ->
                DateRangePicker(
                    state,
                    modifier,
                    colors = pluginColors(node, DatePickerDefaults.colors()),
                    showModeToggle = node.flag("showModeToggle", true),
                    title = context.slotContent(node, "title"),
                    headline = context.slotContent(node, "headline"),
                )
            "title" in node.slots ->
                DateRangePicker(
                    state,
                    modifier,
                    colors = pluginColors(node, DatePickerDefaults.colors()),
                    showModeToggle = node.flag("showModeToggle", true),
                    title = context.slotContent(node, "title"),
                )
            "headline" in node.slots ->
                DateRangePicker(
                    state,
                    modifier,
                    colors = pluginColors(node, DatePickerDefaults.colors()),
                    showModeToggle = node.flag("showModeToggle", true),
                    headline = context.slotContent(node, "headline"),
                )
            else ->
                DateRangePicker(
                    state,
                    modifier,
                    colors = pluginColors(node, DatePickerDefaults.colors()),
                    showModeToggle = node.flag("showModeToggle", true),
                )
        }
    }
}

private fun Long?.inPluginYears(years: IntRange): Long? =
    this?.takeIf { Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).year in years }

private fun pluginDateMonth(millis: Long, years: IntRange): Long {
    val date = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC)
    return LocalDate(date.year.coerceIn(years), date.month, 1).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
}
