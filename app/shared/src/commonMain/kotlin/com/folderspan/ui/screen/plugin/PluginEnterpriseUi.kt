package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.image.decodeImage
import com.folderspan.plugin.PluginUiNode
import strings.AppStrings
import kotlinx.serialization.json.*

private fun JsonObject.array(key: String) = (this[key] as? JsonArray).orEmpty()
private fun JsonObject.selected(key: String) = array(key).map { it.jsonPrimitive.content }
private fun values(items: Collection<String>) = JsonArray(items.map(::JsonPrimitive))
private fun toggle(items: List<String>, key: String) = if (key in items) items - key else items + key

internal class PluginSliderState(initial: Float) {
    var value by mutableFloatStateOf(initial)
    var editedAt = 0L
    private var controlled = initial
    private var acceptedAt = 0L

    fun accept(next: Float, acknowledged: Long) {
        // The host can reject an edit by acknowledging it with the previous controlled value.
        if (acknowledged < editedAt || next == controlled && acknowledged == acceptedAt) return
        controlled = next
        acceptedAt = acknowledged
        value = next
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginEnterpriseNode(
    node: PluginUiNode, images: Map<String, ByteArray>, modifier: Modifier, style: PluginStyle, viewport: Dp,
    interaction: MutableInteractionSource, viewState: PluginViewState, frame: PluginUiNode,
    emit: (String, JsonElement) -> Unit, child: @Composable (PluginUiNode) -> Unit,
) {
    val p = node.properties
    val enabled = p.flag("enabled", true)
    val colors = MaterialTheme.colorScheme
    fun gap(fallback: Dp) = if ("gap" in style.props) style.gap() else fallback
    fun event(name: String) = emit(name, JsonNull)
    @Composable fun label(text: String) { Text(text, style = style.textStyle(LocalTextStyle.current), maxLines = style.maxLines, overflow = style.overflow) }
    @Composable fun content() { node.children.forEach { key(it.text("key")) { child(it) } } }
    @Composable fun support() {
        if (p.string("supportingText").isNotEmpty()) Text(
            p.string("supportingText"), Modifier.padding(start = 12.dp, top = 4.dp),
            color = if (p.flag("error")) colors.error else colors.onSurfaceVariant,
            style = style.textStyle(MaterialTheme.typography.bodySmall),
        )
    }
    val fieldWidth = if (style.props.keys.any { it in setOf("width", "minWidth", "maxWidth") }) Modifier else Modifier.widthIn(max = 280.dp)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = style.color, unfocusedTextColor = style.color,
        focusedContainerColor = if ("backgroundColor" in style.props) style.background else Color.Transparent,
        unfocusedContainerColor = if ("backgroundColor" in style.props) style.background else Color.Transparent,
    )
    when (node.type) {
        "form", "tableCell" -> Column(modifier, verticalArrangement = Arrangement.spacedBy(style.gap())) { content() }
        "formItem" -> Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(p.string("label") + if (p.flag("required")) " *" else "", style = style.textStyle(MaterialTheme.typography.labelLarge))
            content()
            if (p.string("errorText").isNotEmpty()) Text(p.string("errorText"), color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
        "inputNumber" -> {
            val controlled = p["value"]?.jsonPrimitive?.content.orEmpty()
            val input = viewState.inputs.getOrPut(node.text("key")) { PluginInputState(controlled) }
            SideEffect { if ("value" in p) input.accept(controlled, frame.eventSequence) }
            val min = p["min"]?.jsonPrimitive?.double ?: -Double.MAX_VALUE
            val max = p["max"]?.jsonPrimitive?.double ?: Double.MAX_VALUE
            val step = p["step"]?.jsonPrimitive?.double ?: 1.0
            Column(modifier.then(fieldWidth)) {
                OutlinedTextField(input.value, { next ->
                    input.value = next
                    input.editedAt = ++viewState.sequence
                    next.text.toDoubleOrNull()?.takeIf { it.isFinite() && it in min..max }?.let { emit("onChange", JsonPrimitive(it)) }
                }, modifier = Modifier.fillMaxWidth().onFocusChanged { focus ->
                    if (!focus.isFocused) {
                        input.editedAt = frame.eventSequence
                        if (input.value.text.toDoubleOrNull()?.let { it.isFinite() && it in min..max } != true) input.value = TextFieldValue(controlled)
                    }
                }, enabled = enabled, readOnly = p.flag("readOnly"), singleLine = true,
                    label = p.string("label").takeIf { it.isNotEmpty() }?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), textStyle = style.textStyle(MaterialTheme.typography.bodyMedium),
                    isError = p.flag("error") || input.value.text.isNotEmpty() && input.value.text.toDoubleOrNull()?.let { !it.isFinite() || it !in min..max } != false,
                    interactionSource = interaction, shape = style.shape, colors = fieldColors,
                    trailingIcon = { Row {
                        PluginTooltipIconButton(Icons.Default.Remove, AppStrings.ui_remove, enabled && !p.flag("readOnly")) {
                            emit("onChange", JsonPrimitive(((input.value.text.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0) - step).coerceIn(min, max)))
                        }
                        PluginTooltipIconButton(Icons.Default.Add, AppStrings.ui_add, enabled && !p.flag("readOnly")) {
                            emit("onChange", JsonPrimitive(((input.value.text.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0) + step).coerceIn(min, max)))
                        }
                    } })
                support()
            }
        }
        "select", "multiSelect", "treeSelect" -> {
            var expanded by remember { mutableStateOf(false) }
            val onExpandedChange = remember(enabled) { { next: Boolean -> if (enabled) expanded = next } }
            val multiple = node.type == "multiSelect"
            val selected = if (multiple) p.selected("value") else listOf(p.string("value"))
            val options = p.array("options").map { it.jsonObject }
            val anchor = rememberPluginOverlayAnchor()
            Column(modifier.then(fieldWidth)) {
                OutlinedTextField(
                    value = options.filter { it.string("value") in selected }.joinToString(", ") { it.string("label") },
                    onValueChange = {}, readOnly = true, singleLine = true, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().then(anchor.modifier).pickerActions(enabled) { onExpandedChange(!expanded) },
                    label = p.string("label").takeIf { it.isNotEmpty() }?.let { { Text(it) } },
                    placeholder = p.string("placeholder").takeIf { it.isNotEmpty() }?.let { { Text(it) } },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded && enabled) },
                    textStyle = style.textStyle(MaterialTheme.typography.bodyMedium),
                    shape = style.shape, interactionSource = interaction, isError = p.flag("error"), colors = fieldColors,
                )
                support()
            }
            PluginMenuOverlay(expanded && enabled, anchor, { expanded = false }) {
                options.forEach { option ->
                    val value = option.string("value")
                    DropdownMenuItem(text = { label(option.string("label")) }, leadingIcon = {
                        Box(Modifier.size(20.dp)) { if (value in selected) Icon(Icons.Default.Check, null, tint = colors.primary) }
                    }, enabled = !option.flag("disabled"), onClick = {
                        emit("onChange", if (multiple) values(toggle(selected, value)) else JsonPrimitive(value))
                        if (!multiple) expanded = false
                    })
                }
            }
        }
        "dropdown" -> {
            var expanded by remember { mutableStateOf(false) }
            val anchor = rememberPluginOverlayAnchor()
            Box(modifier) {
                OutlinedButton({ expanded = true }, modifier = anchor.modifier, enabled = enabled, shape = style.shape, interactionSource = interaction) {
                    label(p.string("text"))
                    Icon(Icons.Default.ExpandMore, null, Modifier.padding(start = 8.dp).size(20.dp))
                }
                PluginMenuOverlay(expanded && enabled, anchor, { expanded = false }) {
                    p.array("options").forEach { value ->
                        val option = value.jsonObject
                        DropdownMenuItem(text = { label(option.string("label")) }, enabled = !option.flag("disabled"), onClick = {
                            emit("onChange", JsonPrimitive(option.string("value"))); expanded = false
                        })
                    }
                }
            }
        }
        "radioGroup", "checkboxGroup" -> Column(modifier) {
            if (p.string("label").isNotEmpty()) label(p.string("label"))
            p.array("options").forEach { value ->
                val option = value.jsonObject; val id = option.string("value"); val multiple = node.type == "checkboxGroup"
                val checked = if (multiple) id in p.selected("value") else id == p.string("value")
                val active = enabled && !option.flag("disabled")
                Row(Modifier.heightIn(min = 48.dp).then(if (multiple) Modifier.toggleable(checked, active, Role.Checkbox) { emit("onChange", values(toggle(p.selected("value"), id))) }
                    else Modifier.selectable(checked, active, Role.RadioButton) { emit("onChange", JsonPrimitive(id)) }), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (multiple) Checkbox(checked, null, enabled = active) else RadioButton(checked, null, enabled = active)
                    Text(option.string("label"), style = style.textStyle(LocalTextStyle.current),
                        color = if (!active && "color" !in style.props) style.color.copy(alpha = .38f) else style.color)
                }
            }
            support()
        }
        "slider" -> Column(modifier.then(fieldWidth)) {
            val min = p.number("min"); val max = p.number("max", 100f); val step = p.number("step")
            val controlled = p.number("value", min)
            val slider = viewState.sliders.getOrPut(node.text("key")) { PluginSliderState(controlled) }
            SideEffect { if ("value" in p) slider.accept(controlled, frame.eventSequence) }
            val current = slider.value.coerceIn(min, max)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(p.string("label"), Modifier.weight(1f), style = style.textStyle(LocalTextStyle.current), maxLines = style.maxLines, overflow = style.overflow)
                Text(if (current % 1f == 0f) current.toLong().toString() else current.toString(), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            }
            Slider(current, { raw ->
                val value = if (step > 0) (kotlin.math.round((raw - min) / step) * step + min).coerceIn(min, max) else raw
                slider.value = value
                emit("onChange", JsonPrimitive(value))
            }, modifier = Modifier.semantics { contentDescription = p.string("label") }, enabled = enabled,
                valueRange = min..max, steps = if (step > 0 && (max - min) / step % 1f == 0f && (max - min) / step <= 10001) (((max - min) / step).toInt() - 1).coerceAtLeast(0) else 0,
                interactionSource = interaction)
            support()
        }
        "datePicker", "timePicker", "dateRangePicker" -> {
            var open by remember { mutableStateOf(false) }
            val onExpandedChange = remember(enabled) { { next: Boolean -> if (enabled) open = next } }
            Column(modifier.then(fieldWidth)) {
                OutlinedTextField(
                    value = if (node.type == "dateRangePicker") (p["value"] as? JsonObject)?.let { "${it.string("start")} - ${it.string("end")}" }.orEmpty() else p.string("value"),
                    onValueChange = {}, readOnly = true, singleLine = true, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().pickerActions(enabled) { onExpandedChange(!open) },
                    label = p.string("label").takeIf { it.isNotEmpty() }?.let { { Text(it) } },
                    trailingIcon = { Icon(if (node.type == "timePicker") Icons.Default.Schedule else Icons.Default.CalendarMonth, null, Modifier.size(20.dp)) },
                    textStyle = style.textStyle(MaterialTheme.typography.bodyMedium),
                    shape = style.shape, interactionSource = interaction, isError = p.flag("error"), colors = fieldColors,
                )
                support()
            }
            PluginOverlay(open && enabled, maxWidth = 400.dp, onDismiss = { open = false }) {
                PluginDateTimePicker(node, onConfirm = { value -> emit("onChange", value); open = false }, onCancel = { open = false })
            }
        }
        "tag" -> Surface(modifier, shape = style.shape, color = if ("backgroundColor" in style.props) style.background else colors.secondaryContainer) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                label(p.string("text")); if ("onClose" in p) IconButton({ event("onClose") }) { PluginIcon("close", contentDescription = AppStrings.ui_close) }
            }
        }
        "badge" -> BadgedBox(modifier = modifier, badge = { Badge { label(p.string("text")) } }) { content() }
        "avatar" -> Surface(modifier.size(40.dp), shape = androidx.compose.foundation.shape.CircleShape, color = if ("backgroundColor" in style.props) style.background else colors.primaryContainer) {
            val bytes = images[p.string("src")]; val bitmap = remember(bytes) { bytes?.let { decodeImage(it).getOrNull() } }
            if (bitmap != null) Image(bitmap, p.string("contentDescription", p.string("text")), Modifier.fillMaxSize()) else Box(contentAlignment = Alignment.Center) { label(p.string("text")) }
        }
        "descriptions" -> Column(modifier, verticalArrangement = Arrangement.spacedBy(gap(8.dp))) {
            p.array("items").forEach { Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(it.jsonObject.string("label"), Modifier.weight(1f), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                label(it.jsonObject.string("value"))
            } }
        }
        "statistic" -> Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(p.string("label"), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall); Text(p.string("prefix") + p.string("value") + p.string("suffix"), style = style.textStyle(MaterialTheme.typography.headlineSmall)) }
        "empty" -> Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) { label(p.string("text", AppStrings.ui_data_not_found)) }
        "skeleton" -> Column(modifier.semantics { contentDescription = AppStrings.ui_dialog_loading }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(p.number("lines", 3f).toInt()) { Box(Modifier.fillMaxWidth().height(16.dp).background(colors.surfaceContainerHighest, style.shape)) }
        }
        "alert" -> Surface(modifier, shape = style.shape, color = if ("backgroundColor" in style.props) style.background else if (p.string("severity") == "error") colors.errorContainer else colors.secondaryContainer) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                PluginIcon(when (p.string("severity")) { "error" -> "error"; "warning" -> "warning"; "success" -> "check"; else -> "info" }, contentDescription = p.string("severity", "info"))
                Text(p.string("text"), Modifier.weight(1f).padding(horizontal = 8.dp), style = style.textStyle(LocalTextStyle.current))
                if ("onClose" in p) IconButton({ event("onClose") }) { PluginIcon("close", contentDescription = AppStrings.ui_close) }
            }
        }
        "tabs", "collapse", "menu", "breadcrumb", "steps" -> {
            val items = p.array("items").map { it.jsonObject }
            Column(modifier) {
                if (node.type == "tabs" && items.isNotEmpty()) {
                    val selected = items.indexOfFirst { it.string("value") == p.string("value") }
                    SecondaryScrollableTabRow(selected.coerceAtLeast(0), edgePadding = 0.dp, containerColor = Color.Transparent) {
                        items.forEachIndexed { i, item -> Tab(selected == i, { emit("onChange", JsonPrimitive(item.string("value"))) },
                            enabled = !item.flag("disabled"), selectedContentColor = colors.primary, unselectedContentColor = colors.onSurfaceVariant,
                            text = { Text(item.string("label"), style = style.textStyle(MaterialTheme.typography.labelLarge)) }) }
                    }
                    if (selected >= 0) child(node.children[selected])
                } else if (node.type == "collapse") items.forEachIndexed { i, item ->
                    val expanded = item.string("value") in p.selected("value")
                    val active = !item.flag("disabled")
                    val color = if (!active && "color" !in style.props) style.color.copy(alpha = .38f) else style.color
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = active, role = Role.Button) {
                        emit("onChange", values(toggle(p.selected("value"), item.string("value"))))
                    }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(if (expanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = color)
                        Text(item.string("label"), style = style.textStyle(MaterialTheme.typography.labelLarge), color = color)
                    }
                    if (expanded) child(node.children[i])
                } else if (node.type == "menu") items.forEach { item ->
                    val selected = item.string("value") == p.string("value")
                    val active = !item.flag("disabled")
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .background(if (selected) colors.secondaryContainer else Color.Transparent)
                        .selectable(selected, active, Role.Tab) { emit("onChange", JsonPrimitive(item.string("value"))) }
                        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(item.string("label"), style = style.textStyle(MaterialTheme.typography.bodyMedium),
                            color = if ("color" in style.props) style.color else if (!active) colors.onSurface.copy(alpha = .38f) else if (selected) colors.onSecondaryContainer else style.color)
                    }
                } else Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    items.forEachIndexed { i, item ->
                        if (i > 0 && node.type == "breadcrumb") Text(" / ")
                        TextButton({ emit("onChange", JsonPrimitive(item.string("value"))) }, enabled = !item.flag("disabled")) { label((if (node.type == "steps") "${if (item.string("value") == p.string("value")) "●" else "○"} ${i + 1}. " else "") + item.string("label")) }
                    }
                }
            }
        }
        "pagination" -> PluginPagination(p, modifier) { page, size -> emit("onChange", buildJsonObject { put("page", page); put("pageSize", size) }) }
        "table" -> PluginTable(node, modifier, style, viewport, viewState, emit, child)
        "tree" -> {
            val state = p.getValue("state").jsonObject
            fun update(field: String, list: List<String>) = emit("onChange", JsonObject(state + (field to values(list))))
            LazyColumn(modifier.heightIn(max = viewport), state = viewState.lists.getOrPut(node.text("key")) { LazyListState() }) {
                itemsIndexed(node.children, key = { _, item -> item.text("key") }) { _, item ->
                    val q = item.properties; val id = q.string("itemKey"); val active = q.flag("enabled", true)
                    Row(Modifier.padding(start = (q.number("depth") * 20).dp), verticalAlignment = Alignment.CenterVertically) {
                        if (q.flag("hasChildren")) IconButton({
                            val expand = id !in state.selected("expandedKeys")
                            update("expandedKeys", toggle(state.selected("expandedKeys"), id))
                            if (expand && q.flag("needsLoad")) emit("onLoadChildren", JsonPrimitive(id))
                        }, enabled = active, modifier = Modifier.size(48.dp)) {
                            Icon(if (id in state.selected("expandedKeys")) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                                q.string("label"), Modifier.size(20.dp))
                        }
                        else Spacer(Modifier.width(48.dp))
                        if (p.flag("checkable")) Checkbox(id in state.selected("checkedKeys"), { update("checkedKeys", toggle(state.selected("checkedKeys"), id)) }, enabled = active)
                        Text(q.string("label"), Modifier.selectable(id in state.selected("selectedKeys"), active, Role.Button) { update("selectedKeys", listOf(id)) }.padding(12.dp), color = if (id in state.selected("selectedKeys")) colors.primary else style.color)
                    }
                }
            }
        }
        "tooltip" -> PluginTooltip(p.string("text"), modifier, interaction) { content() }
        "popover", "popconfirm" -> {
            val anchor = rememberPluginOverlayAnchor()
            Box(modifier.then(anchor.modifier)) { child(node.children.first()) }
            PluginOverlay(p.flag("open"), PluginOverlayKind.Anchored, anchor, onDismiss = { event("onClose") }) {
                Surface(Modifier.widthIn(max = 400.dp), shadowElevation = 6.dp, shape = style.shape,
                    color = if ("backgroundColor" in style.props) style.background else colors.surfaceContainerHigh) {
                    Column(Modifier.heightIn(max = viewport * .7f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (node.type == "popover") child(node.children[1]) else {
                            label(p.string("text"))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton({ event("onClose") }) { Text(AppStrings.ui_cancel) }; TextButton({ event("onConfirm") }) { Text(AppStrings.ui_confirm) } }
                        }
                    }
                }
            }
        }
        "modal" -> PluginOverlay(p.flag("open"), dismissOnBackdrop = p.flag("dismissOnBackdrop", true), onDismiss = { event("onClose") }) {
            Surface(Modifier.widthIn(max = 560.dp), shape = style.shape(MaterialTheme.shapes.medium),
                color = if ("backgroundColor" in style.props) style.background else colors.surfaceContainerHigh) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(p.string("title"), style = style.textStyle(MaterialTheme.typography.titleMedium))
                    Column(modifier.weight(1f, fill = false).heightIn(max = viewport * .7f), verticalArrangement = Arrangement.spacedBy(gap(12.dp))) { content() }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton({ event("onClose") }) { Text(AppStrings.ui_close) } }
                }
            }
        }
        "drawer" -> PluginOverlay(p.flag("open"), PluginOverlayKind.Drawer,
            dismissOnBackdrop = p.flag("dismissOnBackdrop", true), onDismiss = { event("onClose") }) {
            Surface(Modifier.widthIn(max = 480.dp).fillMaxWidth().fillMaxHeight(), shape = style.shape(RectangleShape),
                color = if ("backgroundColor" in style.props) style.background else colors.surfaceContainerHigh) {
                Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.string("title"), Modifier.weight(1f), style = style.textStyle(MaterialTheme.typography.titleMedium))
                        IconButton({ event("onClose") }) { PluginIcon("close", contentDescription = AppStrings.ui_close) }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap(12.dp))) { content() }
                }
            }
        }
    }
}

