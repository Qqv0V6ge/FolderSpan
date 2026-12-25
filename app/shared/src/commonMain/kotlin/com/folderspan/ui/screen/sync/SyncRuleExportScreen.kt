package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.Local
import com.folderspan.sync.rules.*
import com.folderspan.ui.components.dialog.SyncPathSelectorDialog
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.state.main.SyncState
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

data class SyncRuleExportScreen(val taskId: Long) : AppScreenRoute {
    override val requiresSoftwareConsent: Boolean get() = true

    @Composable
    override fun Content() {
        RuleScreen(AppStrings.sync_rule_ui_export) {
            val sync = koinInject<SyncState>()
            val protected = sync.getTask(taskId)?.takeIf { sync.isTaskOwnedByCurrentDevice(it) }?.protectedRuleSource
            val original = protectedRuleExport
            if (protected != null && original != null) {
                original(protected)
                return@RuleScreen
            }
            var attempt by remember { mutableStateOf(0) }
            var state by remember { mutableStateOf<PageViewState>(PageViewState.Loading) }
            var rule by remember { mutableStateOf<SyncRule?>(null) }
            var platform by remember { mutableStateOf("") }
            LaunchedEffect(taskId, attempt) {
                state = PageViewState.Loading
                val task = sync.getTask(taskId)
                if (task == null || !sync.isTaskOwnedByCurrentDevice(task)) {
                    state = PageViewState.Error(PageErrorState(PageErrorType.General, AppStrings.sync_rule_ui_missing))
                    return@LaunchedEffect
                }
                try {
                    val env = syncRuleEnvironment()
                    val members = sync.folderTasks(task)
                    val extracted = SyncRuleExtraction.extract(task, env.directories, ruleMappings(), env.deviceName, members)
                    members.distinctBy { it.folderSource() }.forEach { sync.requireRuleSourceDirectory(it) }
                    platform = env.os
                    rule = extracted
                    state = PageViewState.Content
                } catch (e: Exception) {
                    state = PageViewState.Error(PageErrorState(PageErrorType.General, e.ruleError(AppStrings.sync_rule_ui_selection)))
                }
            }
            PageStateLayout(state, onRetry = { attempt++ }) {
                rule?.let { initial -> RuleAuthor(initial, platform) }
            }
        }
    }
}

private val rulePlatforms = mapOf(
    "android" to "Android", "ios" to "iOS", "windows" to "Windows", "macos" to "macOS", "linux" to "Linux",
)

internal fun SyncRule.withVariable(index: Int, variable: SyncRuleVariable): SyncRule {
    if (index == variables.size) return copy(variables = variables + variable)
    val old = "$" + variables[index].name
    fun replace(path: String): String = if (path.substringBefore('/') == old) {
        "$" + variable.name + path.removePrefix(old)
    } else path
    return copy(
        source = replace(source),
        targets = targets.map(::replace),
        groups = groups.map { group -> group.copy(
            sources = group.sources.map { it.copy(location = replace(it.location)) },
            targets = group.targets.map(::replace),
        ) },
        variables = variables.mapIndexed { i, item ->
            if (i == index) variable else item.copy(
                defaultPath = item.defaultPath?.let(::replace),
                overrides = item.overrides.mapValues { replace(it.value) },
            )
        },
    )
}

internal fun SyncRule.platformPath(path: String, platform: String): String {
    var result = path
    val visited = mutableSetOf<String>()
    while (true) {
        val root = result.substringBefore('/')
        if (!visited.add(root)) return path
        val variable = variables.firstOrNull { "$" + it.name == root } ?: return result
        val replacement = variable.overrides[platform] ?: variable.defaultPath
            ?: variable.purpose.takeIf { it.isNotBlank() }?.let { "$" + it }
            ?: return result
        result = replacement + result.removePrefix(root)
    }
}

@Composable
internal fun RuleFolderSummary(rule: SyncRule, platform: String? = null) {
    fun display(expression: String): String {
        if (platform == null) return expression
        val path = rule.platformPath(expression, platform)
        val root = path.substringBefore('/').removePrefix("$")
        val needsChoice = root in SyncRuleVariables.locations || rule.variables.any {
            it.name == root || it.connection && it.name == expression.substringBefore('/').removePrefix("$")
        }
        return if (needsChoice) path + "\n" + AppStrings.sync_rule_ui_location_needed else path
    }
    rule.folderGroups.forEachIndexed { g, group ->
        if (rule.groups.isNotEmpty()) RuleHeading(groupLabel(g))
        group.sources.forEachIndexed { i, source ->
            RuleDetail(if (group.sources.size == 1) AppStrings.ui_source else AppStrings.ui_source + " " + (i + 1),
                display(source.location))
            if (source.subdirectory.isNotEmpty()) {
                RuleDetail(AppStrings.sync_groups_subfolder,
                    if (source.subdirectory == SOURCE_FOLDER_NAME) AppStrings.sync_groups_display_name else source.subdirectory)
            }
        }
        group.targets.forEachIndexed { i, path -> RuleDetail(AppStrings.ui_target + " " + (i + 1), display(path)) }
    }
}

