package com.folderspan.ui.screen.sync

import strings.AppStrings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.Local
import com.folderspan.data.main.network.NetworkEntry
import com.folderspan.data.main.network.buildProtocolId
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.ignore.normalizeSupportedIgnoreFileNames
import com.folderspan.ui.components.showLatestSnackbar
import com.folderspan.ui.components.dialog.SyncPathSelectorDialog
import com.folderspan.ui.components.file.FileSelectorFeatureKeys
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.components.menu.EditableExposedOutlinedDropdownMenu
import com.folderspan.ui.components.model.StringListUiState
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.screen.network.NetworkEditSectionTitle
import com.folderspan.ui.state.main.*
import com.folderspan.utils.executeAsListAwait
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.service.network.StorageReference
import com.folderspan.sync.rules.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import kotlin.math.max

class SyncEditScreen(
    private val taskId: Long? = null,
    private val takeOwnership: Boolean = false,
) : AppScreenRoute {
    override val requiresSoftwareConsent: Boolean get() = true

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val syncState = koinInject<SyncState>()
        val deviceState = koinInject<DeviceState>()
        val networkState = koinInject<NetworkState>()
        val database = koinInject<FolderSpanDatabase>()
        val coroutineScope = rememberCoroutineScope()
        val revision = syncState.revision
        val snackbarHostState = remember { SnackbarHostState() }

        val editingTask = remember(revision, taskId) {
            taskId?.let { item -> syncState.getTask(item) }
        }
        val template = remember(editingTask) {
            editingTask ?: syncState.newTaskTemplate()
        }

        val endpoints = syncState.availableEndpoints()
        val previous = remember(taskId, editingTask != null) { editingTask?.let(syncState::folderTasks).orEmpty() }
        val linked = template.folderLink != null ||
            !template.backup && template.destinations.size > 1 && template.selectedSources.isEmpty()
        var foldersJson by rememberSaveable(taskId, linked) {
            mutableStateOf(if (linked) Json.encodeToString(restoreFolderGroups(previous)) else null)
        }
        val groups = remember(foldersJson) {
            foldersJson?.let { Json.decodeFromString<List<SyncFolderGroup<RuleLocation>>>(it) }
        }
        var picking by remember { mutableStateOf<FolderPick?>(null) }
        var discardGroups by remember { mutableStateOf(false) }
        var saving by remember { mutableStateOf(false) }
        fun updateGroups(value: List<SyncFolderGroup<RuleLocation>>) {
            foldersJson = Json.encodeToString(value)
        }

        var name by rememberSaveable(taskId) { mutableStateOf(template.name) }
        var enabled by rememberSaveable(taskId) { mutableStateOf(template.enabled) }
        var backup by rememberSaveable(taskId) { mutableStateOf(template.backup) }
        var destinationsJson by rememberSaveable(taskId) { mutableStateOf(Json.encodeToString(template.destinations)) }
        val destinations = remember(destinationsJson) { Json.decodeFromString<List<StorageDestination>>(destinationsJson) }
        var chooseDestinations by remember { mutableStateOf(false) }
        var browsingDestination by remember { mutableStateOf<NetworkEntry?>(null) }
        var selectedDestinationPath by remember { mutableStateOf("") }

        var sourceType by rememberSaveable(taskId) { mutableStateOf(template.sourceType) }
        var sourceRef by rememberSaveable(taskId) { mutableStateOf(template.sourceRef) }
        var sourcePath by rememberSaveable(taskId) { mutableStateOf(template.sourcePath) }
        var sourceReferenceJson by rememberSaveable(taskId, sourceType, sourceRef) { mutableStateOf(template.sourceStorageReference?.takeIf { sourceType == template.sourceType && sourceRef == template.sourceRef }?.let { Json.encodeToString(it) }) }
        var targetType by rememberSaveable(taskId) { mutableStateOf(template.targetType) }
        var targetRef by rememberSaveable(taskId) { mutableStateOf(template.targetRef) }
        var targetPath by rememberSaveable(taskId) { mutableStateOf(template.targetPath) }
        var targetReferenceJson by rememberSaveable(taskId, targetType, targetRef) { mutableStateOf(template.targetStorageReference?.takeIf { targetType == template.targetType && targetRef == template.targetRef }?.let { Json.encodeToString(it) }) }
        var includeSubdirectories by rememberSaveable(taskId) { mutableStateOf(template.includeSubdirectories) }
        var includeEmptyDirectories by rememberSaveable(taskId) { mutableStateOf(template.includeEmptyDirectories) }
        var useIgnoreFiles by rememberSaveable(taskId) { mutableStateOf(template.useIgnoreFiles) }
        var ignoreFileSelection by rememberSaveable(taskId) {
            mutableStateOf(encodeIgnoreFileSelection(template.ignoreFileNames))
        }
        var ignoreFileDraftSelection by rememberSaveable(taskId) {
            mutableStateOf(encodeIgnoreFileSelection(template.ignoreFileNames))
        }
        var availableIgnoreFileNames by remember(taskId) { mutableStateOf(emptyList<String>()) }
        var showIgnoreFileSelection by rememberSaveable(taskId) { mutableStateOf(false) }
        val ignoreSources = groups?.flatMap { group -> group.sources.map { it.location } }?.distinct()
            ?: listOf(RuleLocation(sourceType, sourceRef, sourcePath,
                sourceReferenceJson?.let { Json.decodeFromString<StorageReference>(it) }))
        var previousSources by remember(taskId) { mutableStateOf(ignoreSources) }
        val ignoreFileNames = decodeIgnoreFileSelection(ignoreFileSelection)
        val ignoreFileDraftNames = decodeIgnoreFileSelection(ignoreFileDraftSelection)
        var filterRaw by rememberSaveable(taskId) { mutableStateOf(template.filterRaw) }
        var conflictPolicy by rememberSaveable(taskId) { mutableStateOf(template.conflictPolicy) }
        var mode by rememberSaveable(taskId) { mutableStateOf(template.mode) }
        var bidiPolicy by rememberSaveable(taskId) { mutableStateOf(template.bidiConflictPolicy) }
        var recycleEnabled by rememberSaveable(taskId) { mutableStateOf(template.recycleEnabled) }
        var retentionText by rememberSaveable(taskId) { mutableStateOf(template.recycleRetentionDays.toString()) }
        var deleteThresholdText by rememberSaveable(taskId) { mutableStateOf(template.deleteThreshold.toString()) }
        var includeRaw by rememberSaveable(taskId) { mutableStateOf(template.includeRaw) }
        var notifyLevel by rememberSaveable(taskId) { mutableStateOf(template.notifyLevel) }
        var triggerOnDeviceConnect by rememberSaveable(taskId) { mutableStateOf(template.triggerOnDeviceConnect) }
        var triggerOnNetworkAvailable by rememberSaveable(taskId) { mutableStateOf(template.triggerOnNetworkAvailable) }
        var requireWifi by rememberSaveable(taskId) { mutableStateOf(template.requireWifi) }
        var requireCharging by rememberSaveable(taskId) { mutableStateOf(template.requireCharging) }
        var showDisableRecycle by remember { mutableStateOf(false) }
        var pendingDefinitionTask by remember { mutableStateOf<List<SyncTask>?>(null) }
        var scheduleType by rememberSaveable(taskId) { mutableStateOf(template.scheduleType) }
        var scheduleTimeText by rememberSaveable(taskId) { mutableStateOf(syncScheduleTimeText(template.scheduleTimeMinutes)) }
        var scheduleWeekdays by rememberSaveable(taskId) { mutableStateOf(template.scheduleWeekdays) }
        var intervalMinutesText by rememberSaveable(taskId) {
            mutableStateOf(template.intervalMinutes.takeIf { item -> item > 0 }?.toString() ?: "15")
        }
        var retryCountText by rememberSaveable(taskId) { mutableStateOf(template.retryCount.toString()) }
        var timeoutSecondsText by rememberSaveable(taskId) { mutableStateOf(template.timeoutSeconds.toString()) }
        var parallelismText by rememberSaveable(taskId) { mutableStateOf(template.parallelism.toString()) }
        var pendingReverseTask by remember { mutableStateOf<List<SyncTask>?>(null) }
        var reverseTasks by remember { mutableStateOf<List<SyncTask>>(emptyList()) }
        var showSourcePathSelector by rememberSaveable(taskId) { mutableStateOf(false) }
        var selectedSourcePath by rememberSaveable(taskId) { mutableStateOf(sourcePath) }
        var showTargetPathSelector by rememberSaveable(taskId) { mutableStateOf(false) }
        var selectedTargetPath by rememberSaveable(taskId) { mutableStateOf(targetPath) }
        var persistedDeviceNameById by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

        fun labelForType(type: SyncEndpointType): String {
            return when (type) {
                SyncEndpointType.Local -> AppStrings.ui_local
                SyncEndpointType.Device -> AppStrings.ui_equipment
                SyncEndpointType.Network -> AppStrings.ui_network
            }
        }

        fun optionsFor(type: SyncEndpointType, requireReadable: Boolean): List<SyncEndpoint> {
            return endpoints.filter { item ->
                item.type == type && if (requireReadable) item.canRead else item.canWrite
            }
        }

        val connectedDeviceNameById = deviceState.devices.associate { item -> item.id to item.name }
        val deviceNameById = persistedDeviceNameById + connectedDeviceNameById

        fun savedEndpointLabel(type: SyncEndpointType, ref: String): String {
            return when (type) {
                SyncEndpointType.Local -> AppStrings.ui_local
                SyncEndpointType.Device -> {
                    val name = deviceNameById[ref]
                    if (name.isNullOrBlank()) AppStrings.ui_device_reference_arg0.format(arg0 = ref) else AppStrings.ui_arg0_offline.format(arg0 = name)
                }

                SyncEndpointType.Network -> AppStrings.ui_network_endpoint_saved_currently_unavailable
            }
        }

        fun withSavedEndpoint(
            type: SyncEndpointType,
            options: List<SyncEndpoint>,
            currentRef: String,
        ): List<SyncEndpoint> {
            if (type == SyncEndpointType.Local || currentRef.isBlank()) return options
            if (options.any { item -> item.ref == currentRef }) return options
            return listOf(
                SyncEndpoint(
                    type = type,
                    ref = currentRef,
                    label = savedEndpointLabel(type, currentRef),
                    canRead = true,
                    canWrite = true,
                )
            ) + options
        }

        fun selectedRefLabel(type: SyncEndpointType, ref: String, options: List<SyncEndpoint>): String {
            if (type == SyncEndpointType.Local) return AppStrings.ui_local
            return options.firstOrNull { item -> item.ref == ref }?.label
                ?: if (ref.isNotBlank()) savedEndpointLabel(type, ref) else ""
        }

        val sourceOptions = optionsFor(sourceType, requireReadable = true)
        val targetOptions = optionsFor(targetType, requireReadable = false)
        val sourceDisplayOptions = withSavedEndpoint(sourceType, sourceOptions, sourceRef)
        val targetDisplayOptions = withSavedEndpoint(targetType, targetOptions, targetRef)
        val sourceSelectorDesk = when (sourceType) {
            SyncEndpointType.Local -> Local()
            SyncEndpointType.Device -> deviceState.devices.firstOrNull { item -> item.id == sourceRef }
            SyncEndpointType.Network -> networkState.networks.firstOrNull { item -> item.buildProtocolId() == sourceRef }
        }
        val targetSelectorDesk = when (targetType) {
            SyncEndpointType.Local -> Local()
            SyncEndpointType.Device -> deviceState.devices.firstOrNull { item -> item.id == targetRef }
            SyncEndpointType.Network -> networkState.networks.firstOrNull { item -> item.buildProtocolId() == targetRef }
        }

        fun openSourcePathSelector() {
            if (sourceType != SyncEndpointType.Local && sourceRef.isBlank()) {
                coroutineScope.launch {
                    snackbarHostState.showLatestSnackbar(AppStrings.ui_please_select_source_endpoint_first)
                }
                return
            }
            if (sourceSelectorDesk == null) {
                coroutineScope.launch {
                    snackbarHostState.showLatestSnackbar(AppStrings.ui_source_endpoint_unavailable_path_cannot_selected)
                }
                return
            }
            selectedSourcePath = sourcePath.ifBlank { sourceSelectorDesk.pathSeparator }
            showSourcePathSelector = true
        }

        fun openTargetPathSelector() {
            if (targetType != SyncEndpointType.Local && targetRef.isBlank()) {
                coroutineScope.launch {
                    snackbarHostState.showLatestSnackbar(AppStrings.ui_please_select_target_endpoint_first)
                }
                return
            }
            if (targetSelectorDesk == null) {
                coroutineScope.launch {
                    snackbarHostState.showLatestSnackbar(AppStrings.ui_target_endpoint_unavailable_path_cannot_selected)
                }
                return
            }
            selectedTargetPath = targetPath.ifBlank { targetSelectorDesk.pathSeparator }
            showTargetPathSelector = true
        }

        val taskDeviceIds = remember(sourceType, sourceRef, targetType, targetRef) {
            buildSet {
                if (sourceType == SyncEndpointType.Device && sourceRef.isNotBlank()) {
                    add(sourceRef)
                }
                if (targetType == SyncEndpointType.Device && targetRef.isNotBlank()) {
                    add(targetRef)
                }
            }
        }
        LaunchedEffect(taskDeviceIds) {
            if (taskDeviceIds.isEmpty()) {
                persistedDeviceNameById = emptyMap()
                return@LaunchedEffect
            }
            val dbDevices = withContext(Dispatchers.Default) {
                database.deviceQueries.queryByIds(taskDeviceIds).executeAsListAwait()
            }
            persistedDeviceNameById = dbDevices.associate { item -> item.id to item.name }
        }

        LaunchedEffect(sourceType, sourceOptions) {
            if (sourceType == SyncEndpointType.Local) {
                sourceRef = ""
            } else if (sourceOptions.any { item -> item.ref == sourceRef }) {
                // keep current selection
            } else if (
                editingTask != null &&
                sourceType == editingTask.sourceType &&
                sourceRef == editingTask.sourceRef
            ) {
                // keep persisted endpoint for edit mode (may be offline)
            } else {
                sourceRef = sourceOptions.firstOrNull()?.ref.orEmpty()
            }
        }
        LaunchedEffect(targetType, targetOptions) {
            if (targetType == SyncEndpointType.Local) {
                targetRef = ""
            } else if (targetOptions.any { item -> item.ref == targetRef }) {
                // keep current selection
            } else if (
                editingTask != null &&
                targetType == editingTask.targetType &&
                targetRef == editingTask.targetRef
            ) {
                // keep persisted endpoint for edit mode (may be offline)
            } else {
                targetRef = targetOptions.firstOrNull()?.ref.orEmpty()
            }
        }
        LaunchedEffect(ignoreSources, useIgnoreFiles) {
            val sourceChanged = previousSources.size != ignoreSources.size || previousSources.zip(ignoreSources).any { (old, current) ->
                syncSourceChanged(old.type, old.ref, old.path, current.type, current.ref, current.path)
            }
            previousSources = ignoreSources
            var selectionForSource = ignoreFileNames
            if (sourceChanged) {
                selectionForSource = emptyList()
                ignoreFileSelection = encodeIgnoreFileSelection(emptyList())
                ignoreFileDraftSelection = encodeIgnoreFileSelection(emptyList())
                availableIgnoreFileNames = emptyList()
                showIgnoreFileSelection = false
            }
            if (!useIgnoreFiles || ignoreSources.isEmpty() || ignoreSources.any {
                    it.path.isBlank() || it.type != SyncEndpointType.Local && it.ref.isBlank()
                }) {
                availableIgnoreFileNames = emptyList()
                showIgnoreFileSelection = false
                return@LaunchedEffect
            }
            val discoveredFileNames = ignoreSources.map { root ->
                syncState.discoverSourceIgnoreFileNames(root.type, root.ref, root.path, root.storageReference).getOrElse {
                    availableIgnoreFileNames = emptyList()
                    showIgnoreFileSelection = false
                    return@LaunchedEffect
                }
            }.reduce { common, files -> common.filter { it in files } }
            availableIgnoreFileNames = discoveredFileNames
            val retainedSelection = retainAvailableIgnoreFileSelection(
                selectedFileNames = selectionForSource,
                availableFileNames = discoveredFileNames,
            )
            ignoreFileSelection = encodeIgnoreFileSelection(retainedSelection)
            ignoreFileDraftSelection = encodeIgnoreFileSelection(retainedSelection)
        }

        LaunchedEffect(backup, destinationsJson) {
            if (backup) destinations.firstOrNull()?.let {
                targetType = it.type
                targetRef = it.ref
                targetPath = it.path
                targetReferenceJson = it.storageReference?.let { reference -> Json.encodeToString(reference) }
            }
        }

        val strictEndpointValidation = editingTask == null || takeOwnership

        val validationError = if (groups != null) {
            if (name.isBlank()) AppStrings.ui_task_name_cannot_empty else null
        } else remember(
            name,
            sourceType,
            sourceRef,
            sourcePath,
            targetType,
            targetRef,
            targetPath,
            revision,
            strictEndpointValidation,
        ) {
            syncState.validateTask(
                name = name,
                sourceType = sourceType,
                sourceRef = sourceRef,
                sourcePath = sourcePath,
                targetType = targetType,
                targetRef = targetRef,
                targetPath = targetPath,
                strictEndpointAvailability = strictEndpointValidation,
            )
        }

        val executionSettingsValid = validSyncExecutionSettings(retryCountText, timeoutSecondsText, parallelismText)
        val protectionSettingsValid = validSyncProtectionSettings(retentionText, deleteThresholdText, mode, recycleEnabled)
        val scheduleInputError = syncScheduleInputError(scheduleType, scheduleTimeText, scheduleWeekdays)
        suspend fun saveTask(task: List<SyncTask>, confirmReverseTasks: Boolean = false) {
            if (saving) return
            saving = true
            val result = try {
                syncState.createOrUpdateTasks(task, confirmReverseTasks, takeOwnership,
                    previous = if (groups != null) previous else emptyList())
            } finally { saving = false }
            val failure = result.exceptionOrNull()
            when {
                result.isSuccess -> navigator.pop()
                failure is SyncReverseTaskException -> {
                    pendingReverseTask = task
                    reverseTasks = failure.tasks
                }
                else -> snackbarHostState.showLatestSnackbar(failure?.message ?: AppStrings.ui_save_failed)
            }
        }

        fun submitTask() {
            if (saving) return
            if (validationError != null || !executionSettingsValid || !protectionSettingsValid || scheduleInputError != null) {
                coroutineScope.launch {
                    snackbarHostState.showLatestSnackbar(validationError ?: scheduleInputError ?: if (!executionSettingsValid) AppStrings.sync_invalid_execution_settings
                        else if (retentionText.toIntOrNull() !in 1..365) AppStrings.sync_invalid_retention else AppStrings.sync_invalid_delete_threshold)
                }
                return
            }
            coroutineScope.launch {
                val interval = intervalMinutesText.toLongOrNull()?.coerceAtLeast(1L) ?: 15L

                if (groups == null && backup && destinations.isEmpty()) {
                    snackbarHostState.showLatestSnackbar(AppStrings.ui_storage_no_candidate)
                    return@launch
                }
                val primary = destinations.firstOrNull()
                val task = template.copy(
                    id = template.id,
                    name = name.trim(),
                    enabled = enabled,
                    sourceType = sourceType,
                    sourceRef = sourceRef,
                    sourcePath = sourcePath.trim(),
                    sourceStorageReference = sourceReferenceJson?.let { Json.decodeFromString<StorageReference>(it) },
                    targetType = if (backup) primary?.type ?: targetType else targetType,
                    targetRef = if (backup) primary?.ref ?: targetRef else targetRef,
                    targetPath = if (backup) primary?.path ?: targetPath.trim() else targetPath.trim(),
                    targetStorageReference = if (backup) primary?.storageReference else targetReferenceJson?.let { Json.decodeFromString<StorageReference>(it) },
                    backup = backup,
                    destinations = if (backup || template.selectedSources.isNotEmpty()) destinations else emptyList(),
                    selectRecommended = false,
                    preferredEntryIds = emptyList(),
                    selectedSources = template.selectedSources,
                    currentSourceReferences = template.currentSourceReferences,

                    includeSubdirectories = includeSubdirectories,
                    includeEmptyDirectories = includeEmptyDirectories,
                    useIgnoreFiles = useIgnoreFiles,
                    ignoreFileNames = ignoreFileNames,
                    filterRaw = filterRaw.trim(),
                    conflictPolicy = conflictPolicy,
                    mode = mode,
                    bidiConflictPolicy = bidiPolicy,
                    recycleEnabled = recycleEnabled,
                    recycleRetentionDays = retentionText.toIntOrNull()?.takeIf { it in 1..365 } ?: template.recycleRetentionDays.coerceIn(1, 365),
                    deleteThreshold = deleteThresholdText.toIntOrNull()?.takeIf { it in 1..100_000 } ?: template.deleteThreshold.coerceIn(1, 100_000),
                    includeRaw = includeRaw.trim(),
                    notifyLevel = notifyLevel,
                    triggerOnDeviceConnect = triggerOnDeviceConnect,
                    triggerOnNetworkAvailable = triggerOnNetworkAvailable,
                    requireWifi = requireWifi,
                    requireCharging = requireCharging,
                    scheduleType = scheduleType,
                    scheduleTimeMinutes = parseSyncScheduleTime(scheduleTimeText) ?: template.scheduleTimeMinutes,
                    scheduleWeekdays = scheduleWeekdays,
                    intervalMinutes = interval,
                    createdAt = template.createdAt,
                    retryCount = retryCountText.toInt(),
                    timeoutSeconds = timeoutSecondsText.toInt(),
                    parallelism = parallelismText.toInt(),
                )
                val proposed = if (groups == null) listOf(task) else {
                    saving = true
                    val result = try { syncState.prepareFolderTasks(task, groups, previous) }
                        finally { saving = false }
                    result.getOrElse {
                        snackbarHostState.showLatestSnackbar(it.message ?: AppStrings.sync_rule_ui_path_unavailable)
                        return@launch
                    }
                }
                if (editingTask != null && proposed.map(::syncDefinitionFingerprint) != previous.map(::syncDefinitionFingerprint)) {
                    pendingDefinitionTask = proposed
                } else saveTask(proposed)
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            if (takeOwnership) AppStrings.sync_take_ownership else if (editingTask == null) AppStrings.ui_add_sync else AppStrings.ui_edit_sync,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = AppStrings.ui_return)
                        }
                    },
                    actions = {
                        Button(
                            onClick = ::submitTask,
                            enabled = !saving,
                            modifier = Modifier.padding(end = 12.dp).testTag("sync-save"),
                        ) {
                            if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(AppStrings.ui_save)
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalSpacing = 16.dp,
                horizontalSpacing = 16.dp,
            ) {
                if (takeOwnership) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(AppStrings.sync_take_ownership_hint)
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    NetworkEditSectionTitle(AppStrings.ui_basics)
                }
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { item -> name = item },
                        modifier = Modifier.fillMaxWidth().testTag("sync-task-name"),
                        label = { Text(AppStrings.ui_task_name) },
                        supportingText = {
                            if (validationError != null) {
                                Text(validationError)
                            }
                        },
                        isError = validationError != null,
                        singleLine = true,
                    )
                }
                if (groups == null) {
                    if (template.selectedSources.isEmpty()) item {
                        FilledTonalButton(
                            onClick = {
                                try {
                                    val from = if (editingTask == null && sourcePath == template.sourcePath && sourceType == SyncEndpointType.Local)
                                        emptyList() else listOf(SyncFolderSource(syncState.ruleLocation(sourceType, sourceRef, sourcePath,
                                            sourceReferenceJson?.let { Json.decodeFromString<StorageReference>(it) }), ""))
                                    val to = when {
                                        destinations.isNotEmpty() -> destinations
                                        editingTask == null && targetPath == template.targetPath && targetType == SyncEndpointType.Local -> emptyList()
                                        else -> listOf(syncState.ruleLocation(targetType, targetRef, targetPath,
                                            targetReferenceJson?.let { Json.decodeFromString<StorageReference>(it) }))
                                    }
                                    updateGroups(listOf(SyncFolderGroup(from, to)))
                                } catch (error: IllegalStateException) {
                                    coroutineScope.launch { snackbarHostState.showLatestSnackbar(error.message ?: AppStrings.sync_rule_ui_offline) }
                                }
                            },
                            modifier = Modifier.testTag("sync-groups-open"),
                        ) { Text(AppStrings.sync_groups_open) }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        NetworkEditSectionTitle(AppStrings.ui_source)
                    }
                    item {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            EditableExposedOutlinedDropdownMenu(
                                optionsUiState = StringListUiState(SyncEndpointType.entries.map { labelForType(it) }),
                                value = labelForType(sourceType),
                                onValueChange = { selected ->
                                    sourceType = SyncEndpointType.entries.firstOrNull { labelForType(it) == selected }
                                        ?: sourceType
                                },
                                modifier = Modifier.fillMaxWidth(),
                                readOnly = true,
                                label = { Text(AppStrings.ui_source_type) },
                            )
                        }
                    }
                    item(span = { GridItemSpan(max(1, maxLineSpan - 1)) }) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (sourceType == SyncEndpointType.Local) {
                                SyncPathTextField(
                                    value = sourcePath,
                                    onValueChange = { item -> sourcePath = item; sourceReferenceJson = null },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = AppStrings.ui_source_path,
                                    selectContentDescription = AppStrings.ui_select_source_path,
                                    onSelectClick = { openSourcePathSelector() },
                                )
                            } else {
                                EditableExposedOutlinedDropdownMenu(
                                    optionsUiState = StringListUiState(sourceDisplayOptions.map { item -> item.label }),
                                    value = selectedRefLabel(sourceType, sourceRef, sourceDisplayOptions),
                                    onValueChange = { selected ->
                                        sourceRef = sourceDisplayOptions.firstOrNull { item -> item.label == selected }
                                            ?.ref
                                            .orEmpty()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    readOnly = true,
                                    label = { Text(AppStrings.ui_source_endpoint) },
                                )
                            }
                        }
                    }
                    if (sourceType != SyncEndpointType.Local) {
                        if (sourceOptions.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = AppStrings.ui_no_source_endpoint_available_needs_support_reading,
                                )
                            }
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SyncPathTextField(
                                value = sourcePath,
                                onValueChange = { item -> sourcePath = item; sourceReferenceJson = null },
                                modifier = Modifier.fillMaxWidth(),
                                label = AppStrings.ui_source_path,
                                selectContentDescription = AppStrings.ui_select_source_path,
                                onSelectClick = { openSourcePathSelector() },
                            )
                        }
                    }

                    item(span = { GridItemSpan(maxLineSpan) }) {
                        NetworkEditSectionTitle(AppStrings.ui_target)
                    }
                    item {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            EditableExposedOutlinedDropdownMenu(
                                optionsUiState = StringListUiState(SyncEndpointType.entries.map { labelForType(it) }),
                                value = labelForType(targetType),
                                onValueChange = { selected ->
                                    targetType = SyncEndpointType.entries.firstOrNull { labelForType(it) == selected }
                                        ?: targetType
                                },
                                modifier = Modifier.fillMaxWidth(),
                                readOnly = true,
                                label = { Text(AppStrings.ui_target_type) },
                            )
                        }
                    }
                    item(span = { GridItemSpan(max(1, maxLineSpan - 1)) }) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (targetType == SyncEndpointType.Local) {
                                SyncPathTextField(
                                    value = targetPath,
                                    onValueChange = { item -> targetPath = item; targetReferenceJson = null },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = AppStrings.ui_target_path,
                                    selectContentDescription = AppStrings.ui_select_target_path,
                                    onSelectClick = { openTargetPathSelector() },
                                )
                            } else {
                                EditableExposedOutlinedDropdownMenu(
                                    optionsUiState = StringListUiState(targetDisplayOptions.map { item -> item.label }),
                                    value = selectedRefLabel(targetType, targetRef, targetDisplayOptions),
                                    onValueChange = { selected ->
                                        targetRef = targetDisplayOptions.firstOrNull { item -> item.label == selected }
                                            ?.ref
                                            .orEmpty()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    readOnly = true,
                                    label = { Text(AppStrings.ui_target_endpoint) },
                                )
                            }
                        }
                    }
                    if (targetType != SyncEndpointType.Local) {
                        if (targetOptions.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = AppStrings.ui_no_target_endpoint_available_needs_support_writing,
                                )
                            }
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SyncPathTextField(
                                value = targetPath,
                                onValueChange = { item -> targetPath = item; targetReferenceJson = null },
                                modifier = Modifier.fillMaxWidth(),
                                label = AppStrings.ui_target_path,
                                selectContentDescription = AppStrings.ui_select_target_path,
                                onSelectClick = { openTargetPathSelector() },
                            )
                        }
                    }

                } else {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SyncFolderGroupEditor(groups, endpoints, ::updateGroups, { picking = it })
                    }
                    if (!linked) item {
                        TextButton({ discardGroups = true }) { Text(AppStrings.sync_groups_simple) }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SyncSwitchRow(
                        label = AppStrings.ui_storage_backup,
                        checked = backup,
                        onCheckedChange = {
                            backup = it
                            if (it && editingTask == null) enabled = false
                        },
                        supportingText = AppStrings.ui_storage_keep_history,
                    )
                }
                if (groups == null && (backup || template.selectedSources.isNotEmpty())) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(AppStrings.ui_storage_targets)
                            destinations.forEach { destination ->
                                ListItem(
                                    headlineContent = { Text(networkState.entries.firstOrNull {
                                        it.id == destination.networkEntryId
                                    }?.network?.name ?: AppStrings.ui_target_network_disk_does_not_exist) },
                                    supportingContent = { Text(destination.path) },
                                    trailingContent = {
                                        Column {
                                            TextButton(onClick = {
                                                destinationsJson = Json.encodeToString(listOf(destination) + (destinations - destination))
                                            }) { Text(AppStrings.ui_storage_prefer_action) }
                                            TextButton(onClick = {
                                                destinationsJson = Json.encodeToString(destinations - destination)
                                            }) { Text(AppStrings.ui_remove) }
                                        }
                                    },
                                )
                            }
                            Box {
                                OutlinedButton(
                                    onClick = { chooseDestinations = true },
                                    modifier = Modifier.testTag("sync-add-backup-target"),
                                ) { Text(AppStrings.ui_storage_add_target) }
                                DropdownMenu(expanded = chooseDestinations, onDismissRequest = { chooseDestinations = false }) {
                                    if (networkState.entries.isEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text(AppStrings.ui_target_network_disk_does_not_exist) },
                                            onClick = {},
                                            enabled = false,
                                        )
                                    }
                                    networkState.entries.forEach { entry ->
                                        DropdownMenuItem(
                                            text = { Text(entry.network.name) },
                                            onClick = {
                                                browsingDestination = entry
                                                chooseDestinations = false
                                            },
                                        )
                                    }
                                }
                            }
                            Text(AppStrings.ui_storage_lifecycle)
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    NetworkEditSectionTitle(AppStrings.ui_strategy)
                }
                syncModeSettings(mode, bidiPolicy, recycleEnabled, retentionText, deleteThresholdText,
                    onModeChange = { next -> mode = next; conflictPolicy = syncConflictPolicyForMode(conflictPolicy, next) },
                    onBidiPolicyChange = { bidiPolicy = it },
                    onRecycleChange = { next -> if (next) recycleEnabled = true else showDisableRecycle = true },
                    onRetentionChange = { retentionText = it }, onThresholdChange = { deleteThresholdText = it })
                if (mode == SyncMode.Update || mode == SyncMode.BackupThenClean) item(span = { GridItemSpan(maxLineSpan) }) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val policies = SyncConflictPolicy.entries.filter { mode != SyncMode.BackupThenClean || it != SyncConflictPolicy.Replace }
                        policies.forEachIndexed { index, policy ->
                            SegmentedButton(
                                selected = conflictPolicy == policy,
                                onClick = { conflictPolicy = policy },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = policies.size,
                                ),
                            ) {
                                Text(
                                    when (policy) {
                                        SyncConflictPolicy.Replace -> AppStrings.ui_cover
                                        SyncConflictPolicy.Skip -> AppStrings.ui_skip
                                        SyncConflictPolicy.Rename -> AppStrings.ui_rename
                                    }
                                )
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SyncSwitchRow(
                        label = AppStrings.ui_contains_subdirectories,
                        checked = includeSubdirectories,
                        onCheckedChange = { item -> includeSubdirectories = item },
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SyncSwitchRow(
                        label = AppStrings.ui_synchronize_empty_directories,
                        checked = includeEmptyDirectories,
                        onCheckedChange = { item -> includeEmptyDirectories = item },
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    AdvancedIgnoreConfiguration(
                        enabled = useIgnoreFiles,
                        selectedFileNames = ignoreFileNames,
                        availableFileNames = availableIgnoreFileNames,
                        onEnabledChange = { value ->
                            useIgnoreFiles = value
                            if (!value) {
                                ignoreFileDraftSelection = ignoreFileSelection
                                showIgnoreFileSelection = false
                            }
                        },
                        onSelectFiles = {
                            ignoreFileDraftSelection = ignoreFileSelection
                            showIgnoreFileSelection = true
                        },
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(value = includeRaw, onValueChange = { includeRaw = it },
                        modifier = Modifier.fillMaxWidth().testTag("sync-include-rules"),
                        label = { Text(AppStrings.sync_include_rules) }, minLines = 2, maxLines = 6,
                        supportingText = { Text(AppStrings.sync_include_rules_hint) })
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = filterRaw,
                        onValueChange = { item -> filterRaw = item },
                        modifier = Modifier.fillMaxWidth().testTag("sync-filter-rules"),
                        label = { Text(AppStrings.ui_filter_rules) },
                        minLines = 3,
                        maxLines = 8,
                        supportingText = { Text(AppStrings.ui_one_rule_per_line_example_tmp_log) }
                    )
                }

                syncExecutionSettings(
                    retryCountText, timeoutSecondsText, parallelismText,
                    { retryCountText = it }, { timeoutSecondsText = it }, { parallelismText = it },
                )
                item {
                    SyncNotificationSettings(notifyLevel) { notifyLevel = it }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    NetworkEditSectionTitle(AppStrings.ui_scheduling)
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SyncScheduleSettings(scheduleType, enabled, intervalMinutesText, scheduleTimeText, scheduleWeekdays,
                        { scheduleType = it }, { enabled = it }, { intervalMinutesText = it },
                        { scheduleTimeText = it }, { scheduleWeekdays = it })
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SyncTriggerSettings(triggerOnDeviceConnect, triggerOnNetworkAvailable, requireWifi, requireCharging,
                        { triggerOnDeviceConnect = it }, { triggerOnNetworkAvailable = it },
                        { requireWifi = it }, { requireCharging = it })
                }
            }
        }

        if (discardGroups) AlertDialog(
            onDismissRequest = { discardGroups = false },
            title = { Text(AppStrings.sync_groups_simple) },
            text = { Text(AppStrings.sync_groups_discard) },
            confirmButton = { TextButton({ foldersJson = null; discardGroups = false }) { Text(AppStrings.ui_confirm) } },
            dismissButton = { TextButton({ discardGroups = false }) { Text(AppStrings.ui_cancel) } },
        )

        if (groups != null) picking?.let { pick ->
            RuleDirectoryChooser(
                if (pick.source) AppStrings.sync_groups_choose_source else AppStrings.sync_groups_choose_target,
                endpoints.filter { if (pick.source) it.canRead else it.canWrite && (!backup || it.type == SyncEndpointType.Network) },
                deviceState, networkState, { picking = null },
            ) { endpoint, path, file ->
                picking = null
                try {
                    val location = syncState.ruleLocation(endpoint.type, endpoint.ref, path, file?.storageReference)
                    updateGroups(pick.applyTo(groups, location))
                } catch (error: IllegalStateException) {
                    coroutineScope.launch { snackbarHostState.showLatestSnackbar(error.message ?: AppStrings.sync_rule_ui_offline) }
                }
            }
        }
        pendingReverseTask?.let { pending ->
            SyncReverseTaskDialog(
                tasks = reverseTasks,
                onConfirm = {
                    pendingReverseTask = null
                    coroutineScope.launch { saveTask(pending, confirmReverseTasks = true) }
                },
                onDismiss = { pendingReverseTask = null },
                onUseBidirectional = {
                    pendingReverseTask = null
                    mode = SyncMode.Bidirectional
                },
            )
        }

        pendingDefinitionTask?.let { pending ->
            SyncDefinitionChangeDialog(removing = pending.size < previous.size, onConfirm = {
                pendingDefinitionTask = null
                coroutineScope.launch { saveTask(pending) }
            }, onDismiss = { pendingDefinitionTask = null })
        }
        if (showDisableRecycle) SyncDisableRecycleDialog(onConfirm = {
            recycleEnabled = false
            showDisableRecycle = false
        }, onDismiss = { showDisableRecycle = false })

        browsingDestination?.let { entry ->
            SyncPathSelectorDialog(
                title = AppStrings.ui_select_target_path,
                deskType = entry.network,
                selectedPath = entry.network.pathSeparator,
                featureKey = FileSelectorFeatureKeys.SYNC_NETWORK_DESTINATION,
                onConfirm = { selectedDestinationPath = it },
                onConfirmFile = { file ->
                    val destination = entry.storageDestination(selectedDestinationPath, file?.storageReference)
                    destinationsJson = Json.encodeToString((destinations + destination).distinct())
                    browsingDestination = null
                },
                onDismiss = { browsingDestination = null },
            )
        }

        if (showSourcePathSelector && sourceSelectorDesk != null) {
            SyncPathSelectorDialog(
                title = AppStrings.ui_select_source_path,
                deskType = sourceSelectorDesk,
                selectedPath = selectedSourcePath,
                featureKey = FileSelectorFeatureKeys.SYNC_SOURCE_PATH,
                onConfirm = { path ->
                    selectedSourcePath = path
                    sourcePath = path
                    showSourcePathSelector = false
                },
                onDismiss = { showSourcePathSelector = false },
                onConfirmFile = { file -> sourceReferenceJson = file?.storageReference?.let { Json.encodeToString(it) } }
            )
        }

        if (showTargetPathSelector && targetSelectorDesk != null) {
            SyncPathSelectorDialog(
                title = AppStrings.ui_select_target_path,
                deskType = targetSelectorDesk,
                selectedPath = selectedTargetPath,
                featureKey = FileSelectorFeatureKeys.SYNC_TARGET_PATH,
                onConfirm = { path ->
                    selectedTargetPath = path
                    targetPath = path
                    showTargetPathSelector = false
                },
                onDismiss = { showTargetPathSelector = false },
                onConfirmFile = { file -> targetReferenceJson = file?.storageReference?.let { Json.encodeToString(it) } }
            )
        }

        if (showIgnoreFileSelection) {
            IgnoreFileSelectionDialog(
                availableFileNames = availableIgnoreFileNames,
                selectedFileNames = ignoreFileDraftNames,
                onSelectionChange = { fileNames ->
                    ignoreFileDraftSelection = encodeIgnoreFileSelection(fileNames)
                },
                onConfirm = {
                    ignoreFileSelection = ignoreFileDraftSelection
                    showIgnoreFileSelection = false
                },
                onDismiss = {
                    ignoreFileDraftSelection = ignoreFileSelection
                    showIgnoreFileSelection = false
                },
            )
        }
    }
}

