package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.folderspan.sync.rules.*
import com.folderspan.ui.components.pagestate.PageStateLayout
import com.folderspan.ui.components.pagestate.PageViewState
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.state.main.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    ) {
                        Icon(Icons.Default.FileOpen, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(AppStrings.sync_rule_ui_file_hint, Modifier.widthIn(max = 480.dp), textAlign = TextAlign.Center)
                        error?.let { RuleNote(it, Modifier.widthIn(max = 480.dp), warning = true) }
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
    val subdirectories: Map<Int, String> = emptyMap(),
) {
    fun select(name: String, location: RuleLocation) =
        copy(choices = choices + (name to location), remembered = remembered - name)

    fun editSuffix(index: Int, value: String, original: String) = copy(
        subdirectories = if (value == original) subdirectories - index else subdirectories + (index to value),
    )

    fun rememberLocation(name: String, remember: Boolean): RuleSelections {
        require(name in choices)
        return copy(remembered = if (remember) remembered + name else remembered - name)
    }
}

internal fun SyncRule.locationNames(missing: Set<String>): List<String> {
    val roots = SyncRuleVariables.roots(locations)
    // A fallback to the same purpose is already selectable in the named row.
    val aliases = variables.filter { variable ->
        variable.name in roots && variable.purpose in missing &&
            (variable.overrides.values + listOfNotNull(variable.defaultPath)).any { it == "$" + variable.purpose }
    }.map { it.purpose }
    return (roots + (missing - aliases.toSet())).toList()
}

internal fun SyncRule.locationLabel(name: String): String {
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
    var selected by remember(rule) { mutableStateOf(RuleSelections()) }
    val paths = remember(rule, selected.subdirectories) { RuleImportPaths(rule, selected.subdirectories) }
    var choosing by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var preview by remember(paths, selected.choices, refresh) { mutableStateOf<RuleImportPreview?>(null) }
    var enabled by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var mappingWarning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reverse by remember { mutableStateOf<List<SyncTask>?>(null) }

    LaunchedEffect(paths, selected.choices, refresh) {
        error = null
        if (!paths.valid) return@LaunchedEffect
        try {
            // Drop the old preview immediately, but avoid probing remote storage on every keystroke.
            if (selected.subdirectories.isNotEmpty()) delay(250)
            preview = sync.previewRule(rule, selected.choices, selected.subdirectories)
        } catch (e: CancellationException) {
            throw e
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
                    rule, selected.choices, selected.remembered, enabled, snapshot,
                    selected.subdirectories, confirmReverse, verifySource,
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

    RuleImportReview(
        rule = rule,
        origin = if (reviewed) AppStrings.rule_market_reviewed else AppStrings.sync_rule_ui_personal,
        endpoints = endpoints,
        preview = preview,
        selected = selected,
        paths = paths,
        onSuffixChange = { index, value -> selected = selected.editSuffix(index, value, paths.originalSuffix(index)) },
        automatic = enabled,
        saving = saving,
        error = error,
        onChoose = { choosing = it },
        onRemember = { name, value -> selected = selected.rememberLocation(name, value) },
        onAutomaticChange = { enabled = it },
        onCheck = { refresh++ },
        onCreate = { preview?.let { save(it, false) } },
    )

    choosing?.let { name ->
        val connection = rule.variables.any { it.name == name && it.connection }
        val networkTarget = rule.backup && name in SyncRuleVariables.roots(rule.folderGroups.flatMap { it.targets })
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