@Composable
private fun Modifier.pickerActions(enabled: Boolean, activate: () -> Unit): Modifier {
    val currentActivate by rememberUpdatedState(activate)
    return pointerInput(enabled) {
        if (enabled) awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (waitForUpOrCancellation(pass = PointerEventPass.Initial) != null) currentActivate()
        }
    }.onPreviewKeyEvent {
        if (enabled && (it.key == Key.Enter || it.key == Key.NumPadEnter || it.key == Key.Spacebar)) {
            if (it.type == KeyEventType.KeyUp) currentActivate()
            true
        } else false
    }.semantics {
        if (enabled) onClick { currentActivate(); true }
    }
}

@Composable
private fun PluginTooltipIconButton(icon: ImageVector, description: String, enabled: Boolean = true, tint: Color = LocalContentColor.current, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    PluginTooltip(description, interaction = interaction) {
        IconButton(onClick, enabled = enabled, modifier = Modifier.size(48.dp),
            colors = IconButtonDefaults.iconButtonColors(contentColor = tint), interactionSource = interaction) {
            Icon(icon, description, Modifier.size(20.dp))
        }
    }
}

@Composable
private fun PluginMenuOverlay(visible: Boolean, anchor: PluginOverlayAnchor, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    PluginOverlay(visible, PluginOverlayKind.Menu, anchor, onDismiss = onDismiss) {
        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 3.dp, shadowElevation = 4.dp) {
            Column(Modifier.widthIn(min = 112.dp, max = 320.dp).heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()).padding(vertical = 4.dp), content = content)
        }
    }
}

