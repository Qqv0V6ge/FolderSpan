package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.folderspan.sync.rules.*
import com.folderspan.ui.components.pagestate.PageStateLayout
import com.folderspan.ui.components.pagestate.PageViewState
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.state.main.*
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

object SyncRuleImportScreen : AppScreenRoute {
    override val requiresSoftwareConsent: Boolean get() = true

    @Composable
    override fun Content() {
        RuleScreen(AppStrings.sync_rule_ui_import) { exit ->
            val scope = rememberCoroutineScope()
            var browsing by remember { mutableStateOf(true) }
            var reading by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            var rule by remember { mutableStateOf<SyncRule?>(null) }
            var reviewed by remember { mutableStateOf(false) }
            var protectedBytes by remember { mutableStateOf<ByteArray?>(null) }
            PageStateLayout(if (reading) PageViewState.Loading else PageViewState.Content) {
                val current = rule
                val encrypted = protectedBytes
                val protectedReader = protectedRuleImport
                if (encrypted != null && protectedReader != null) {
                    protectedReader(encrypted, exit)
                } else if (current == null) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(AppStrings.sync_rule_ui_file_hint)
                        error?.let { RuleNote(it, warning = true) }
                        Button({ browsing = true }) { Text(AppStrings.sync_rule_ui_select_file) }
                    }
                } else {
                    ImportContent(current, exit, reviewed)
                }
            }
            if (browsing) RuleFileDialog(onDismiss = { browsing = false }) { file ->
                browsing = false
                reading = true
                error = null
                scope.launch {
                    try {
                        val bytes = readRuleBytes(file)
                        rule = try {
                            SyncRulePackage.decode(bytes)
                        } catch (failure: SyncRulePackageException) {
                            val reader = signedRuleReader
                            if (failure.error != SyncRulePackageError.Protected || reader == null) throw failure
                            val header = SyncRulePackage.inspectedEnvelope(bytes).first
                            if (header["protection"] == kotlinx.serialization.json.JsonPrimitive("encrypted")) {
                                protectedBytes = bytes
                                return@launch
                            }
                            reader(bytes).also { reviewed = true }
                        }
                    } catch (e: Exception) {
                        error = e.ruleError()
                    } finally {
                        reading = false
                    }
                }
            }
        }
    }
}

internal data class RuleSelections(
    val choices: Map<String, RuleLocation> = emptyMap(),
    val remembered: Set<String> = emptySet(),
) {
    fun select(name: String, location: RuleLocation) =
        RuleSelections(choices + (name to location), remembered - name)

    fun rememberLocation(name: String, remember: Boolean): RuleSelections {
        require(name in choices)
        return copy(remembered = if (remember) remembered + name else remembered - name)
    }
}

internal fun SyncRule.locationNames(missing: Set<String>): List<String> =
    (missing + SyncRuleVariables.roots(listOf(source) + targets)).toList()

private fun SyncRule.locationLabel(name: String): String {
    val variable = variables.firstOrNull { it.name == name }
    return variable?.label?.takeIf { it.isNotBlank() } ?: ruleVariableLabel(variable?.purpose?.ifBlank { name } ?: name)
}