@Composable
private fun SyncPathTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    selectContentDescription: String,
    onSelectClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label) },
        trailingIcon = {
            IconButton(onClick = onSelectClick) {
                Icon(Icons.Default.FolderOpen, contentDescription = selectContentDescription)
            }
        },
        singleLine = true,
    )
}

@Composable
internal fun AdvancedIgnoreConfiguration(
    enabled: Boolean,
    selectedFileNames: List<String>,
    availableFileNames: List<String>,
    onEnabledChange: (Boolean) -> Unit,
    onSelectFiles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val normalizedSelection = normalizeSupportedIgnoreFileNames(selectedFileNames)
    val normalizedAvailable = normalizeSupportedIgnoreFileNames(availableFileNames)
    Column(modifier = modifier.fillMaxWidth()) {
        SyncSwitchRow(
            label = AppStrings.ui_advanced_ignore,
            checked = enabled,
            onCheckedChange = onEnabledChange,
            supportingText = AppStrings.ui_advanced_ignore_description,
            switchModifier = Modifier.testTag("sync-advanced-ignore-switch"),
        )

        if (enabled) {
            Spacer(modifier = Modifier.height(8.dp))
            if (normalizedAvailable.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sync-ignore-file-selector")
                        .clickable(onClick = onSelectFiles)
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 16.dp),
                    ) {
                        Text(AppStrings.ui_ignore_files)
                        Text(
                            text = normalizedSelection
                                .takeIf { fileNames -> fileNames.isNotEmpty() }
                                ?.joinToString(", ")
                                ?: AppStrings.ui_no_ignore_files_selected,
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = AppStrings.ui_select_ignore_files,
                    )
                }
            } else {
                Text(
                    text = AppStrings.ui_no_ignore_files_found_in_source,
                )
            }
        }
    }
}