@Composable
internal fun RulePathEditor(rule: SyncRule, options: Set<String>, onChange: (SyncRule) -> Unit) {
    val groups = rule.folderGroups
    val pairs = groups.sumOf { it.sources.size * it.targets.size }
    if (rule.groups.isNotEmpty()) Text(AppStrings.sync_groups_hint, style = MaterialTheme.typography.bodyMedium)
    groups.forEachIndexed { g, group ->
        fun update(value: SyncFolderGroup<String>) {
            if (rule.groups.isEmpty() && value.sources.size == 1 && value.targets.size == rule.targets.size) {
                onChange(rule.copy(source = value.sources.single().location, targets = value.targets))
            } else onChange(rule.withGroups(groups.replacing(g, value)))
        }
        if (rule.groups.isNotEmpty()) {
            GroupHeader(g, if (groups.size == 1) null else ({ onChange(rule.withGroups(groups.filterIndexed { i, _ -> i != g })) }))
        }
        group.sources.forEachIndexed { i, source ->
            fun change(item: SyncFolderSource<String>) = update(group.copy(sources = group.sources.replacing(i, item)))
            ExpressionField(if (group.sources.size == 1) AppStrings.ui_source else AppStrings.ui_source + " " + (i + 1),
                source.location, options, "author-source-$g-$i", true, if (group.sources.size == 1) null else ({
                    update(group.copy(sources = group.sources.filterIndexed { j, _ -> j != i }))
                })) { change(source.copy(location = it)) }
            if (rule.groups.isNotEmpty()) OutputFolderField(source.subdirectory, group.sources.size > 1, "author-output-$g-$i") {
                change(source.copy(subdirectory = it))
            }
        }
        TextButton({ update(group.addSource("")) }, Modifier.testTag("rule-add-source-$g"),
            enabled = pairs + group.targets.size <= MAX_SYNC_PAIRS) { Text(AppStrings.sync_groups_add_source) }
        group.targets.forEachIndexed { i, target ->
            ExpressionField(AppStrings.ui_target + " " + (i + 1), target, options, "author-target-$g-$i", false,
                if (group.targets.size == 1) null else ({ update(group.copy(targets = group.targets.filterIndexed { j, _ -> j != i })) })) {
                update(group.copy(targets = group.targets.replacing(i, it)))
            }
        }
        TextButton({ update(group.copy(targets = group.targets + "")) }, Modifier.testTag("rule-add-target-$g"),
            enabled = pairs + group.sources.size <= MAX_SYNC_PAIRS) { Text(AppStrings.sync_groups_add_target) }
    }
    OutlinedButton({
        onChange(rule.withGroups(groups + SyncFolderGroup(listOf(SyncFolderSource("", "")), listOf(""))))
    }, Modifier.testTag("rule-add-group"), enabled = pairs < MAX_SYNC_PAIRS) { Text(AppStrings.sync_groups_add) }
}