@Composable
internal fun ImportContent(
    rule: SyncRule, exit: () -> Unit, reviewed: Boolean = false,
    verifySource: (suspend () -> ProtectedRuleSource)? = null,
) {
    val sync = koinInject<SyncState>()
    val devices = koinInject<DeviceState>()
    val networks = koinInject<NetworkState>()
    val endpoints = sync.availableEndpoints()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(RuleSelections()) }
    var choosing by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var preview by remember(selected.choices, refresh) { mutableStateOf<RuleImportPreview?>(null) }
    var enabled by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var mappingWarning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reverse by remember { mutableStateOf<List<SyncTask>?>(null) }

    LaunchedEffect(selected.choices, refresh) {
        error = null
        try {
            preview = sync.previewRule(rule, selected.choices)
        } catch (e: Exception) {
            error = e.ruleError()
        }
    }

    fun save(snapshot: RuleImportPreview, confirmReverse: Boolean) {
        if (saving) return
        saving = true
        error = null
        scope.launch {
            try {
                val receipt = sync.importRule(
                    rule, selected.choices, selected.remembered, enabled, snapshot, confirmReverse, verifySource,
                ).getOrThrow()
                if (receipt.mappingsSaved) exit() else mappingWarning = true
            } catch (e: SyncReverseTaskException) {
                reverse = e.tasks
            } catch (e: Exception) {
                error = e.ruleError(e.message?.takeIf(String::isNotBlank) ?: AppStrings.ui_save_failed)
            } finally {
                saving = false
            }
        }
    }

    if (mappingWarning) {
        AlertDialog(
            onDismissRequest = exit,
            text = { Text(AppStrings.sync_rule_ui_mapping_warning) },
            confirmButton = { TextButton(exit) { Text(AppStrings.ui_close) } },
        )
        return
    }

    RuleForm(
        editor = {
            RuleHeading(rule.name)
            RuleNote(if (reviewed) AppStrings.rule_market_approved else AppStrings.sync_rule_ui_personal)
            if (rule.description.isNotBlank()) Text(rule.description)
            val snapshot = preview
            if (snapshot == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (snapshot != null) {
                if (snapshot.duplicate) RuleNote(AppStrings.sync_rule_ui_duplicate)
                RuleHeading(AppStrings.sync_rule_ui_locations)
                RuleDetail(AppStrings.ui_source, snapshot.source?.display(endpoints) ?: rule.source)
                rule.targets.forEachIndexed { index, expression ->
                    RuleDetail(
                        AppStrings.ui_target + " " + (index + 1),
                        snapshot.targets.getOrNull(index)?.display(endpoints) ?: expression,
                    )
                    if (index in snapshot.creating) Text(AppStrings.sync_rule_ui_creating)
                }
            }
            RuleHeading(AppStrings.sync_rule_ui_input)
            val missing = snapshot?.missing.orEmpty()
            rule.locationNames(missing).forEach { name ->
                key(name) {
                    val description = rule.variables.firstOrNull { it.name == name }?.description.orEmpty()
                    Column(Modifier.fillMaxWidth()) {
                        RuleHeading(rule.locationLabel(name))
                        if (description.isNotBlank()) Text(description, style = MaterialTheme.typography.bodyMedium)
                        if (name in missing) {
                            Text(AppStrings.sync_rule_ui_location_needed, color = MaterialTheme.colorScheme.error)
                        }
                        selected.choices[name]?.let {
                            Text(it.display(endpoints))
                            RuleToggle(
                                AppStrings.sync_rule_ui_remember,
                                name in selected.remembered,
                                { value -> if (!saving) selected = selected.rememberLocation(name, value) },
                                Modifier.testTag("rule-remember-$name"),
                            )
                        }
                        OutlinedButton(
                            onClick = { choosing = name },
                            enabled = !saving,
                            modifier = Modifier.testTag("rule-location-$name"),
                        ) {
                            Text(if (name in missing) AppStrings.sync_rule_ui_choose else AppStrings.sync_rule_ui_change)
                        }
                    }
                }
            }
        },
        review = {
            RulePolicy(rule)
            if (rule.scheduleType != SyncScheduleType.Manual || rule.triggerOnNetworkAvailable || rule.triggerOnDeviceConnect) {
                RuleToggle(AppStrings.sync_rule_ui_automatic, enabled, { if (!saving) enabled = it })
            }
            val snapshot = preview
            val issue = error ?: snapshot?.error
            issue?.let { RuleNote(it, warning = true) }
            if (issue != null || snapshot?.missing?.isNotEmpty() == true) {
                TextButton(onClick = { refresh++ }, enabled = !saving) { Text(AppStrings.sync_rule_ui_check) }
            }
            Button(
                onClick = { snapshot?.let { save(it, false) } },
                enabled = !saving && snapshot?.source != null && snapshot.missing.isEmpty() &&
                    snapshot.error == null && snapshot.targets.size == rule.targets.size && null !in snapshot.targets,
                modifier = Modifier.testTag("sync-rule-confirm-import"),
            ) { Text(AppStrings.sync_rule_ui_create) }
        },
    )

    choosing?.let { name ->
        val connection = rule.variables.any { it.name == name && it.connection }
        val networkTarget = (rule.backup || rule.targets.size > 1) && name in SyncRuleVariables.roots(rule.targets)
        RuleDirectoryChooser(
            title = rule.locationLabel(name),
            endpoints = endpoints.filter {
                if (networkTarget) it.type == SyncEndpointType.Network else !connection || it.type != SyncEndpointType.Local
            },
            devices = devices,
            networks = networks,
            onDismiss = { choosing = null },
            onSelected = { endpoint, path, file ->
                choosing = null
                try {
                    selected = selected.select(name, sync.ruleLocation(endpoint.type, endpoint.ref, path, file?.storageReference))
                    refresh++
                } catch (e: Exception) {
                    error = e.ruleError(AppStrings.sync_rule_ui_offline)
                }
            },
        )
    }
    reverse?.let { tasks ->
        SyncReverseTaskDialog(
            tasks = tasks,
            onDismiss = { reverse = null },
            onConfirm = {
                reverse = null
                preview?.let { save(it, true) }
            },
        )
    }
}