@Composable
internal fun IgnoreFileSelectionDialog(
    availableFileNames: List<String>,
    selectedFileNames: List<String>,
    onSelectionChange: (List<String>) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val normalizedAvailable = normalizeSupportedIgnoreFileNames(availableFileNames)
    val normalizedSelection = retainAvailableIgnoreFileSelection(
        selectedFileNames = selectedFileNames,
        availableFileNames = normalizedAvailable,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.ui_ignore_file_selection) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                normalizedAvailable.forEach { fileName ->
                    val selected = fileName in normalizedSelection
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sync-ignore-file-$fileName")
                            .toggleable(
                                value = selected,
                                role = Role.Checkbox,
                                onValueChange = { checked ->
                                    val updated = if (checked) {
                                        normalizedSelection + fileName
                                    } else {
                                        normalizedSelection - fileName
                                    }
                                    onSelectionChange(
                                        retainAvailableIgnoreFileSelection(
                                            selectedFileNames = updated,
                                            availableFileNames = normalizedAvailable,
                                        )
                                    )
                                },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = selected,
                            onCheckedChange = null,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(fileName)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(AppStrings.ui_confirm)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(AppStrings.ui_cancel)
            }
        },
    )
}

internal fun encodeIgnoreFileSelection(fileNames: List<String>): String =
    normalizeSupportedIgnoreFileNames(fileNames).joinToString("\n")