@Composable
private fun PluginPagination(p: JsonObject, modifier: Modifier = Modifier, change: (Long, Long) -> Unit) {
    val page = p["page"]?.jsonPrimitive?.long ?: 1L; val size = p["pageSize"]?.jsonPrimitive?.long ?: 10L; val total = p["total"]?.jsonPrimitive?.long ?: 0L
    val last = ((total + size - 1) / size).coerceAtLeast(1)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        PluginTooltipIconButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, AppStrings.ui_previous_page, page > 1) { change(page - 1, size) }
        Text("$page / $last ($total)", style = MaterialTheme.typography.bodySmall)
        PluginTooltipIconButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, AppStrings.ui_next_page, page < last) { change(page + 1, size) }
        var open by remember { mutableStateOf(false) }
        val anchor = rememberPluginOverlayAnchor()
        Box { TextButton({ open = true }, modifier = anchor.modifier, contentPadding = PaddingValues(horizontal = 8.dp), shape = MaterialTheme.shapes.small) {
            Text("$size / ${AppStrings.ui_page}")
            Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp))
        }; PluginMenuOverlay(open, anchor, { open = false }) {
            listOf(10L, 20L, 50L, 100L).forEach { n -> DropdownMenuItem(text = { Text("$n") }, trailingIcon = {
                if (n == size) Icon(Icons.Default.Check, null, Modifier.size(20.dp))
            }, onClick = { change(1, n); open = false }) }
        } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginTable(node: PluginUiNode, modifier: Modifier, style: PluginStyle, viewport: Dp, viewState: PluginViewState,
    emit: (String, JsonElement) -> Unit, child: @Composable (PluginUiNode) -> Unit) {
    val p = node.properties; val state = p.getValue("state").jsonObject
    val columns = p.getValue("columns").jsonArray.map { it.jsonObject }
    val scroll = viewState.scrolls.getOrPut(node.text("key")) { androidx.compose.foundation.ScrollState(0) }
    fun update(name: String, value: JsonElement) = emit("onChange", JsonObject(state + (name to value)))
    val colors = MaterialTheme.colorScheme
    @Composable fun cells(row: PluginUiNode?, header: Boolean) {
        @Composable fun selection() {
            if (p.flag("selectable")) Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                val keys = node.children.map { it.text("rowKey") }; val selected = state.selected("selectedKeys")
                Checkbox(if (header) keys.isNotEmpty() && keys.all { it in selected } else row!!.text("rowKey") in selected,
                    { checked -> update("selectedKeys", values(if (header) { if (checked) (selected + keys).distinct() else selected - keys.toSet() } else toggle(selected, row!!.text("rowKey")))) })
            }
        }
        @Composable fun cell(i: Int) {
            val column = columns[i]
            Box(Modifier.width(column.number("width", 160f).dp).padding(horizontal = 8.dp, vertical = if (header) 0.dp else 8.dp)) {
                if (!header) child(row!!.children[i]) else Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    val current = state["sort"] as? JsonObject
                    val activeSort = current?.string("key") == column.string("key")
                    fun sort() {
                        val current = state["sort"] as? JsonObject
                        update("sort", buildJsonObject { put("key", column.string("key")); put("direction", if (current?.string("key") == column.string("key") && current.string("direction") == "asc") "desc" else "asc") })
                    }
                    val sortInteraction = remember { MutableInteractionSource() }
                    if (column.flag("sortable")) PluginTooltip(AppStrings.ui_sort, Modifier.weight(1f), sortInteraction) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(interactionSource = sortInteraction,
                            indication = LocalIndication.current, role = Role.Button, onClick = ::sort),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(column.string("title"), Modifier.weight(1f), style = style.textStyle(MaterialTheme.typography.labelLarge),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, color = if ("color" in style.props) style.color else if (activeSort) colors.primary else colors.onSurface)
                            Icon(if (!activeSort) Icons.Default.UnfoldMore else if (current.string("direction") == "asc") Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                null, Modifier.size(18.dp), tint = if (activeSort) colors.primary else colors.onSurfaceVariant)
                        }
                    } else Text(column.string("title"), Modifier.weight(1f), style = style.textStyle(MaterialTheme.typography.labelLarge),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = if ("color" in style.props) style.color else colors.onSurface)
                    val filters = column["filters"] as? JsonArray
                    if (!filters.isNullOrEmpty()) {
                        var open by remember { mutableStateOf(false) }
                        val anchor = rememberPluginOverlayAnchor()
                        val selectedFilters = state.getValue("filters").jsonObject.selected(column.string("key"))
                        Box(anchor.modifier) { PluginTooltipIconButton(Icons.Default.FilterList, "${AppStrings.ui_search_filter}: ${column.string("title")}",
                            tint = if (selectedFilters.isNotEmpty()) colors.primary else colors.onSurfaceVariant) { open = true }
                            PluginMenuOverlay(open, anchor, { open = false }) {
                                filters.forEach { value -> val option = value.jsonObject
                                    val map = state.getValue("filters").jsonObject; val selected = map.selected(column.string("key"))
                                    DropdownMenuItem(text = { Text(option.string("label")) }, leadingIcon = {
                                        Box(Modifier.size(20.dp)) { if (option.string("value") in selected) Icon(Icons.Default.Check, null, tint = colors.primary) }
                                    }, enabled = !option.flag("disabled"), onClick = {
                                        emit("onChange", JsonObject(state + mapOf("page" to JsonPrimitive(1), "filters" to JsonObject(map + (column.string("key") to values(toggle(selected, option.string("value"))))))))
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().background(if (header) colors.surfaceContainerLow else colors.surface)) {
            val pinned = columns.filter { it.string("fixed").isNotEmpty() }.sumOf { it.number("width", 160f).toDouble() }.dp + if (p.flag("selectable")) 48.dp else 0.dp
            if (maxWidth < pinned + 48.dp) Row(Modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
                selection(); columns.indices.forEach { cell(it) }
            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                selection()
                columns.indices.filter { columns[it].string("fixed") == "left" }.forEach { cell(it) }
                // ponytail: middle columns scroll as one row; add horizontal column virtualization if the 100-column cap becomes costly.
                Box(Modifier.weight(1f).horizontalScroll(scroll)) { Row { columns.indices.filter { columns[it].string("fixed").isEmpty() }.forEach { cell(it) } } }
                columns.indices.filter { columns[it].string("fixed") == "right" }.forEach { cell(it) }
            }
        }
    }
    Column(modifier.heightIn(max = viewport)) {
        cells(null, true)
        if (p.flag("loading")) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (node.children.isEmpty()) Text(AppStrings.ui_data_not_found, Modifier.padding(24.dp), style = MaterialTheme.typography.bodyMedium)
        LazyColumn(Modifier.weight(1f, fill = false), state = viewState.lists.getOrPut(node.text("key")) { LazyListState() }) {
            itemsIndexed(node.children, key = { _, row -> row.text("key") }) { _, row -> cells(row, false); HorizontalDivider() }
        }
        PluginPagination(JsonObject(state + ("total" to p.getValue("total")))) { page, size -> emit("onChange", JsonObject(state + mapOf("page" to JsonPrimitive(page), "pageSize" to JsonPrimitive(size)))) }
    }
}
