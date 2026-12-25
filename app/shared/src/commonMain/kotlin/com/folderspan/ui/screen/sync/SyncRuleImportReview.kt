package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.folderspan.sync.rules.*
import com.folderspan.ui.state.main.*
import strings.AppStrings

internal fun RuleImportPreview.canCreate(rule: SyncRule): Boolean =
    source != null && missing.isEmpty() && error == null && null !in targets &&
        targets.size == rule.folderGroups.sumOf { it.targets.size * it.sources.size } &&
        (rule.groups.isEmpty() || rows.size == rule.groups.sumOf { it.sources.size } && rows.all { it.source != null })

@Composable
internal fun RuleImportReview(
    rule: SyncRule,
    origin: String,
    endpoints: List<SyncEndpoint>,
    preview: RuleImportPreview?,
    selected: RuleSelections,
    paths: RuleImportPaths,
    onSuffixChange: (Int, String) -> Unit,
    automatic: Boolean,
    saving: Boolean,
    error: String?,
    onChoose: (String) -> Unit,
    onRemember: (String, Boolean) -> Unit,
    onAutomaticChange: (Boolean) -> Unit,
    onCheck: () -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val issue = error ?: preview?.error
    val ready = paths.valid && preview?.canCreate(rule) == true
    val checking = paths.valid && preview == null && issue == null
    Column(modifier.fillMaxSize()) {
        RuleForm(
            modifier = Modifier.weight(1f),
            editor = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(rule.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    if (rule.description.isNotBlank()) Text(rule.description)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Info, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(origin, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                RuleRisk(rule)
                if (preview?.duplicate == true) RuleNote(AppStrings.sync_rule_ui_duplicate)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RuleHeading(AppStrings.sync_rule_ui_locations)
                    Text(AppStrings.sync_rule_ui_suffix_hint, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                RuleLocations(rule, preview, selected, paths, onSuffixChange, endpoints, saving, onChoose, onRemember)
                if (issue != null) RuleNote(issue, warning = true)
            },
            review = {
                if (rule.groups.isNotEmpty()) {
                    RuleHeading(AppStrings.sync_groups_preview)
                    Text(AppStrings.sync_groups_total.format(arg0 = rule.groups.size.toString(),
                        arg1 = rule.groups.sumOf { it.sources.size * it.targets.size }.toString()),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(AppStrings.sync_groups_hint, style = MaterialTheme.typography.bodyMedium)
                    var targetNumber = 0
                    preview?.rows?.forEach { row ->
                        if (row.index == 0) RuleHeading(groupLabel(row.group))
                        OutputPaths(row.index, row.source, row.targets, endpoints, preview.creating, targetNumber)
                        targetNumber += row.targets.size
                    }
                }
                RulePolicy(rule, showRisk = false)
                if (rule.scheduleType != SyncScheduleType.Manual || rule.triggerOnNetworkAvailable || rule.triggerOnDeviceConnect) {
                    RuleToggle(AppStrings.sync_rule_ui_automatic, automatic, onAutomaticChange, enabled = !saving)
                }
            },
        )
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val status = when {
                issue != null || !paths.valid -> AppStrings.sync_rule_ui_unresolved
                checking -> AppStrings.sync_rule_ui_checking
                ready -> AppStrings.sync_rule_ui_ready
                else -> AppStrings.sync_rule_ui_pending
            }
            Row(
                Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (saving || checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else if (issue == null && ready) Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.tertiary)
                Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (issue != null || preview?.missing?.isNotEmpty() == true) {
                IconButton(onClick = onCheck, enabled = !saving) {
                    Icon(Icons.Default.Refresh, AppStrings.sync_rule_ui_check)
                }
            }
            Button(onCreate, enabled = ready && !saving, modifier = Modifier.testTag("sync-rule-confirm-import")) {
                Text(AppStrings.sync_rule_ui_create)
            }
        }
    }
}

@Composable
private fun RuleLocations(
    rule: SyncRule,
    preview: RuleImportPreview?,
    selected: RuleSelections,
    paths: RuleImportPaths,
    onSuffixChange: (Int, String) -> Unit,
    endpoints: List<SyncEndpoint>,
    saving: Boolean,
    onChoose: (String) -> Unit,
    onRemember: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val expressions = paths.expressions
    val grouped = rule.groups.isNotEmpty()
    fun role(index: Int): String {
        val group = paths.groups.first { index in it.sources || index in it.targets }
        if (index in group.sources) return if (group.sources.count() == 1) AppStrings.ui_source
            else AppStrings.ui_source + " " + (index - group.sources.first + 1)
        return if (group.targets.count() == 1) AppStrings.ui_target else AppStrings.ui_target + " " + (index - group.targets.first + 1)
    }
    // Keep unrelated rows still while typing. Only a fresh preview can enable creation.
    val locations = expressions.mapIndexed { index, expression ->
        val dependsOnSource = "\$sourceName" in expression || rule.variables.any { it.name == expression.substringBefore('/').drop(1) }
        val source = expressions.first().takeIf { dependsOnSource }
        var previous by remember(rule, selected.choices, expression, source) { mutableStateOf<RuleLocation?>(null) }
        val groupIndex = paths.groups.indexOfFirst { index in it.sources || index in it.targets }
        val group = paths.groups[groupIndex]
        val current = when {
            !grouped -> if (index == 0) preview?.source else preview?.targets?.getOrNull(index - 1)
            index in group.sources -> preview?.rows?.firstOrNull { it.group == groupIndex && it.index == index - group.sources.first }?.source
            else -> preview?.rows?.firstOrNull { it.group == groupIndex }?.bases?.getOrNull(index - group.targets.first)
        }
        if (preview != null) SideEffect { previous = current }
        if (preview == null) previous else current
    }
    val names = rule.locationNames(preview?.missing.orEmpty() + selected.choices.keys)
    val ordered = if (grouped) expressions.map { it.substringBefore('/').drop(1) } +
        (names - SyncRuleVariables.roots(expressions)) else names
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column {
            ordered.forEachIndexed { i, name ->
                key(i, name) {
                    val uses = if (grouped && i in expressions.indices) listOf(i) else expressions.indices.filter { expressions[it].substringBefore('/').drop(1) == name }
                    val choice = selected.choices[name]
                    val description = rule.variables.firstOrNull { it.name == name }?.description.orEmpty()
                    val unresolved = choice == null &&
                        (name in preview?.missing.orEmpty() || uses.any { locations.getOrNull(it) == null })
                    if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    if (grouped) paths.groups.indexOfFirst { it.sources.first == i }.takeIf { it >= 0 }?.let {
                        RuleHeading(groupLabel(it), Modifier.padding(start = 16.dp, top = 16.dp))
                    }
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                when {
                                    uses.isEmpty() -> Icons.Default.Link
                                    paths.isSource(uses.first()) -> Icons.Default.FolderOpen
                                    else -> Icons.Default.Folder
                                }, null, tint = MaterialTheme.colorScheme.primary,
                            )
                            Column(Modifier.weight(1f)) {
                                val role = uses.firstOrNull()?.let(::role) ?: AppStrings.sync_rule_ui_additional
                                Text(role, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                RuleHeading(rule.locationLabel(name))
                            }
                            val button = Modifier.testTag("rule-location-$name")
                            if (unresolved) {
                                FilledTonalButton({ onChoose(name) }, button, enabled = !saving) {
                                    Text(AppStrings.sync_rule_ui_choose)
                                }
                            } else {
                                TextButton({ onChoose(name) }, button, enabled = !saving) {
                                    Text(AppStrings.sync_rule_ui_change)
                                }
                            }
                        }
                        if (description.isNotBlank()) Text(description, style = MaterialTheme.typography.bodyMedium)
                        uses.forEachIndexed { position, index ->
                            if (position > 0) RuleHeading(role(index))
                            RuleSubdirectory(
                                index, paths, saving,
                                onChange = { onSuffixChange(index, it) },
                            )
                            val folderKey = paths.folderKey(index)
                            paths.outputFolders[folderKey]?.let { value ->
                                val multiple = paths.groups.first { index in it.sources }.sources.count() > 1
                                val example = locations.getOrNull(index)?.let { source ->
                                    runCatching { SyncFolderSource(source, value).outputFolder() }.getOrNull()
                                }
                                OutputFolderField(value, multiple, "rule-output-$index", enabled = !saving,
                                    example = example.orEmpty()) { onSuffixChange(folderKey, it) }
                            }
                            val resolved = locations.getOrNull(index)
                            if (resolved != null) {
                                SelectionContainer { Text(resolved.display(endpoints), style = MaterialTheme.typography.bodyMedium) }
                            } else if (choice != null && preview != null && name in preview.missing) {
                                Text(AppStrings.sync_rule_ui_path_unavailable, style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error)
                            }
                            if (!grouped && index - 1 in preview?.creating.orEmpty()) {
                                Text(AppStrings.sync_rule_ui_creating, style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.tertiary)
                            }
                        }
                        if (choice != null) {
                            if (uses.none { locations.getOrNull(it) != null }) {
                                SelectionContainer { Text(choice.display(endpoints), style = MaterialTheme.typography.bodyMedium) }
                            }
                            RuleToggle(AppStrings.sync_rule_ui_remember, name in selected.remembered,
                                { onRemember(name, it) }, Modifier.testTag("rule-remember-$name"), enabled = !saving)
                            if (name in selected.remembered && uses.any { locations.getOrNull(it)?.let { location -> location.path != choice.path } == true }) {
                                RuleFact(AppStrings.sync_rule_ui_remember_base, choice.path)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleSubdirectory(
    index: Int,
    paths: RuleImportPaths,
    saving: Boolean,
    onChange: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    val value = paths.expressions[index].substringAfter('/', "")
    val original = paths.originalSuffix(index)
    val problem = when (index) {
        in paths.invalid -> AppStrings.sync_rule_ui_suffix_invalid
        in paths.duplicates -> AppStrings.ui_storage_duplicate_target
        else -> null
    }
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().testTag("rule-suffix-$index"),
            enabled = !saving,
            label = {
                Text(if (paths.outputFolders.isEmpty()) AppStrings.sync_rule_ui_suffix else
                    (if (paths.isSource(index)) AppStrings.ui_source else AppStrings.ui_target) + " · " + AppStrings.sync_rule_ui_suffix)
            },
            placeholder = { Text(AppStrings.sync_rule_ui_suffix_empty) },
            trailingIcon = if (value.isEmpty()) null else ({
                IconButton({ onChange("") }, Modifier.testTag("rule-suffix-clear-$index"), enabled = !saving) {
                    Icon(Icons.Default.Clear, AppStrings.sync_rule_ui_suffix_clear)
                }
            }),
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            maxLines = 3,
        )
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                TextButton({ expanded = true }, Modifier.testTag("rule-suffix-append-$index"), enabled = !saving) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(AppStrings.sync_rule_ui_suffix_append)
                    Icon(Icons.Default.ArrowDropDown, null)
                }
                DropdownMenu(expanded && !saving, onDismissRequest = { expanded = false }) {
                    RuleImportPaths.fragments(if (paths.isSource(index)) 0 else 1).forEach { name ->
                        DropdownMenuItem(
                            text = { Text(ruleVariableLabel(name) + "  $" + name) },
                            modifier = Modifier.testTag("rule-suffix-variable-$name"),
                            onClick = {
                                expanded = false
                                val prefix = if (value.isEmpty() || value.endsWith('/')) value else "$value/"
                                onChange(prefix + "$" + name)
                            },
                        )
                    }
                }
            }
            if (value != original) {
                TextButton({ onChange(original) }, Modifier.testTag("rule-suffix-reset-$index"), enabled = !saving) {
                    Text(AppStrings.sync_rule_ui_suffix_reset)
                }
            }
        }
    }
}