internal fun decodeIgnoreFileSelection(encoded: String): List<String> =
    normalizeSupportedIgnoreFileNames(encoded.lineSequence().toList())

internal fun retainAvailableIgnoreFileSelection(
    selectedFileNames: List<String>,
    availableFileNames: List<String>,
): List<String> {
    val available = normalizeSupportedIgnoreFileNames(availableFileNames).toSet()
    return normalizeSupportedIgnoreFileNames(selectedFileNames)
        .filter { fileName -> fileName in available }
}

internal fun syncSourceChanged(
    previousType: SyncEndpointType,
    previousRef: String,
    previousPath: String,
    currentType: SyncEndpointType,
    currentRef: String,
    currentPath: String,
): Boolean =
    previousType != currentType || previousRef != currentRef || previousPath != currentPath

internal fun validSyncExecutionSettings(retries: String, timeout: String, parallelism: String): Boolean =
    retries.toIntOrNull() in 0..5 &&
        (timeout.toIntOrNull() == 0 || timeout.toIntOrNull() in 30..3600) &&
        parallelism.toIntOrNull() in 1..8

internal fun LazyGridScope.syncExecutionSettings(
    retryCount: String,
    timeoutSeconds: String,
    parallelism: String,
    onRetryCountChange: (String) -> Unit,
    onTimeoutSecondsChange: (String) -> Unit,
    onParallelismChange: (String) -> Unit,
) {
    item(key = "sync-retry-count") {
        OutlinedTextField(
            value = retryCount, onValueChange = onRetryCountChange,
            label = { Text(AppStrings.sync_retry_count) },
            isError = retryCount.toIntOrNull() !in 0..5,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("sync-retry-count"), singleLine = true,
        )
    }
    item(key = "sync-timeout-seconds") {
        OutlinedTextField(
            value = timeoutSeconds, onValueChange = onTimeoutSecondsChange,
            label = { Text(AppStrings.sync_timeout_seconds) },
            supportingText = { Text(AppStrings.sync_timeout_hint) },
            isError = timeoutSeconds.toIntOrNull() != 0 && timeoutSeconds.toIntOrNull() !in 30..3600,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("sync-timeout-seconds"), singleLine = true,
        )
    }
    item(key = "sync-parallelism") {
        OutlinedTextField(
            value = parallelism, onValueChange = onParallelismChange,
            label = { Text(AppStrings.sync_parallelism) },
            supportingText = { Text(AppStrings.sync_parallelism_help) },
            isError = parallelism.toIntOrNull() !in 1..8,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("sync-parallelism"), singleLine = true,
        )
    }
}

@Composable
internal fun SyncReverseTaskDialog(tasks: List<SyncTask>, onConfirm: () -> Unit, onDismiss: () -> Unit, onUseBidirectional: (() -> Unit)? = null) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.sync_reverse_title) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Text(AppStrings.sync_reverse_warning)
                tasks.forEach { Text(it.name.ifBlank { AppStrings.ui_unnamed_sync }) }
                if (onUseBidirectional != null) TextButton(onUseBidirectional) { Text(AppStrings.sync_use_bidirectional) }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(AppStrings.ui_confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppStrings.ui_cancel) } },
    )
}
