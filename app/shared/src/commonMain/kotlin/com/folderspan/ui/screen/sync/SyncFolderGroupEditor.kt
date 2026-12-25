package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.sync.rules.*
import com.folderspan.ui.state.main.SyncEndpoint
import com.folderspan.ui.state.main.SyncEndpointType
import strings.AppStrings

internal fun groupLabel(index: Int) = AppStrings.sync_groups_label.format(arg0 = (index + 1).toString())

internal fun <T> List<T>.replacing(index: Int, item: T) = toMutableList().apply {
    if (index == size) add(item) else set(index, item)
}

internal data class FolderPick(val group: Int, val source: Boolean, val index: Int) {
    fun applyTo(groups: List<SyncFolderGroup<RuleLocation>>, location: RuleLocation): List<SyncFolderGroup<RuleLocation>> {
        val current = groups[group]
        val changed = when {
            !source -> current.copy(targets = current.targets.replacing(index, location))
            index == current.sources.size -> current.addSource(location)
            else -> current.copy(sources = current.sources.replacing(index, current.sources[index].copy(location = location)))
        }
        return groups.replacing(group, changed)
    }
}

@Composable
internal fun OutputFolderField(
    value: String, required: Boolean, tag: String, enabled: Boolean = true, example: String = "",
    onChange: (String) -> Unit,
) {
    val auto = value == SOURCE_FOLDER_NAME
    var focused by remember(tag) { mutableStateOf(false) }
    val folderName = example.ifBlank { AppStrings.sync_groups_display_name }
    val valid = validSyncSubdirectory(value, required)
    OutlinedTextField(
        value = if (auto) (if (focused) "" else folderName) else value,
        onValueChange = { onChange(if (it.isEmpty() && required) SOURCE_FOLDER_NAME else it) },
        modifier = Modifier.fillMaxWidth().testTag(tag).onFocusChanged { focused = it.isFocused },
        label = { Text(AppStrings.sync_groups_subfolder) },
        placeholder = { Text(if (auto) folderName else AppStrings.sync_groups_example) },
        supportingText = when {
            !valid -> ({ Text(AppStrings.sync_groups_invalid_folder) })
            auto -> ({ Text(AppStrings.sync_groups_default) })
            else -> null
        },
        trailingIcon = if ((!auto || !required) && value.isNotEmpty()) ({
            IconButton(onClick = { onChange(if (required) SOURCE_FOLDER_NAME else "") }, enabled = enabled) {
                Icon(Icons.Default.Refresh, if (required) AppStrings.sync_groups_auto else AppStrings.ui_clear)
            }
        }) else null,
        singleLine = true, enabled = enabled, isError = !valid,
    )
}

@Composable
internal fun GroupHeader(index: Int, onRemove: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RuleHeading(groupLabel(index), Modifier.weight(1f))
        if (onRemove != null) TextButton(onRemove, Modifier.testTag("sync-group-remove-$index")) {
            Text(AppStrings.sync_groups_remove)
        }
    }
}