@Composable
internal fun RuleAuthor(initial: SyncRule, initialPlatform: String) {
    var rule by remember { mutableStateOf(initial) }
    var platform by remember { mutableStateOf(initialPlatform.takeIf { it in rulePlatforms } ?: "linux") }
    var editing by remember { mutableStateOf<Int?>(null) }
    var reviewing by remember { mutableStateOf<ByteArray?>(null) }
    var encodingError by remember(rule) { mutableStateOf<String?>(null) }
    val valid = remember(rule) { runCatching { SyncRulePackage.validate(rule) }.isSuccess }
    val options = SyncRuleVariables.positions + rule.variables.map { it.name }

    RuleForm(
        editor = {
            OutlinedTextField(
                value = rule.name, onValueChange = { rule = rule.copy(name = it) },
                label = { Text(AppStrings.sync_rule_ui_name) },
                modifier = Modifier.fillMaxWidth().testTag("sync-rule-name"), singleLine = true,
            )
            OutlinedTextField(
                value = rule.description, onValueChange = { rule = rule.copy(description = it) },
                label = { Text(AppStrings.sync_rule_ui_description) }, modifier = Modifier.fillMaxWidth(),
            )
            RuleHeading(AppStrings.sync_rule_ui_paths)
            Text(AppStrings.sync_rule_ui_variables_hint, style = MaterialTheme.typography.bodyMedium)
            RulePathEditor(rule, options) { rule = it }
            RuleHeading(AppStrings.sync_rule_ui_custom)
            rule.variables.forEachIndexed { index, variable ->
                Column {
                    RuleDetail("$" + variable.name, variable.label.ifBlank {
                        if (variable.connection) AppStrings.sync_rule_ui_connect else AppStrings.sync_rule_ui_directory
                    })
                    if (variable.description.isNotBlank()) Text(variable.description)
                    Row {
                        TextButton({ editing = index }) { Text(AppStrings.ui_edit) }
                        TextButton({ rule = rule.copy(variables = rule.variables - variable) }) { Text(AppStrings.ui_delete) }
                    }
                }
            }
            OutlinedButton({ editing = rule.variables.size }, enabled = rule.variables.size < 64) {
                Text(AppStrings.sync_rule_ui_new)
            }
        },
        review = {
            RuleHeading(AppStrings.sync_rule_ui_simulation)
            RuleDropdown(rulePlatforms.getValue(platform), rulePlatforms) { platform = it }
            Text(AppStrings.sync_rule_ui_simulate_hint, style = MaterialTheme.typography.bodyMedium)
            RuleFolderSummary(rule, platform)
            RulePolicy(rule)
            RuleNote(AppStrings.sync_rule_ui_privacy)
            if (!valid) RuleNote(AppStrings.sync_rule_ui_unsafe, warning = true)
            encodingError?.let { RuleNote(it, warning = true) }
            Button(
                onClick = {
                    try {
                        reviewing = SyncRulePackage.encode(rule)
                    } catch (e: Exception) {
                        encodingError = e.ruleError(AppStrings.sync_rule_ui_invalid)
                    }
                },
                enabled = valid,
                modifier = Modifier.testTag("sync-rule-review"),
            ) { Text(AppStrings.sync_rule_ui_review) }
            ruleMarketRoute?.let { route ->
                val navigator = LocalAppNavigator.current
                OutlinedButton(
                    onClick = { navigator?.push(route(true, rule)) },
                    enabled = valid && navigator != null,
                    modifier = Modifier.testTag("sync-rule-submit"),
                ) { Text(AppStrings.rule_market_publish) }
            }
        },
    )

    editing?.let { index ->
        RuleVariableEditor(
            rule = rule,
            index = index,
            onDismiss = { editing = null },
            onSave = { rule = it; editing = null },
        )
    }
    reviewing?.let { bytes -> RuleExportDialog(rule, bytes, onDismiss = { reviewing = null }) }
}

@Composable
private fun RuleVariableEditor(rule: SyncRule, index: Int, onDismiss: () -> Unit, onSave: (SyncRule) -> Unit) {
    var value by remember { mutableStateOf(rule.variables.getOrNull(index) ?: SyncRuleVariable(name = "")) }
    var platform by remember { mutableStateOf(value.overrides.keys.firstOrNull() ?: "windows") }
    val options = SyncRuleVariables.positions + rule.variables.filterIndexed { i, _ -> i != index }.map { it.name }
    val purposes = mapOf("" to AppStrings.sync_rule_ui_private) + SyncRuleVariables.positions.associateWith(::ruleVariableLabel)
    val changed = rule.withVariable(index, value)
    val valid = remember(changed) {
        runCatching { SyncRuleVariables.validate(changed.variables, emptyList()) }.isSuccess
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.sync_rule_ui_custom) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value.name, { value = value.copy(name = it) }, Modifier.fillMaxWidth(),
                    label = { Text(AppStrings.sync_rule_ui_key) }, singleLine = true)
                OutlinedTextField(value.label, { value = value.copy(label = it) }, Modifier.fillMaxWidth(),
                    label = { Text(AppStrings.sync_rule_ui_label) }, singleLine = true)
                OutlinedTextField(value.description, { value = value.copy(description = it) }, Modifier.fillMaxWidth(),
                    label = { Text(AppStrings.sync_rule_ui_description) })
                RuleToggle(AppStrings.sync_rule_ui_connect, value.connection, { value = value.copy(connection = it) })
                RuleHeading(AppStrings.sync_rule_ui_purpose)
                RuleDropdown(purposes.getValue(value.purpose), purposes) { value = value.copy(purpose = it) }
                ExpressionField(AppStrings.sync_rule_ui_default, value.defaultPath.orEmpty(), options) {
                    value = value.copy(defaultPath = it.ifBlank { null })
                }
                RuleHeading(AppStrings.sync_rule_ui_overrides)
                RuleDropdown(rulePlatforms.getValue(platform), rulePlatforms) { platform = it }
                ExpressionField(rulePlatforms.getValue(platform), value.overrides[platform].orEmpty(), options) {
                    value = value.copy(overrides = if (it.isBlank()) value.overrides - platform
                        else value.overrides + (platform to it))
                }
                if (!valid && value.name.isNotBlank()) RuleNote(AppStrings.sync_rule_ui_unsafe, warning = true)
            }
        },
        confirmButton = { TextButton({ onSave(changed) }, enabled = valid) { Text(AppStrings.ui_save) } },
        dismissButton = { TextButton(onDismiss) { Text(AppStrings.ui_cancel) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpressionField(
    label: String, value: String, options: Set<String>, tag: String? = null, source: Boolean = false,
    onRemove: (() -> Unit)? = null, onChange: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        val field = Modifier.fillMaxWidth()
        OutlinedTextField(value, onChange, if (tag == null) field else field.testTag(tag), label = { Text(label) },
            trailingIcon = if (onRemove == null) null else ({
                TextButton(onRemove) { Text(AppStrings.ui_remove) }
            }))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RuleDropdown(AppStrings.sync_rule_ui_variable, options.associateWith { ruleVariableLabel(it) + "  $" + it }) {
                val suffix = if ('/' in value) "/" + value.substringAfter('/') else ""
                onChange("$" + it + suffix)
            }
            RuleDropdown(AppStrings.sync_rule_ui_fragment, RuleImportPaths.fragments(if (source) 0 else 1).associateWith(::ruleVariableLabel)) {
                onChange(value.trimEnd('/') + "/$" + it)
            }
        }
    }
}