@Composable
internal fun OutputPaths(
    sourceIndex: Int,
    source: RuleLocation?,
    targets: List<RuleLocation?>,
    endpoints: List<SyncEndpoint>,
    creating: Set<Int> = emptySet(),
    offset: Int = 0,
) {
    fun path(location: RuleLocation?): String = when {
        location == null -> AppStrings.sync_rule_ui_pending
        location.type == SyncEndpointType.Local -> location.path
        else -> location.display(endpoints).replace("\n", " · ")
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(AppStrings.ui_source + " " + (sourceIndex + 1) + " · " + path(source), style = MaterialTheme.typography.titleSmall)
        targets.forEachIndexed { i, target ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(AppStrings.ui_target + " " + (i + 1) + " · " + path(target), style = MaterialTheme.typography.bodyMedium)
                    if (offset + i in creating) Text(AppStrings.sync_rule_ui_creating,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
        }
    }
}

@Composable
internal fun SyncFolderGroupEditor(
    groups: List<SyncFolderGroup<RuleLocation>>,
    endpoints: List<SyncEndpoint>,
    onChange: (List<SyncFolderGroup<RuleLocation>>) -> Unit,
    onPick: (FolderPick) -> Unit,
) {
    val count = groups.sumOf { it.sources.size * it.targets.size }
    val reserved = groups.sumOf { maxOf(1, it.sources.size) * maxOf(1, it.targets.size) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RuleHeading(AppStrings.sync_groups_total.format(arg0 = groups.size.toString(), arg1 = count.toString()))
        Text(AppStrings.sync_groups_hint, style = MaterialTheme.typography.bodyMedium)
        groups.forEachIndexed { g, group ->
            fun update(value: SyncFolderGroup<RuleLocation>) = onChange(groups.replacing(g, value))
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GroupHeader(g, if (groups.size == 1) null else ({ onChange(groups.filterIndexed { i, _ -> i != g }) }))
                    val sources = @Composable {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            group.sources.forEachIndexed { i, item ->
                                val pick = FolderPick(g, true, i)
                                LocationLine(item.location, endpoints, pick, { onPick(pick) },
                                    { onChange(pick.applyTo(groups, it)) },
                                    { update(group.copy(sources = group.sources.filterIndexed { j, _ -> i != j })) })
                                OutputFolderField(item.subdirectory, group.sources.size > 1, "sync-output-$g-$i",
                                    example = runCatching { item.outputFolder() }.getOrDefault("")) { value ->
                                    update(group.copy(sources = group.sources.replacing(i, item.copy(subdirectory = value))))
                                }
                            }
                            OutlinedButton({ onPick(FolderPick(g, true, group.sources.size)) },
                                Modifier.testTag("sync-source-add-$g"), enabled = group.sources.isEmpty() || reserved + maxOf(1, group.targets.size) <= MAX_SYNC_PAIRS) {
                                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(AppStrings.sync_groups_add_source)
                            }
                        }
                    }
                    val targets = @Composable {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            group.targets.forEachIndexed { i, target ->
                                val pick = FolderPick(g, false, i)
                                LocationLine(target, endpoints, pick, { onPick(pick) },
                                    { onChange(pick.applyTo(groups, it)) },
                                    { update(group.copy(targets = group.targets.filterIndexed { j, _ -> i != j })) })
                            }
                            OutlinedButton({ onPick(FolderPick(g, false, group.targets.size)) },
                                Modifier.testTag("sync-target-add-$g"), enabled = group.targets.isEmpty() || reserved + maxOf(1, group.sources.size) <= MAX_SYNC_PAIRS) {
                                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(AppStrings.sync_groups_add_target)
                            }
                            if (group.targets.isNotEmpty() && group.sources.isNotEmpty()) {
                                HorizontalDivider()
                                RuleHeading(AppStrings.sync_groups_preview)
                                group.sources.forEachIndexed { i, item ->
                                    val folder = runCatching { item.outputFolder() }.getOrNull()
                                    if (folder != null && validSyncSubdirectory(item.subdirectory, group.sources.size > 1)) {
                                        val outputs = group.targets.map { target ->
                                            val separator = if ('\\' in target.path) "\\" else "/"
                                            if (folder.isEmpty()) target else target.copy(path = target.path.trimEnd('/', '\\') +
                                                separator + folder.replace("/", separator))
                                        }
                                        OutputPaths(i, item.location, outputs, endpoints)
                                    } else RuleNote(AppStrings.sync_groups_invalid_folder, warning = true)
                                }
                            }
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        if (maxWidth >= 680.dp) {
                            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                Box(Modifier.weight(1f)) { sources() }
                                Box(Modifier.weight(1f)) { targets() }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                sources()
                                HorizontalDivider()
                                targets()
                            }
                        }
                    }
                }
            }
        }
        FilledTonalButton({ onChange(groups + SyncFolderGroup(emptyList(), emptyList())) },
            Modifier.testTag("sync-group-add"), enabled = reserved < MAX_SYNC_PAIRS) {
            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(AppStrings.sync_groups_add)
        }
        Text(AppStrings.sync_groups_settings, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LocationLine(
    value: RuleLocation, endpoints: List<SyncEndpoint>, pick: FolderPick,
    onChoose: () -> Unit, onChange: (RuleLocation) -> Unit, onRemove: () -> Unit,
) {
    val title = (if (pick.source) AppStrings.ui_source else AppStrings.ui_target) + " " + (pick.index + 1)
    val endpoint = endpoints.firstOrNull { it.type == value.type && it.ref == value.ref }
    val local = value.type == SyncEndpointType.Local
    val label = listOfNotNull(title, value.folderName().ifBlank { null },
        if (local) null else endpoint?.label ?: AppStrings.sync_rule_ui_offline).joinToString(" · ")
    val role = if (pick.source) "source" else "target"
    val tag = "sync-$role-${pick.group}-${pick.index}"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = value.path, onValueChange = { onChange(value.copy(path = it, storageReference = null)) },
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            modifier = Modifier.weight(1f).testTag(tag),
            trailingIcon = { IconButton(onChoose, Modifier.testTag("$tag-pick")) { Icon(Icons.Default.FolderOpen, label) } },
            readOnly = !local, singleLine = true,
        )
        IconButton(onRemove, Modifier.testTag("$tag-remove")) {
            Icon(Icons.Default.Close, (if (pick.source) AppStrings.sync_groups_remove_source else AppStrings.sync_groups_remove_target) +
                " " + (pick.index + 1))
        }
    }
}