@Composable
private fun RuleDropdown(label: String, options: Map<String, String>, onChoose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text(label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (id, title) ->
                DropdownMenuItem(text = { Text(title) }, onClick = { expanded = false; onChoose(id) })
            }
        }
    }
}

@Composable
private fun RuleExportDialog(rule: SyncRule, bytes: ByteArray, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var browsing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(AppStrings.sync_rule_ui_public) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                saved?.let { RuleDetail(AppStrings.sync_rule_ui_saved, it) }
                error?.let { RuleNote(it, warning = true) }
                if (saved == null) {
                    RuleNote(AppStrings.sync_rule_ui_privacy)
                    RuleHeading(rule.name)
                    if (rule.description.isNotBlank()) Text(rule.description)
                    RuleFolderSummary(rule)
                    rule.variables.forEach { variable ->
                        RuleDetail("$" + variable.name, buildList {
                            add(if (variable.connection) AppStrings.sync_rule_ui_connect else AppStrings.sync_rule_ui_directory)
                            if (variable.label.isNotBlank()) add(variable.label)
                            if (variable.description.isNotBlank()) add(variable.description)
                            if (variable.purpose.isNotEmpty()) add(ruleVariableLabel(variable.purpose))
                            variable.defaultPath?.let { add(AppStrings.sync_rule_ui_default + "  " + it) }
                            variable.overrides.forEach { (os, path) -> add(rulePlatforms.getValue(os) + "  " + path) }
                        }.joinToString("\n"))
                    }
                    RulePolicy(rule)
                    var expanded by remember { mutableStateOf(false) }
                    TextButton({ expanded = !expanded }) { Text(if (expanded) AppStrings.ui_close else "JSON") }
                    if (expanded) Text(remember(bytes) { bytes.decodeToString() }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            if (saved == null) {
                Button({ browsing = true }, enabled = !saving) { Text(AppStrings.sync_rule_ui_save_file) }
            } else {
                TextButton(onDismiss) { Text(AppStrings.ui_close) }
            }
        },
        dismissButton = {
            if (saved == null) TextButton(onDismiss, enabled = !saving) { Text(AppStrings.sync_rule_ui_edit) }
        },
    )
    if (browsing) {
        SyncPathSelectorDialog(
            title = AppStrings.sync_rule_ui_save_file,
            deskType = Local(),
            selectedPath = PathUtils.getHomePath(),
            featureKey = "sync-rule-export",
            directoriesOnly = true,
            onDismiss = { browsing = false },
            onConfirm = { directory ->
                browsing = false
                saving = true
                error = null
                scope.launch {
                    try {
                        saved = saveRuleFile(directory, bytes)
                    } catch (e: Exception) {
                        error = e.ruleError(AppStrings.sync_rule_ui_save_error)
                    } finally {
                        saving = false
                    }
                }
            },
        )
    }
}
