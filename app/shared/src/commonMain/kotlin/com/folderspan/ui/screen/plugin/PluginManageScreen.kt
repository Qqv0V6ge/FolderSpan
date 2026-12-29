package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.PRO_AVAILABLE
import com.folderspan.ProInstalledPluginReportDialog
import com.folderspan.ui.components.plugin.PluginEmptyState
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.formatBytes
import com.folderspan.plugin.*
import com.folderspan.proHasAccessToken
import com.folderspan.proMarketplaceScreen
import com.folderspan.proPluginAuthorizationGeneration
import com.folderspan.proPluginDocsScreen
import com.folderspan.proPluginHasDocs
import com.folderspan.proPluginOrdersScreen
import com.folderspan.proPluginSignInScreen
import com.folderspan.service.mcp.file.*
import com.folderspan.ui.components.dialog.FullSizeFileSelectorDialog
import com.folderspan.ui.components.error.ErrorBase
import com.folderspan.ui.components.file.*
import com.folderspan.ui.components.filter.FilterOptionChip
import com.folderspan.ui.components.filter.FilterSectionCard
import com.folderspan.ui.components.filter.FilterSheetFrame
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.components.status.StatusWidget
import com.folderspan.ui.components.status.StatusWidgetDefaults
import com.folderspan.ui.navigation.*
import com.folderspan.utils.PathUtils
import com.folderspan.utils.PluginRecoveryStatus
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

internal typealias PluginFilePicker = (extension: String, onResult: (Result<ByteArray?>) -> Unit) -> Unit
internal expect val pluginBrowserFilePicker: PluginFilePicker?

private data class PluginOperationRejection(val reason: PluginLicenseFailure, val observedRunState: PluginRunState?, val accountGeneration: Long?)

internal object PluginManageScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val language = currentPluginLanguage()
        val repository = koinInject<PluginRepository>()
        val runtime = koinInject<PluginRuntimeManager>()
        val storageCoordinator = koinInject<PluginStorageCoordinator>()
        val authorizationGeneration = proPluginAuthorizationGeneration()
        val resolver = koinInject<FileEndpointResolver>()
        val navigator = LocalAppNavigator.currentOrThrow
        val plugins by repository.plugins.collectAsState()
        val logs by runtime.logs.collectAsState()
        val runStates by runtime.states.collectAsState()
        val businessChanges by repository.businessChanges.collectAsState()
        val runtimeUnavailable by runtime.unavailableReason.collectAsState()
        val storageFailures by repository.storageFailures.collectAsState()
        val recoveryFailures by PluginRecoveryStatus.errors.collectAsState()
        val recoveryErrors = recoveryFailures.mapValues { (_, failure) -> failure.message }
        val unavailable = storageFailures["*"] ?: runtimeUnavailable
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(recoveryErrors) { recoveryErrors.values.firstOrNull()?.let { snackbar.showSnackbar(it, withDismissAction = true) } }
        var selected by remember { mutableStateOf<String?>(null) }
        var editingDirectories by remember { mutableStateOf<InstalledPlugin?>(null) }
        var busy by remember { mutableStateOf(false) }
        var selectingFile by remember { mutableStateOf(false) }
        var uninstall by remember { mutableStateOf<String?>(null) }
        var reportingPlugin by remember { mutableStateOf<InstalledPlugin?>(null) }
        var partitionTarget by remember { mutableStateOf<String?>(null) }
        var clearingStorageId by remember { mutableStateOf<String?>(null) }
        var storageUsageRefreshTick by remember { mutableStateOf(0) }
        var selectedStorageUsage by remember(selected) { mutableStateOf<PluginStorageUsage?>(null) }
        var signerConflict by remember { mutableStateOf<PluginSignerMismatchException?>(null) }
        var pendingPackage by remember { mutableStateOf<ByteArray?>(null) }
        var selectingKey by remember { mutableStateOf(false) }
        var authorizationFailures by remember { mutableStateOf<Map<String?, PluginOperationRejection>>(emptyMap()) }
        var authorizationRetryPackage by remember { mutableStateOf<ByteArray?>(null) }
        var installationFailure by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(runtime) { runtime.toasts.collect { if (!it.global) snackbar.showSnackbar(it.message) } }
        LaunchedEffect(
            selected,
            plugins[selected]?.packageDigest,
            runStates[selected],
            businessChanges[selected],
            storageFailures[selected],
            storageUsageRefreshTick,
        ) {
            val currentId = selected
            if (currentId == null || currentId !in plugins) {
                selectedStorageUsage = null
            } else {
                runCatching { storageCoordinator.flush(currentId) }
                selectedStorageUsage = runCatching { repository.storageUsage(currentId) }.getOrNull()
            }
        }
        fun operation(pluginId: String? = null, installing: Boolean = false, action: suspend () -> Unit) {
            if (busy) return
            scope.launch {
                busy = true
                try {
                    action()
                    authorizationFailures = authorizationFailures - pluginId
                    if (installing) installationFailure = null
                }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: PluginSignerMismatchException) { signerConflict = failure }
                catch (failure: PluginAuthorizationException) {
                    authorizationFailures = authorizationFailures + (pluginId to PluginOperationRejection(failure.reason, runStates[pluginId], authorizationGeneration))
                    if (installing) installationFailure = null
                }
                catch (failure: Exception) {
                    if (installing) {
                        installationFailure = failure.message ?: AppStrings.ui_operation_failed
                        authorizationFailures = authorizationFailures - null
                    } else snackbar.showSnackbar(failure.message ?: AppStrings.ui_operation_failed)
                }
                finally { busy = false }
            }
        }
        suspend fun install(bytes: ByteArray) {
            if (pluginPackageRequiresKey(bytes)) {
                pendingPackage = bytes
                val browserPicker = pluginBrowserFilePicker
                if (browserPicker == null) selectingKey = true
                else browserPicker("fsplugin-key") { result -> operation(installing = true) {
                    pendingPackage = null
                    val key = result.getOrThrow()
                    try { if (key != null && repository.install(bytes, key)) snackbar.showSnackbar(AppStrings.plugin_install_success) }
                    finally { key?.fill(0) }
                } }
            } else try {
                if (repository.install(bytes)) snackbar.showSnackbar(AppStrings.plugin_install_success)
                authorizationRetryPackage = null
            } catch (failure: PluginAuthorizationException) {
                authorizationRetryPackage = bytes
                throw failure
            }
        }
        suspend fun readSelectedFile(file: FileSimpleInfo, limit: Long): ByteArray {
            val gateway = resolver.resolve(FileEndpointRef(FileProtocol.Local))
            val size = gateway.info(file.path).getOrThrow().size
            require(size in 1..limit) { AppStrings.plugin_package_file_size_invalid }
            val bytes = ByteArray(size.toInt())
            var offset = 0
            while (offset < bytes.size) {
                val chunk = gateway.readRange(file.path, offset.toLong(), minOf(1024 * 1024, bytes.size - offset)).getOrThrow()
                require(chunk.totalSize == size && chunk.bytes.isNotEmpty()) { AppStrings.ui_source_file_has_changed }
                chunk.bytes.copyInto(bytes, offset); offset += chunk.bytes.size
            }
            return bytes
        }
        PluginManageContent(
            plugins = plugins.values.sortedBy { it.i18n.name(it.manifest, language) },
            language = language,
            selectedId = selected, logs = if (plugins[selected]?.onlineArtifact != null && runStates[selected]?.authorizationGeneration != authorizationGeneration)
                emptyList() else logs[selected].orEmpty(), unavailable = unavailable,
            storageFailures = storageFailures,
            recoveryErrors = recoveryErrors,
            authorizationFailures = runStates.mapNotNull { (id, state) -> state.forAuthorizationGeneration(authorizationGeneration).authorizationFailure?.let { id to it } }.toMap() +
                authorizationFailures.mapNotNull { (id, rejection) ->
                    id?.takeIf { runStates[it] === rejection.observedRunState }?.let {
                        it to requireNotNull(pluginLicenseFailureForGeneration(rejection.reason, rejection.accountGeneration, authorizationGeneration))
                    }
                }.toMap(),
            installAuthorizationFailure = authorizationFailures[null]?.let { pluginLicenseFailureForGeneration(it.reason, it.accountGeneration, authorizationGeneration) },
            installationFailure = installationFailure,
            onAuthorizationRecovery = if (PRO_AVAILABLE) { { id, recovery ->
                when (recovery) {
                    PluginAuthorizationRecovery.SignIn -> proPluginSignInScreen()?.let(navigator::push)
                    PluginAuthorizationRecovery.Marketplace -> proMarketplaceScreen()?.let(navigator::push)
                    PluginAuthorizationRecovery.Orders -> proPluginOrdersScreen()?.let(navigator::push)
                    PluginAuthorizationRecovery.Retry -> if (id != null) operation(id) {
                        repository.setEnabled(id, true)
                        runtime.revalidateAuthorization(id)
                    } else authorizationRetryPackage?.let { bytes -> operation(installing = true) { install(bytes) } }
                }
            } } else null,
            busy = busy, snackbar = snackbar,
            onSelect = { selected = it }, onBack = { navigator.pop() },
            onDevelopment = { navigator.push(PluginDevelopmentScreen) },
            onMarketplace = if (PRO_AVAILABLE) { { proMarketplaceScreen()?.let(navigator::push) } } else null,
            autoSelectFirstOnTwoPanes = true,
            onInstall = {
                val browserPicker = pluginBrowserFilePicker
                if (browserPicker == null) selectingFile = true
                else browserPicker("fsplugin") { result -> operation(installing = true) { result.getOrThrow()?.let { install(it) } } }
            },
            onEnabled = { id, enabled -> operation(id) {
                repository.setEnabled(id, enabled)
                if (enabled && plugins[id]?.onlineArtifact != null) runtime.revalidateAuthorization(id)
            } },
            onPermission = { id, permission, enabled -> operation(id) { repository.setPermission(id, permission, enabled) } },
            onSubscription = { plugin, subscription, enabled -> operation(plugin.manifest.id) {
                repository.setSubscriptionEnabled(plugin.manifest.id, subscription, enabled, plugin.accessRevision)
            } },
            onProviderDefault = { choice, enabled -> operation(choice.pluginId) {
                repository.setDefaultProvider(choice, enabled)
            } },
            onTargetEdit = { plugin, target, edit -> operation(plugin.manifest.id) {
                repository.editTarget(plugin, target, edit)
            } },
            onUninstall = { uninstall = it }, onClearLogs = { selected?.let(runtime::clearLogs) },
            onDirectories = { id -> editingDirectories = plugins[id] },
            storageUsages = selected?.let { id -> selectedStorageUsage?.let { usage -> mapOf(id to usage) } }.orEmpty(),
            onClearStorage = { id -> clearingStorageId = id },
            onPartitions = { partitionTarget = it },
            onBrowserCopies = rememberBrowserCopiesEntry(
                repository, runtime, plugins, unavailable, authorizationGeneration, selected, language,
            ),
            onReport = if (PRO_AVAILABLE) {
                { target ->
                    if (proHasAccessToken()) {
                        reportingPlugin = target
                    } else {
                        proPluginSignInScreen()?.let(navigator::push)
                    }
                }
            } else {
                null
            },
        )
        reportingPlugin?.let { target ->
            ProInstalledPluginReportDialog(
                pluginId = target.manifest.id,
                pluginName = target.i18n.name(target.manifest, language),
                version = target.manifest.version,
                onDismiss = { reportingPlugin = null },
                onReported = {
                    reportingPlugin = null
                    scope.launch { snackbar.showSnackbar(AppStrings.marketplace_report_success) }
                },
                onRequireSignIn = {
                    reportingPlugin = null
                    proPluginSignInScreen()?.let(navigator::push)
                },
                onOpenFeedback = { route -> navigator.push(route) },
            )
        }
        partitionTarget?.let { id ->
            val item = plugins[id]
            if (item != null) PluginPartitionDialog(repository, id, item.i18n.name(item.manifest, language),
                onChange = { storageUsageRefreshTick++ }, onDismiss = { partitionTarget = null })
        }
        clearingStorageId?.let { id ->
            val targetPlugin = plugins[id]
            val pluginDisplayName = targetPlugin?.let { it.i18n.name(it.manifest, language) } ?: id
            val dataBytesText = (selectedStorageUsage?.takeIf { selected == id }?.dataBytes ?: 0L).formatBytes()
            AlertDialog(
                onDismissRequest = { clearingStorageId = null },
                title = { Text(AppStrings.plugin_storage_clear_confirm_title) },
                text = {
                    Text(
                        AppStrings.plugin_storage_clear_confirm_message.format(
                            arg0 = pluginDisplayName,
                            arg1 = dataBytesText,
                        ),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            clearingStorageId = null
                            operation(id) {
                                val result = repository.clearStorageData(id, confirmed = true)
                                storageCoordinator.onExternalDataCleared(id, notifySync = result.hasPendingSyncChanges)
                                storageUsageRefreshTick++
                                snackbar.showSnackbar(AppStrings.plugin_storage_clear_success)
                            }
                        },
                    ) {
                        Text(AppStrings.plugin_storage_clear_action)
                    }
                },
                dismissButton = {
                    TextButton({ clearingStorageId = null }) { Text(AppStrings.ui_cancel) }
                },
            )
        }
        editingDirectories?.let { current ->
            PluginDirectoryRuleDialog(current.manifest, current.directoryGrants,
                availableSources = pluginDirectorySourceChoices(),
                displayName = current.i18n.name(current.manifest, language),
                onConfirm = { rules -> editingDirectories = null; operation(current.manifest.id) {
                    repository.setDirectoryGrants(current.manifest.id, rules, current.accessRevision)
                } }, onDismiss = { editingDirectories = null })
        }
        uninstall?.let { id ->
            AlertDialog(onDismissRequest = { uninstall = null }, title = { Text(AppStrings.plugin_uninstall) },
                text = { Text(AppStrings.plugin_uninstall_message) },
                confirmButton = { TextButton({ uninstall = null; operation(id) { repository.uninstall(id, true); runtime.clearLogs(id); selected = null } }) { Text(AppStrings.ui_confirm) } },
                dismissButton = { TextButton({ uninstall = null }) { Text(AppStrings.ui_cancel) } })
        }
        signerConflict?.let { conflict ->
            AlertDialog(
                onDismissRequest = { signerConflict = null },
                title = { Text(AppStrings.plugin_signer_mismatch_title) },
                text = {
                    SelectionContainer {
                        Text(conflict.message, Modifier.verticalScroll(rememberScrollState())
                            .semantics { liveRegion = LiveRegionMode.Assertive })
                    }
                },
                confirmButton = { TextButton({ signerConflict = null }) { Text(AppStrings.ui_close) } },
            )
        }
        if (selectingFile) PluginInstallFileDialog(onDismiss = { selectingFile = false }) { file ->
            selectingFile = false
            operation(installing = true) { install(readSelectedFile(file, 20L * 1024 * 1024)) }
        }
        if (selectingKey) PluginInstallFileDialog(
            onDismiss = { selectingKey = false; pendingPackage = null },
            extension = "fsplugin-key",
        ) { file ->
            selectingKey = false
            val bytes = pendingPackage
            pendingPackage = null
            if (bytes != null) operation(installing = true) {
                val key = readSelectedFile(file, 4096)
                try { if (repository.install(bytes, key)) snackbar.showSnackbar(AppStrings.plugin_install_success) }
                finally { key.fill(0) }
            }
        }
    }
}

internal fun pluginUsesTwoPanes(size: WindowSizeClass) = size != WindowSizeClass.Compact

internal enum class PluginManageStatusFilter {
    All,
    Enabled,
    Disabled,
    Attention,
}

internal enum class PluginManageLicensingFilter {
    All,
    Standalone,
    Online,
}

internal enum class PluginManageCapabilityFilter {
    ToolboxPage,
    FileAction,
}

internal enum class PluginManageSortOption {
    Default,
    NameAsc,
    NameDesc,
    AttentionFirst,
}

internal fun pluginFilterPermissionChipLabel(permission: String): String = when (permission) {
    "storage" -> AppStrings.plugin_filter_perm_storage
    "files.read" -> AppStrings.plugin_filter_perm_files_read
    "files.write" -> AppStrings.plugin_filter_perm_files_write
    "network" -> AppStrings.plugin_filter_perm_network
    "notifications" -> AppStrings.plugin_filter_perm_notifications
    "alarms" -> AppStrings.plugin_filter_perm_alarms
    "account.read" -> AppStrings.plugin_filter_perm_account
    else -> pluginPermissionLabel(permission)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PluginManageContent(
    plugins: List<InstalledPlugin>, selectedId: String?, logs: List<PluginLogEntry>, unavailable: String?,
    busy: Boolean, snackbar: SnackbarHostState,
    onSelect: (String?) -> Unit, onBack: () -> Unit, onInstall: () -> Unit,
    onEnabled: (String, Boolean) -> Unit, onPermission: (String, String, Boolean) -> Unit,
    onUninstall: (String) -> Unit, onClearLogs: () -> Unit,
    modifier: Modifier = Modifier, separatingPaneGap: Dp = 0.dp,
    onDevelopment: () -> Unit = {},
    onMarketplace: (() -> Unit)? = null,
    storageFailures: Map<String, String> = emptyMap(),
    recoveryErrors: Map<String, String> = emptyMap(),
    onDirectories: (String) -> Unit = {},
    language: String = "en",
    authorizationFailures: Map<String, PluginLicenseFailure> = emptyMap(),
    installAuthorizationFailure: PluginLicenseFailure? = null,
    onAuthorizationRecovery: ((String?, PluginAuthorizationRecovery) -> Unit)? = null,
    installationFailure: String? = null,
    autoSelectFirstOnTwoPanes: Boolean = false,
    storageUsages: Map<String, PluginStorageUsage> = emptyMap(),
    onClearStorage: ((String) -> Unit)? = null,
    onPartitions: ((String) -> Unit)? = null,
    onBrowserCopies: ((InstalledPlugin) -> Unit)? = null,
    onReport: ((InstalledPlugin) -> Unit)? = null,
    onSubscription: (InstalledPlugin, PluginSubscription, Boolean) -> Unit = { _, _, _ -> },
    onProviderDefault: (PluginProviderChoice, Boolean) -> Unit = { _, _ -> },
    onTargetEdit: (InstalledPlugin, PluginTarget, PluginTargetEdit) -> Unit = { _, _, _ -> },
) {
    val openHeadless = rememberPluginHeadlessEntry()
    var moreActions by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var storageDiagnostic by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var searchDraft by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf(PluginManageStatusFilter.All) }
    var licensingFilter by remember { mutableStateOf(PluginManageLicensingFilter.All) }
    var selectedCapabilities by remember { mutableStateOf(emptySet<PluginManageCapabilityFilter>()) }
    var selectedPermissions by remember { mutableStateOf(emptySet<String>()) }
    var sortOption by remember { mutableStateOf(PluginManageSortOption.Default) }

    fun hasPluginIssue(plugin: InstalledPlugin): Boolean {
        val id = plugin.manifest.id
        return authorizationFailures[id] != null ||
            storageFailures[id] != null ||
            recoveryErrors[id] != null ||
            plugin.incompatibleReason != null ||
            plugin.crashes.size >= 3
    }

    fun resetFilters() {
        searchQuery = ""
        searchDraft = ""
        statusFilter = PluginManageStatusFilter.All
        licensingFilter = PluginManageLicensingFilter.All
        selectedCapabilities = emptySet()
        selectedPermissions = emptySet()
        sortOption = PluginManageSortOption.Default
    }

    val failedRecords = storageFailures.filter { (id, _) -> id != "*" && plugins.none { it.manifest.id == id } }
    val hasListItems = plugins.isNotEmpty() || failedRecords.isNotEmpty()

    val activeFilterCount =
        (if (searchQuery.isNotBlank()) 1 else 0) +
            (if (statusFilter != PluginManageStatusFilter.All) 1 else 0) +
            (if (licensingFilter != PluginManageLicensingFilter.All) 1 else 0) +
            (if (selectedCapabilities.isNotEmpty()) 1 else 0) +
            (if (selectedPermissions.isNotEmpty()) 1 else 0) +
            (if (sortOption != PluginManageSortOption.Default) 1 else 0)
    val hasActiveFilter = activeFilterCount > 0
    val sheetActiveFilterCount =
        (if (searchDraft.isNotBlank() || searchQuery.isNotBlank()) 1 else 0) +
            (if (statusFilter != PluginManageStatusFilter.All) 1 else 0) +
            (if (licensingFilter != PluginManageLicensingFilter.All) 1 else 0) +
            (if (selectedCapabilities.isNotEmpty()) 1 else 0) +
            (if (selectedPermissions.isNotEmpty()) 1 else 0) +
            (if (sortOption != PluginManageSortOption.Default) 1 else 0)

    val trimmedQuery = searchQuery.trim()
    val filteredPlugins = plugins
        .asSequence()
        .filter { plugin ->
            when (statusFilter) {
                PluginManageStatusFilter.All -> true
                PluginManageStatusFilter.Enabled -> plugin.enabled && !hasPluginIssue(plugin)
                PluginManageStatusFilter.Disabled -> !plugin.enabled && !hasPluginIssue(plugin)
                PluginManageStatusFilter.Attention -> hasPluginIssue(plugin)
            }
        }
        .filter { plugin ->
            when (licensingFilter) {
                PluginManageLicensingFilter.All -> true
                PluginManageLicensingFilter.Standalone -> plugin.manifest.licensing.mode == "standalone"
                PluginManageLicensingFilter.Online -> plugin.manifest.licensing.mode == "account-online"
            }
        }
        .filter { plugin ->
            selectedCapabilities.all { capability ->
                when (capability) {
                    PluginManageCapabilityFilter.ToolboxPage -> plugin.manifest.contributes.toolboxPages.isNotEmpty()
                    PluginManageCapabilityFilter.FileAction -> plugin.manifest.contributes.fileActions.isNotEmpty()
                }
            }
        }
        .filter { plugin ->
            selectedPermissions.isEmpty() || selectedPermissions.any { it in plugin.manifest.permissions }
        }
        .filter { plugin ->
            if (trimmedQuery.isEmpty()) {
                true
            } else {
                val displayName = plugin.i18n.name(plugin.manifest, language)
                val description = plugin.i18n.description(plugin.manifest, language).orEmpty()
                displayName.contains(trimmedQuery, ignoreCase = true) ||
                    plugin.manifest.id.contains(trimmedQuery, ignoreCase = true) ||
                    description.contains(trimmedQuery, ignoreCase = true)
            }
        }
        .toList()
        .let { list ->
            when (sortOption) {
                PluginManageSortOption.Default -> list
                PluginManageSortOption.NameAsc -> list.sortedBy { it.i18n.name(it.manifest, language).lowercase() }
                PluginManageSortOption.NameDesc -> list.sortedByDescending { it.i18n.name(it.manifest, language).lowercase() }
                PluginManageSortOption.AttentionFirst -> list.sortedWith(
                    compareByDescending<InstalledPlugin> { hasPluginIssue(it) }
                        .thenByDescending { it.enabled }
                        .thenBy { it.i18n.name(it.manifest, language).lowercase() }
                )
            }
        }

    val filteredFailedRecords = failedRecords.filter { (id, reason) ->
        val statusMatches = statusFilter == PluginManageStatusFilter.All || statusFilter == PluginManageStatusFilter.Attention
        val capabilityMatches = licensingFilter == PluginManageLicensingFilter.All &&
            selectedCapabilities.isEmpty() &&
            selectedPermissions.isEmpty()
        val queryMatches = trimmedQuery.isEmpty() ||
            id.contains(trimmedQuery, ignoreCase = true) ||
            reason.contains(trimmedQuery, ignoreCase = true)
        statusMatches && capabilityMatches && queryMatches
    }

    val storageMessage = when {
        unavailable != null && hasListItems -> AppStrings.plugin_unavailable
        storageFailures[selectedId] != null -> "${AppStrings.plugin_storage_verification_failed}\n${AppStrings.plugin_storage_reinstall_hint}"
        else -> null
    }
    LaunchedEffect(storageMessage) {
        storageMessage?.let { snackbar.showSnackbar(it, withDismissAction = true) }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val size = calculateWindowSizeClass(maxWidth, maxHeight)
        val twoPanes = pluginUsesTwoPanes(size)
        val selected = filteredPlugins.firstOrNull { it.manifest.id == selectedId }
            ?: plugins.firstOrNull { it.manifest.id == selectedId && !hasActiveFilter }
        val firstPluginId = filteredPlugins.firstOrNull()?.manifest?.id
        LaunchedEffect(autoSelectFirstOnTwoPanes, twoPanes, firstPluginId, selected) {
            if (autoSelectFirstOnTwoPanes && twoPanes && selected == null && firstPluginId != null) {
                onSelect(firstPluginId)
            }
        }
        AppScaffold(topBar = {
            TopAppBar(title = { Text(AppStrings.plugin_title) }, navigationIcon = {
                IconButton({ if (!twoPanes && selected != null) onSelect(null) else onBack() }) {
                    Icon(Icons.AutoMirrored.Default.ArrowBack, AppStrings.plugin_back)
                }
            }, actions = {
                if (hasListItems || hasActiveFilter) {
                    if (hasActiveFilter) {
                        FilledTonalIconButton(
                            onClick = {
                                searchDraft = searchQuery
                                showFilterSheet = true
                            },
                            modifier = Modifier.testTag("plugin-filter-button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = AppStrings.plugin_filter_action_active.format(
                                    arg0 = activeFilterCount.toString(),
                                ),
                            )
                        }
                    } else {
                        IconButton(
                            onClick = {
                                searchDraft = searchQuery
                                showFilterSheet = true
                            },
                            modifier = Modifier.testTag("plugin-filter-button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = AppStrings.plugin_filter_action,
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                }
                onMarketplace?.let { openMarketplace ->
                    FilledTonalButton(
                        onClick = openMarketplace,
                        shapes = ButtonDefaults.shapes(),
                        colors = if (hasListItems) {
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("plugin-open-marketplace"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Storefront,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = AppStrings.ui_plug_market,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Box {
                    IconButton({ moreActions = true }) { Icon(Icons.Default.MoreVert, AppStrings.ui_more_actions) }
                    DropdownMenu(expanded = moreActions, onDismissRequest = { moreActions = false }) {
                        DropdownMenuItem(
                            text = { Text(AppStrings.plugin_install) },
                            leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null) },
                            enabled = !busy && unavailable == null,
                            onClick = { moreActions = false; onInstall() },
                        )
                        DropdownMenuItem(
                            text = { Text(AppStrings.plugin_dev_title) },
                            leadingIcon = { Icon(Icons.Outlined.Code, contentDescription = null) },
                            onClick = { moreActions = false; onDevelopment() },
                        )
                        if (openHeadless != null) DropdownMenuItem(
                            text = { Text(AppStrings.plugin_headless_title) },
                            leadingIcon = { Icon(Icons.Outlined.Terminal, contentDescription = null) },
                            modifier = Modifier.testTag("plugin-headless-open"),
                            onClick = { moreActions = false; openHeadless() },
                        )
                        if (unavailable != null && hasListItems) {
                            DropdownMenuItem(
                                text = { Text(AppStrings.ui_view_details) },
                                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                onClick = { moreActions = false; storageDiagnostic = unavailable },
                            )
                        }
                    }
                }
            })
        }, snackbarHost = { SnackbarHost(snackbar, Modifier.testTag("plugin-manage-snackbar")) }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                installAuthorizationFailure?.let { reason ->
                    PluginAuthorizationFeedback(reason, Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        onRecover = onAuthorizationRecovery?.let { recover -> { recover(null, it) } })
                }
                installationFailure?.let { message ->
                    StatusWidget(AppStrings.plugin_license_install_failed,
                        modifier = Modifier.testTag("plugin-installation-failure").heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        supportingText = message, actionLabel = AppStrings.plugin_install, onAction = onInstall,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        liveRegionMode = LiveRegionMode.Assertive,
                    ) { Icon(Icons.Outlined.Info, null, Modifier.size(StatusWidgetDefaults.VisualSize)) }
                }
                if (!hasListItems) {
                    val emptyState = if (unavailable != null) {
                        PageViewState.Error(PageErrorState(PageErrorType.General, AppStrings.plugin_unavailable))
                    } else {
                        PageViewState.Empty(if (onMarketplace != null) AppStrings.plugin_empty else AppStrings.plugin_empty_local)
                    }
                    PageStateLayout(
                        state = emptyState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        error = { state ->
                            ErrorBase(
                                text = state.message ?: AppStrings.plugin_unavailable,
                                actionLabel = AppStrings.ui_view_details,
                                onAction = { storageDiagnostic = unavailable },
                            )
                        },
                        empty = { message ->
                            PluginEmptyState(
                                message = message ?: if (onMarketplace != null) AppStrings.plugin_empty else AppStrings.plugin_empty_local,
                                busy = busy,
                                onMarketplace = onMarketplace,
                                onInstall = onInstall,
                            )
                        },
                    ) {}
                } else {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        if (twoPanes || selected == null) {
                            val listModifier = if (twoPanes) {
                                Modifier.width(if (size == WindowSizeClass.Medium) 260.dp else 320.dp).fillMaxHeight()
                            } else {
                                Modifier.fillMaxSize()
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                modifier = listModifier,
                            ) {
                                if (filteredPlugins.isEmpty() && filteredFailedRecords.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(24.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Text(
                                                text = AppStrings.plugin_filter_empty,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center,
                                            )
                                            OutlinedButton(
                                                onClick = ::resetFilters,
                                                shapes = ButtonDefaults.shapes(),
                                            ) {
                                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(AppStrings.ui_reset)
                                            }
                                        }
                                    }
                                } else {
                                    LazyColumn(
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        items(filteredPlugins, key = { it.manifest.id }) { plugin ->
                                            val isSelected = selected?.manifest?.id == plugin.manifest.id
                                            Surface(
                                                color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                                shape = MaterialTheme.shapes.medium,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(MaterialTheme.shapes.medium)
                                                    .clickable { onSelect(plugin.manifest.id) }
                                                    .semantics { this.selected = isSelected },
                                            ) {
                                                ListItem(
                                                    headlineContent = {
                                                        Text(
                                                            text = plugin.i18n.name(plugin.manifest, language),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    },
                                                    supportingContent = {
                                                        Text(
                                                            text = authorizationFailures[plugin.manifest.id]?.let { pluginAuthorizationMessage(it).title }
                                                                ?: storageFailures[plugin.manifest.id]?.let { AppStrings.plugin_storage_verification_failed }
                                                                ?: recoveryErrors[plugin.manifest.id]
                                                                ?: plugin.incompatibleReason
                                                                ?: "${plugin.manifest.version} · ${if (plugin.enabled) AppStrings.plugin_enabled else if (plugin.crashes.size >= 3) AppStrings.plugin_auto_disabled else AppStrings.plugin_disabled}",
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    },
                                                    trailingContent = {
                                                        if (authorizationFailures[plugin.manifest.id] != null) {
                                                            TextButton({ onSelect(plugin.manifest.id) }) { Text(AppStrings.ui_view_details) }
                                                        }
                                                    },
                                                    leadingContent = {
                                                        PluginContainerPackageIcon(
                                                            plugin = plugin,
                                                            name = plugin.manifest.icon,
                                                            containerSize = 40.dp,
                                                            fallbackIconSize = 24.dp,
                                                            fallbackShape = MaterialTheme.shapes.small,
                                                            fallbackContainerColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                                                            fallbackTint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                                                            modifier = Modifier.testTag("plugin-list-icon-${plugin.manifest.id}"),
                                                        )
                                                    },
                                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                                )
                                            }
                                        }
                                        items(filteredFailedRecords.entries.toList(), key = { it.key }) { (id, reason) ->
                                            Surface(
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                shape = MaterialTheme.shapes.medium,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("plugin-failed-$id")
                                                    .semantics { liveRegion = LiveRegionMode.Assertive },
                                            ) {
                                                ListItem(
                                                    headlineContent = { Text(id) },
                                                    supportingContent = {
                                                        Column {
                                                            Text(AppStrings.plugin_storage_verification_failed)
                                                            FlowRow {
                                                                TextButton({ storageDiagnostic = reason }) { Text(AppStrings.ui_view_details) }
                                                                TextButton({ onUninstall(id) }, enabled = !busy && unavailable == null) {
                                                                    Text(AppStrings.plugin_uninstall)
                                                                }
                                                            }
                                                        }
                                                    },
                                                    leadingContent = { Icon(Icons.Outlined.Info, null) },
                                                    colors = ListItemDefaults.colors(
                                                        containerColor = Color.Transparent,
                                                        headlineColor = MaterialTheme.colorScheme.onErrorContainer,
                                                        supportingColor = MaterialTheme.colorScheme.onErrorContainer,
                                                        leadingIconColor = MaterialTheme.colorScheme.onErrorContainer,
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (twoPanes) {
                            if (separatingPaneGap > 0.dp) {
                                Spacer(Modifier.width(separatingPaneGap))
                            } else {
                                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            }
                        }
                        if (twoPanes || selected != null) {
                            PageStateLayout(
                                state = if (selected == null) PageViewState.Empty(AppStrings.plugin_select) else PageViewState.Content,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                empty = { message ->
                                    Column(
                                        modifier = Modifier.padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Extension,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                            modifier = Modifier.size(40.dp),
                                        )
                                        Text(
                                            text = message ?: AppStrings.plugin_select,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                },
                            ) {
                                selected?.let {
                                    PluginDetails(
                                        it,
                                        logs,
                                        busy,
                                        onEnabled,
                                        onPermission,
                                        onUninstall,
                                        onClearLogs,
                                        Modifier.fillMaxSize(),
                                        onDirectories,
                                        language,
                                        authorizationFailures[it.manifest.id],
                                        onAuthorizationRecovery?.let { recover -> { recovery -> recover(it.manifest.id, recovery) } },
                                        storageFailures[it.manifest.id],
                                        storageUsage = storageUsages[it.manifest.id],
                                        onClearStorage = onClearStorage,
                                        onPartitions = onPartitions,
                                        onBrowserCopies = onBrowserCopies,
                                        onReport = onReport,
                                        onSubscription = onSubscription,
                                        onProviderDefault = onProviderDefault,
                                        onTargetEdit = onTargetEdit,
                                        onViewStorageDiagnostic = { storageDiagnostic = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showFilterSheet) {
                PluginManageFilterSheet(
                    activeFilterCount = sheetActiveFilterCount,
                    searchDraft = searchDraft,
                    onSearchDraftChange = { searchDraft = it },
                    statusFilter = statusFilter,
                    onStatusFilterChange = { statusFilter = it },
                    licensingFilter = licensingFilter,
                    onLicensingFilterChange = { licensingFilter = it },
                    selectedCapabilities = selectedCapabilities,
                    onToggleCapability = { capability ->
                        selectedCapabilities = if (capability in selectedCapabilities) {
                            selectedCapabilities - capability
                        } else {
                            selectedCapabilities + capability
                        }
                    },
                    selectedPermissions = selectedPermissions,
                    onTogglePermission = { permission ->
                        selectedPermissions = if (permission in selectedPermissions) {
                            selectedPermissions - permission
                        } else {
                            selectedPermissions + permission
                        }
                    },
                    sortOption = sortOption,
                    onSortOptionChange = { sortOption = it },
                    onReset = ::resetFilters,
                    onApply = {
                        searchQuery = searchDraft.trim()
                        showFilterSheet = false
                    },
                    onDismiss = { showFilterSheet = false },
                )
            }
        }
    }
    storageDiagnostic?.let { reason ->
        AlertDialog(
            onDismissRequest = { storageDiagnostic = null },
            title = { Text(AppStrings.ui_details) },
            text = {
                SelectionContainer {
                    Text(reason, Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).testTag("plugin-storage-diagnostic"))
                }
            },
            confirmButton = { TextButton({ storageDiagnostic = null }) { Text(AppStrings.ui_close) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PluginManageFilterSheet(
    activeFilterCount: Int,
    searchDraft: String,
    onSearchDraftChange: (String) -> Unit,
    statusFilter: PluginManageStatusFilter,
    onStatusFilterChange: (PluginManageStatusFilter) -> Unit,
    licensingFilter: PluginManageLicensingFilter,
    onLicensingFilterChange: (PluginManageLicensingFilter) -> Unit,
    selectedCapabilities: Set<PluginManageCapabilityFilter>,
    onToggleCapability: (PluginManageCapabilityFilter) -> Unit,
    selectedPermissions: Set<String>,
    onTogglePermission: (String) -> Unit,
    sortOption: PluginManageSortOption,
    onSortOptionChange: (PluginManageSortOption) -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        modifier = Modifier.testTag("plugin-filter-sheet"),
    ) {
        FilterSheetFrame(
            activeFilterCount = activeFilterCount,
            searchQuery = searchDraft,
            onSearchQueryChange = onSearchDraftChange,
            searchPlaceholder = AppStrings.plugin_filter_search_placeholder,
            onReset = onReset,
            onApply = onApply,
        ) {
            FilterSectionCard(
                title = AppStrings.plugin_filter_status,
                icon = Icons.Default.Tune,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        PluginManageStatusFilter.All to AppStrings.ui_all,
                        PluginManageStatusFilter.Enabled to AppStrings.plugin_enabled,
                        PluginManageStatusFilter.Disabled to AppStrings.plugin_disabled,
                        PluginManageStatusFilter.Attention to AppStrings.plugin_filter_status_attention,
                    ).forEach { (option, label) ->
                        FilterOptionChip(
                            selected = statusFilter == option,
                            label = label,
                            onClick = { onStatusFilterChange(option) },
                        )
                    }
                }
            }

            FilterSectionCard(
                title = AppStrings.plugin_filter_licensing,
                icon = Icons.Default.VerifiedUser,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        PluginManageLicensingFilter.All to AppStrings.ui_all,
                        PluginManageLicensingFilter.Standalone to AppStrings.plugin_filter_licensing_standalone,
                        PluginManageLicensingFilter.Online to AppStrings.plugin_filter_licensing_online,
                    ).forEach { (option, label) ->
                        FilterOptionChip(
                            selected = licensingFilter == option,
                            label = label,
                            onClick = { onLicensingFilterChange(option) },
                        )
                    }
                }
            }

            FilterSectionCard(
                title = AppStrings.plugin_filter_capabilities,
                icon = Icons.Outlined.Extension,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterOptionChip(
                        selected = selectedCapabilities.isEmpty(),
                        label = AppStrings.ui_all,
                        onClick = {
                            selectedCapabilities.toList().forEach(onToggleCapability)
                        },
                    )
                    FilterOptionChip(
                        selected = PluginManageCapabilityFilter.ToolboxPage in selectedCapabilities,
                        label = AppStrings.plugin_pages,
                        onClick = { onToggleCapability(PluginManageCapabilityFilter.ToolboxPage) },
                    )
                    FilterOptionChip(
                        selected = PluginManageCapabilityFilter.FileAction in selectedCapabilities,
                        label = AppStrings.plugin_actions,
                        onClick = { onToggleCapability(PluginManageCapabilityFilter.FileAction) },
                    )
                }
            }

            FilterSectionCard(
                title = AppStrings.plugin_permissions,
                icon = Icons.Default.Security,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterOptionChip(
                        selected = selectedPermissions.isEmpty(),
                        label = AppStrings.ui_all,
                        onClick = {
                            selectedPermissions.toList().forEach(onTogglePermission)
                        },
                    )
                    PLUGIN_PERMISSIONS.forEach { permission ->
                        FilterOptionChip(
                            selected = permission in selectedPermissions,
                            label = pluginFilterPermissionChipLabel(permission),
                            onClick = { onTogglePermission(permission) },
                        )
                    }
                }
            }

            FilterSectionCard(
                title = AppStrings.ui_sort,
                icon = Icons.AutoMirrored.Filled.Sort,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        PluginManageSortOption.Default to AppStrings.toolbox_sort_default,
                        PluginManageSortOption.NameAsc to AppStrings.plugin_filter_sort_name_asc,
                        PluginManageSortOption.NameDesc to AppStrings.plugin_filter_sort_name_desc,
                        PluginManageSortOption.AttentionFirst to AppStrings.plugin_filter_sort_attention,
                    ).forEach { (option, label) ->
                        FilterOptionChip(
                            selected = sortOption == option,
                            label = label,
                            onClick = { onSortOptionChange(option) },
                        )
                    }
                }
            }
        }
    }
}

private fun pluginGroupedCardShape(index: Int, count: Int): RoundedCornerShape {
    val corner = 16.dp
    return when {
        count <= 1 -> RoundedCornerShape(corner)
        index == 0 -> RoundedCornerShape(topStart = corner, topEnd = corner)
        index == count - 1 -> RoundedCornerShape(bottomStart = corner, bottomEnd = corner)
        else -> RoundedCornerShape(0.dp)
    }
}

@Composable
private fun PluginDetailSectionHeader(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (badgeText != null) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(
                    text = badgeText,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
private fun PluginStorageMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                color = if (emphasized) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PluginEnabledStatusCard(
    plugin: InstalledPlugin,
    busy: Boolean,
    storageFailure: String?,
    authorizationFailure: PluginLicenseFailure?,
    onEnabled: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    showReadyHintWhenHealthy: Boolean = false,
    includeOnlineConditions: Boolean = false,
) {
    val manifest = plugin.manifest
    val statusText = authorizationFailure?.let { pluginAuthorizationMessage(it).title }
        ?: plugin.incompatibleReason
        ?: when {
            !plugin.enabled -> AppStrings.plugin_disabled
            manifest.licensing.mode == "account-online" -> AppStrings.plugin_license_enabled_intent
            showReadyHintWhenHealthy -> AppStrings.plugin_enabled_ready_hint
            else -> null
        }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = AppStrings.plugin_enabled,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    statusText?.let { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = plugin.enabled,
                    onCheckedChange = { onEnabled(manifest.id, it) },
                    enabled = !busy && storageFailure == null && plugin.incompatibleReason == null,
                )
            }
            if (includeOnlineConditions && manifest.licensing.mode == "account-online") {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp).size(18.dp),
                    )
                    Text(
                        text = AppStrings.plugin_license_online_conditions,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginStorageUsageSection(
    pluginId: String,
    usage: PluginStorageUsage,
    busy: Boolean,
    storageFailure: String?,
    onClearStorage: ((String) -> Unit)?,
    onPartitions: ((String) -> Unit)?,
    isNarrowDetail: Boolean,
    modifier: Modifier = Modifier,
    fillCardHeight: Boolean = false,
) {
    val canClearData = !busy && storageFailure == null && onClearStorage != null && usage.dataBytes > 0L
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PluginDetailSectionHeader(
            title = AppStrings.plugin_storage_section_title,
            icon = Icons.Outlined.Storage,
            trailing = if (onClearStorage != null) {
                {
                    FilledTonalButton(
                        onClick = { onClearStorage(pluginId) },
                        enabled = canClearData,
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(32.dp)
                            .testTag("plugin-clear-storage-button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CleaningServices,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = AppStrings.plugin_storage_clear_action,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            } else {
                null
            },
        )
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillCardHeight) Modifier.weight(1f) else Modifier)
                .testTag("plugin-storage-card"),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (isNarrowDetail) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PluginStorageMetricTile(
                            label = AppStrings.plugin_storage_total,
                            value = usage.totalBytes.formatBytes(),
                            emphasized = true,
                            modifier = Modifier.fillMaxWidth().testTag("plugin-storage-total"),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PluginStorageMetricTile(
                                label = AppStrings.plugin_storage_package,
                                value = usage.packageBytes.formatBytes(),
                                modifier = Modifier.weight(1f).testTag("plugin-storage-package"),
                            )
                            PluginStorageMetricTile(
                                label = AppStrings.plugin_storage_data,
                                value = usage.dataBytes.formatBytes(),
                                emphasized = usage.dataBytes > 0L,
                                modifier = Modifier.weight(1f).testTag("plugin-storage-data"),
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PluginStorageMetricTile(
                            label = AppStrings.plugin_storage_total,
                            value = usage.totalBytes.formatBytes(),
                            emphasized = true,
                            modifier = Modifier.weight(1f).testTag("plugin-storage-total"),
                        )
                        PluginStorageMetricTile(
                            label = AppStrings.plugin_storage_package,
                            value = usage.packageBytes.formatBytes(),
                            modifier = Modifier.weight(1f).testTag("plugin-storage-package"),
                        )
                        PluginStorageMetricTile(
                            label = AppStrings.plugin_storage_data,
                            value = usage.dataBytes.formatBytes(),
                            emphasized = usage.dataBytes > 0L,
                            modifier = Modifier.weight(1f).testTag("plugin-storage-data"),
                        )
                    }
                }
                if (onPartitions != null) {
                    TextButton(onClick = { onPartitions(pluginId) }, enabled = !busy && storageFailure == null,
                        modifier = Modifier.testTag("plugin-partition-manager")) { Text(AppStrings.plugin_partition_title) }
                }
                Text(
                    text = if (usage.dataBytes > 0L) {
                        AppStrings.plugin_storage_clear_hint
                    } else {
                        AppStrings.plugin_storage_clear_empty_hint
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun PluginPermissionRowContent(
    permission: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) = PluginAccessRow(pluginPermissionLabel(permission), checked, enabled, onToggle, modifier)

@Composable
private fun PluginAccessRow(label: String, checked: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(checked, enabled, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = onToggle)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

private fun targetLabel(point: String): String? = when (point) {
    "file.contextMenu" -> AppStrings.ui_file_menu
    "directory.contextMenu" -> AppStrings.ui_folder_menu
    "file.openWith" -> AppStrings.ui_open_method
    "file.toolbar" -> AppStrings.plugin_file_toolbar
    "file.preview" -> AppStrings.plugin_file_preview
    "file.details" -> AppStrings.ui_file_details
    "navigation.items" -> AppStrings.plugin_navigation_items
    "settings.pages" -> AppStrings.settings_title
    "toolbox.pages" -> AppStrings.ui_toolbox
    "commands" -> AppStrings.plugin_command_search
    "shortcuts" -> AppStrings.plugin_shortcuts
    else -> null
}

@Composable
internal fun PluginExtensionPreferences(
    plugin: InstalledPlugin,
    enabled: Boolean,
    onSubscription: (InstalledPlugin, PluginSubscription, Boolean) -> Unit,
    onProviderDefault: (PluginProviderChoice, Boolean) -> Unit,
    language: String = "en",
    onTargetEdit: (InstalledPlugin, PluginTarget, PluginTargetEdit) -> Unit = { _, _, _ -> },
) {
    val contributions = plugin.manifest.contributes
    val groups = plugin.extensions.orderedTargets.groupBy { it.point }
    for ((point, targets) in groups) {
        val title = targetLabel(point) ?: continue
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (point == "shortcuts") Text(AppStrings.plugin_shortcuts_hint, style = MaterialTheme.typography.bodyMedium)
        targets.forEachIndexed { index, target ->
            val name = plugin.extensions.title(target, language)
            val label = target.shortcut?.let { "$name · $it" } ?: name
            val visible = if (target.shortcut != null) target.id in plugin.enabledShortcuts else target.id !in plugin.hiddenTargets
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PluginAccessRow(label, visible, enabled, { show ->
                    onTargetEdit(plugin, target, if (show) PluginTargetEdit.Show else PluginTargetEdit.Hide)
                }, Modifier.weight(1f))
                if (targets.size > 1) {
                    IconButton(enabled = enabled && index > 0,
                        onClick = { onTargetEdit(plugin, target, PluginTargetEdit.MoveUp) }) {
                        Icon(Icons.Filled.KeyboardArrowUp, AppStrings.plugin_target_move_up.format(arg0 = label))
                    }
                    IconButton(enabled = enabled && index < targets.lastIndex,
                        onClick = { onTargetEdit(plugin, target, PluginTargetEdit.MoveDown) }) {
                        Icon(Icons.Filled.KeyboardArrowDown, AppStrings.plugin_target_move_down.format(arg0 = label))
                    }
                }
            }
        }
    }
    if (contributions.subscriptions.isNotEmpty()) {
        Text(AppStrings.plugin_scope_subscriptions, style = MaterialTheme.typography.titleSmall)
        for (subscription in contributions.subscriptions) {
            val allowed = plugin.grants.containsAll(subscription.requiredPermissions)
            PluginAccessRow(
                label = "${subscription.event} · ${subscription.command}",
                checked = plugin.enabled && allowed && subscription.id !in plugin.disabledSubscriptions,
                enabled = enabled && plugin.enabled && allowed,
                onToggle = { onSubscription(plugin, subscription, it) },
            )
        }
    }
    if (contributions.providers.isNotEmpty()) {
        Text(AppStrings.plugin_provider_defaults, style = MaterialTheme.typography.titleSmall)
        Text(AppStrings.plugin_provider_default_hint, style = MaterialTheme.typography.bodyMedium)
        for (provider in contributions.providers) {
            val choice = plugin.extensions.providerChoices.firstOrNull { it.provider == provider }
            PluginAccessRow(
                label = "${provider.kind} · ${provider.id} · ${provider.version}",
                checked = choice?.isDefault == true,
                enabled = enabled && choice != null,
                onToggle = { if (choice != null) onProviderDefault(choice, it) },
            )
        }
    }
}

@Composable
private fun PluginContributionItemRow(
    plugin: InstalledPlugin,
    iconPath: String?,
    title: String,
    subtitle: String,
    iconContainerColor: Color,
    iconTint: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PluginContainerPackageIcon(
            plugin = plugin,
            name = iconPath,
            containerSize = 34.dp,
            fallbackIconSize = 18.dp,
            fallbackShape = RoundedCornerShape(10.dp),
            fallbackContainerColor = iconContainerColor,
            fallbackTint = iconTint,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PluginContributionSubheader(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginDetails(
    plugin: InstalledPlugin,
    logs: List<PluginLogEntry>,
    busy: Boolean,
    onEnabled: (String, Boolean) -> Unit,
    onPermission: (String, String, Boolean) -> Unit,
    onUninstall: (String) -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
    onDirectories: (String) -> Unit = {},
    language: String = "en",
    authorizationFailure: PluginLicenseFailure? = null,
    onAuthorizationRecovery: ((PluginAuthorizationRecovery) -> Unit)? = null,
    storageFailure: String? = null,
    storageUsage: PluginStorageUsage? = null,
    onClearStorage: ((String) -> Unit)? = null,
    onPartitions: ((String) -> Unit)? = null,
    onBrowserCopies: ((InstalledPlugin) -> Unit)? = null,
    onReport: ((InstalledPlugin) -> Unit)? = null,
    onSubscription: (InstalledPlugin, PluginSubscription, Boolean) -> Unit,
    onProviderDefault: (PluginProviderChoice, Boolean) -> Unit,
    onTargetEdit: (InstalledPlugin, PluginTarget, PluginTargetEdit) -> Unit,
    onViewStorageDiagnostic: (String) -> Unit,
) {
    val manifest = plugin.manifest
    var level by remember(manifest.id) { mutableStateOf<String?>(null) }
    // 文档目录并行加载；无公开文档、请求失败或离线时不显示按钮，也不阻塞详情页。
    val hasDocs = proPluginHasDocs(manifest.id)
    val docsRoute = remember(manifest.id, hasDocs) { if (hasDocs) proPluginDocsScreen(manifest.id) else null }
    val navigator = LocalAppNavigator.current
    val visibleLogs = logs.filter { level == null || it.level == level }
    val permissionsList = remember(manifest.permissions) { manifest.permissions.toList() }
    val grantedPermissionCount = remember(manifest.permissions, plugin.grants) {
        manifest.permissions.count { it in plugin.grants }
    }
    val hasScopeSection = manifest.requestsDirectoryAccess || "network" in manifest.permissions
    val showStorageSection = storageUsage != null || onClearStorage != null
    val resolvedUsage = storageUsage ?: PluginStorageUsage(packageBytes = 0L, dataBytes = 0L)
    val toolboxPages = manifest.contributes.toolboxPages
    val fileActions = manifest.contributes.fileActions

    BoxWithConstraints(modifier) {
        val horizontalPadding = if (maxWidth >= 600.dp) 24.dp else 16.dp
        val isNarrowDetail = maxWidth < 460.dp
        val isWideDetail = maxWidth >= 820.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("plugin-details-list"),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = horizontalPadding,
                top = 18.dp,
                bottom = 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            item("identity") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PluginContainerPackageIcon(
                            plugin = plugin,
                            name = manifest.icon,
                            containerSize = 52.dp,
                            fallbackIconSize = 28.dp,
                            fallbackShape = RoundedCornerShape(14.dp),
                            fallbackContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            fallbackTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.testTag("plugin-detail-header-icon"),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = plugin.i18n.name(manifest, language),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "${manifest.id} · ${manifest.version}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!isNarrowDetail) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (docsRoute != null) {
                                    OutlinedButton(
                                        onClick = { navigator?.push(docsRoute) },
                                        enabled = !busy,
                                        shapes = ButtonDefaults.shapes(),
                                        modifier = Modifier.testTag("plugin-docs-button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Info,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(AppStrings.marketplace_docs_open)
                                    }
                                }
                                if (onReport != null) {
                                    OutlinedButton(
                                        onClick = { onReport(plugin) },
                                        enabled = !busy,
                                        shapes = ButtonDefaults.shapes(),
                                        modifier = Modifier.testTag("plugin-report-button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Flag,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(AppStrings.marketplace_report)
                                    }
                                }
                                OutlinedButton(
                                    onClick = { onUninstall(manifest.id) },
                                    enabled = !busy,
                                    shapes = ButtonDefaults.shapes(),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(AppStrings.plugin_uninstall)
                                }
                            }
                        }
                    }
                    plugin.i18n.description(manifest, language)?.takeIf { it.isNotBlank() }?.let { description ->
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (isNarrowDetail) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (docsRoute != null) {
                                OutlinedButton(
                                    onClick = { navigator?.push(docsRoute) },
                                    enabled = !busy,
                                    shapes = ButtonDefaults.shapes(),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier.testTag("plugin-docs-button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Info,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(AppStrings.marketplace_docs_open)
                                }
                            }
                            OutlinedButton(
                                onClick = { onUninstall(manifest.id) },
                                enabled = !busy,
                                shapes = ButtonDefaults.shapes(),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(AppStrings.plugin_uninstall)
                            }
                            if (onReport != null) {
                                OutlinedButton(
                                    onClick = { onReport(plugin) },
                                    enabled = !busy,
                                    shapes = ButtonDefaults.shapes(),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier.testTag("plugin-report-button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Flag,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(AppStrings.marketplace_report)
                                }
                            }
                        }
                    }
                    if (onBrowserCopies != null && storageFailure == null && authorizationFailure == null &&
                        plugin.canOpenBrowserCopies()) {
                        OutlinedButton(
                            onClick = { onBrowserCopies(plugin) },
                            enabled = !busy,
                            modifier = Modifier.testTag("plugin-browser-copies"),
                        ) { Text(AppStrings.plugin_browser_copies_choose) }
                    }
                }
            }

            if (isWideDetail && showStorageSection) {
                storageFailure?.let { reason ->
                    item("storage-failure") {
                        PluginStorageWarning(Modifier.fillMaxWidth().padding(top = 14.dp)) { onViewStorageDiagnostic(reason) }
                    }
                }

                authorizationFailure?.let { reason ->
                    item("authorization") {
                        Box(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                            PluginAuthorizationFeedback(
                                reason,
                                onRecover = onAuthorizationRecovery,
                                pluginName = plugin.i18n.name(manifest, language),
                            )
                        }
                    }
                }

                item("overview-row") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 20.dp)
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PluginDetailSectionHeader(
                                title = AppStrings.plugin_filter_status,
                                icon = Icons.Default.Tune,
                            )
                            PluginEnabledStatusCard(
                                plugin = plugin,
                                busy = busy,
                                storageFailure = storageFailure,
                                authorizationFailure = authorizationFailure,
                                onEnabled = onEnabled,
                                showReadyHintWhenHealthy = true,
                                includeOnlineConditions = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        PluginStorageUsageSection(
                            pluginId = manifest.id,
                            usage = resolvedUsage,
                            busy = busy,
                            storageFailure = storageFailure,
                            onClearStorage = onClearStorage,
                            onPartitions = onPartitions,
                            isNarrowDetail = false,
                            fillCardHeight = true,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            } else {
                item("enabled-switch") {
                    Box(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                        PluginEnabledStatusCard(
                            plugin = plugin,
                            busy = busy,
                            storageFailure = storageFailure,
                            authorizationFailure = authorizationFailure,
                            onEnabled = onEnabled,
                            showReadyHintWhenHealthy = isWideDetail,
                            includeOnlineConditions = false,
                        )
                    }
                }

                storageFailure?.let { reason ->
                    item("storage-failure") {
                        PluginStorageWarning(Modifier.fillMaxWidth().padding(top = 12.dp)) { onViewStorageDiagnostic(reason) }
                    }
                }

                authorizationFailure?.let { reason ->
                    item("authorization") {
                        Box(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            PluginAuthorizationFeedback(
                                reason,
                                onRecover = onAuthorizationRecovery,
                                pluginName = plugin.i18n.name(manifest, language),
                            )
                        }
                    }
                }

                if (manifest.licensing.mode == "account-online") {
                    item("online-conditions") {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.VerifiedUser,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 2.dp).size(18.dp),
                                )
                                Text(
                                    text = AppStrings.plugin_license_online_conditions,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (showStorageSection) {
                    item("storage-usage") {
                        PluginStorageUsageSection(
                            pluginId = manifest.id,
                            usage = resolvedUsage,
                            busy = busy,
                            storageFailure = storageFailure,
                            onClearStorage = onClearStorage,
                            onPartitions = onPartitions,
                            isNarrowDetail = isNarrowDetail,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 20.dp),
                        )
                    }
                }
            }

            if (permissionsList.isNotEmpty()) {
                if (isWideDetail && hasScopeSection) {
                    item("permissions-scope-row") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 22.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(
                                modifier = Modifier.weight(1.08f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                PluginDetailSectionHeader(
                                    title = AppStrings.plugin_permissions,
                                    icon = Icons.Default.Security,
                                    badgeText = AppStrings.plugin_permissions_granted_summary.format(
                                        arg0 = grantedPermissionCount.toString(),
                                        arg1 = permissionsList.size.toString(),
                                    ),
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column {
                                        permissionsList.forEachIndexed { index, permission ->
                                            PluginPermissionRowContent(
                                                permission = permission,
                                                checked = permission in plugin.grants,
                                                enabled = !busy && storageFailure == null,
                                                onToggle = { onPermission(manifest.id, permission, it) },
                                            )
                                            if (index < permissionsList.lastIndex) {
                                                HorizontalDivider(
                                                    modifier = Modifier.padding(horizontal = 16.dp),
                                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Column(
                                modifier = Modifier.weight(0.92f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                PluginDetailSectionHeader(
                                    title = AppStrings.plugin_access_scope,
                                    icon = Icons.Outlined.FolderOpen,
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    PluginScopeDetails(
                                        manifest = manifest,
                                        modifier = Modifier.padding(16.dp),
                                        directories = plugin.directoryGrants,
                                        onEditDirectories = if (manifest.requestsDirectoryAccess) {
                                            { onDirectories(manifest.id) }
                                        } else {
                                            null
                                        },
                                        editDirectoriesEnabled = !busy && storageFailure == null,
                                    )
                                }
                            }
                        }
                    }
                } else if (isWideDetail && permissionsList.size >= 2) {
                    item("permissions-grid") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 22.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PluginDetailSectionHeader(
                                title = AppStrings.plugin_permissions,
                                icon = Icons.Default.Security,
                                badgeText = AppStrings.plugin_permissions_granted_summary.format(
                                    arg0 = grantedPermissionCount.toString(),
                                    arg1 = permissionsList.size.toString(),
                                ),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                permissionsList.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    ) {
                                        pair.forEach { permission ->
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                PluginPermissionRowContent(
                                                    permission = permission,
                                                    checked = permission in plugin.grants,
                                                    enabled = !busy && storageFailure == null,
                                                    onToggle = { onPermission(manifest.id, permission, it) },
                                                )
                                            }
                                        }
                                        if (pair.size == 1) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    item("permissions-header") {
                        PluginDetailSectionHeader(
                            title = AppStrings.plugin_permissions,
                            icon = Icons.Default.Security,
                            badgeText = AppStrings.plugin_permissions_granted_summary.format(
                                arg0 = grantedPermissionCount.toString(),
                                arg1 = permissionsList.size.toString(),
                            ),
                            modifier = Modifier.padding(top = 20.dp, bottom = 10.dp),
                        )
                    }
                    permissionsList.forEachIndexed { index, permission ->
                        item("permission-$index") {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = pluginGroupedCardShape(index, permissionsList.size),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column {
                                    PluginPermissionRowContent(
                                        permission = permission,
                                        checked = permission in plugin.grants,
                                        enabled = !busy && storageFailure == null,
                                        onToggle = { onPermission(manifest.id, permission, it) },
                                    )
                                    if (index < permissionsList.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (hasScopeSection) {
                        item("scope-details") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                PluginDetailSectionHeader(
                                    title = AppStrings.plugin_access_scope,
                                    icon = Icons.Outlined.FolderOpen,
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    PluginScopeDetails(
                                        manifest = manifest,
                                        modifier = Modifier.padding(16.dp),
                                        directories = plugin.directoryGrants,
                                        onEditDirectories = if (manifest.requestsDirectoryAccess) {
                                            { onDirectories(manifest.id) }
                                        } else {
                                            null
                                        },
                                        editDirectoriesEnabled = !busy && storageFailure == null,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (manifest.hasExtensionDisclosure) {
                item("extension-scope") {
                    PluginExtensionDisclosure(manifest, Modifier.fillMaxWidth().padding(top = 20.dp), listSubscriptions = false)
                }
            }
            if (manifest.contributes.subscriptions.isNotEmpty() || manifest.contributes.providers.isNotEmpty() ||
                plugin.extensions.orderedTargets.any { targetLabel(it.point) != null }) {
                item("extension-preferences") {
                    Column(Modifier.fillMaxWidth().padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PluginExtensionPreferences(plugin, !busy && storageFailure == null, onSubscription, onProviderDefault,
                            language, onTargetEdit)
                    }
                }
            }

            if (toolboxPages.isNotEmpty() || fileActions.isNotEmpty()) {
                if (isWideDetail) {
                    item("contributions-wide") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 22.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            PluginDetailSectionHeader(
                                title = AppStrings.plugin_extensions,
                                icon = Icons.Outlined.Extension,
                                badgeText = (toolboxPages.size + fileActions.size).toString(),
                            )
                            if (toolboxPages.isNotEmpty() && fileActions.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        PluginContributionSubheader(
                                            icon = Icons.Outlined.Widgets,
                                            label = "${AppStrings.plugin_pages} (${toolboxPages.size})",
                                        )
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column {
                                                toolboxPages.forEachIndexed { index, page ->
                                                    PluginContributionItemRow(
                                                        plugin = plugin,
                                                        iconPath = page.icon,
                                                        title = plugin.i18n.pageTitle(page, language),
                                                        subtitle = page.id,
                                                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    )
                                                    if (index < toolboxPages.lastIndex) {
                                                        HorizontalDivider(
                                                            modifier = Modifier.padding(horizontal = 16.dp),
                                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        PluginContributionSubheader(
                                            icon = Icons.Outlined.TouchApp,
                                            label = "${AppStrings.plugin_actions} (${fileActions.size})",
                                        )
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column {
                                                fileActions.forEachIndexed { index, action ->
                                                    PluginContributionItemRow(
                                                        plugin = plugin,
                                                        iconPath = action.icon,
                                                        title = plugin.i18n.actionTitle(action, language),
                                                        subtitle = action.id,
                                                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                                                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    )
                                                    if (index < fileActions.lastIndex) {
                                                        HorizontalDivider(
                                                            modifier = Modifier.padding(horizontal = 16.dp),
                                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } else if (toolboxPages.isNotEmpty()) {
                                PluginContributionSubheader(
                                    icon = Icons.Outlined.Widgets,
                                    label = "${AppStrings.plugin_pages} (${toolboxPages.size})",
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    toolboxPages.chunked(2).forEach { pair ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        ) {
                                            pair.forEach { page ->
                                                Surface(
                                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                    shape = RoundedCornerShape(14.dp),
                                                    modifier = Modifier.weight(1f),
                                                ) {
                                                    PluginContributionItemRow(
                                                        plugin = plugin,
                                                        iconPath = page.icon,
                                                        title = plugin.i18n.pageTitle(page, language),
                                                        subtitle = page.id,
                                                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    )
                                                }
                                            }
                                            if (pair.size == 1 && toolboxPages.size > 1) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            } else {
                                PluginContributionSubheader(
                                    icon = Icons.Outlined.TouchApp,
                                    label = "${AppStrings.plugin_actions} (${fileActions.size})",
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    fileActions.chunked(2).forEach { pair ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        ) {
                                            pair.forEach { action ->
                                                Surface(
                                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                    shape = RoundedCornerShape(14.dp),
                                                    modifier = Modifier.weight(1f),
                                                ) {
                                                    PluginContributionItemRow(
                                                        plugin = plugin,
                                                        iconPath = action.icon,
                                                        title = plugin.i18n.actionTitle(action, language),
                                                        subtitle = action.id,
                                                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                                                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    )
                                                }
                                            }
                                            if (pair.size == 1 && fileActions.size > 1) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    item("contributions-header") {
                        PluginDetailSectionHeader(
                            title = AppStrings.plugin_extensions,
                            icon = Icons.Outlined.Extension,
                            badgeText = (toolboxPages.size + fileActions.size).toString(),
                            modifier = Modifier.padding(top = 20.dp, bottom = 10.dp),
                        )
                    }
                    if (toolboxPages.isNotEmpty()) {
                        item("pages-subheader") {
                            PluginContributionSubheader(
                                icon = Icons.Outlined.Widgets,
                                label = "${AppStrings.plugin_pages} (${toolboxPages.size})",
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        toolboxPages.forEachIndexed { index, page ->
                            item("page-${page.id}") {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    shape = pluginGroupedCardShape(index, toolboxPages.size),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column {
                                        PluginContributionItemRow(
                                            plugin = plugin,
                                            iconPath = page.icon,
                                            title = plugin.i18n.pageTitle(page, language),
                                            subtitle = page.id,
                                            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                        if (index < toolboxPages.lastIndex) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (fileActions.isNotEmpty()) {
                        item("actions-subheader") {
                            PluginContributionSubheader(
                                icon = Icons.Outlined.TouchApp,
                                label = "${AppStrings.plugin_actions} (${fileActions.size})",
                                modifier = Modifier.padding(
                                    top = if (toolboxPages.isNotEmpty()) 14.dp else 0.dp,
                                    bottom = 8.dp,
                                ),
                            )
                        }
                        fileActions.forEachIndexed { index, action ->
                            item("action-${action.id}") {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    shape = pluginGroupedCardShape(index, fileActions.size),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column {
                                        PluginContributionItemRow(
                                            plugin = plugin,
                                            iconPath = action.icon,
                                            title = plugin.i18n.actionTitle(action, language),
                                            subtitle = action.id,
                                            iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                                            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                                        )
                                        if (index < fileActions.lastIndex) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item("logs-header") {
                PluginDetailSectionHeader(
                    title = AppStrings.plugin_logs,
                    icon = Icons.Outlined.Terminal,
                    badgeText = if (logs.isNotEmpty()) logs.size.toString() else null,
                    modifier = Modifier.padding(top = 22.dp, bottom = 6.dp),
                    trailing = {
                        TextButton(
                            onClick = onClearLogs,
                            enabled = logs.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(AppStrings.plugin_clear_logs)
                        }
                    },
                )
            }

            item("logs-filter") {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    (listOf<String?>(null) + listOf("log", "info", "warn", "error")).forEach { filter ->
                        FilterChip(
                            selected = level == filter,
                            onClick = { level = filter },
                            label = { Text(filter ?: AppStrings.plugin_all_logs) },
                        )
                    }
                }
            }

            if (visibleLogs.isEmpty()) {
                item("logs-empty") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = AppStrings.plugin_logs_empty,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                        )
                    }
                }
            } else {
                visibleLogs.forEachIndexed { index, entry ->
                    item("log-${entry.sequence}") {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = when (entry.level) {
                                "error" -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
                                "warn" -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f)
                                else -> MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = if (index == 0) 0.dp else 6.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = entry.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when (entry.level) {
                                        "error" -> MaterialTheme.colorScheme.error
                                        "warn" -> MaterialTheme.colorScheme.tertiary
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                Text(
                                    text = "${entry.time} [${entry.level.uppercase()}]",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginStorageWarning(modifier: Modifier, onViewDetails: () -> Unit) {
    StatusWidget(
        title = AppStrings.plugin_storage_verification_failed,
        modifier = modifier,
        supportingText = AppStrings.plugin_storage_reinstall_hint,
        actionLabel = AppStrings.ui_view_details,
        onAction = onViewDetails,
        containerColor = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        liveRegionMode = LiveRegionMode.Assertive,
    ) {
        Icon(Icons.Outlined.Info, null, Modifier.size(StatusWidgetDefaults.VisualSize))
    }
}

@Composable
internal fun PluginInstallFileDialog(onDismiss: () -> Unit, extension: String = "fsplugin", onFile: (FileSimpleInfo) -> Unit) {
    var selected by remember { mutableStateOf<FileSimpleInfo?>(null) }
    val title = if (extension == "fsplugin-key") AppStrings.plugin_select_key else AppStrings.plugin_install
    val featureKey = if (extension == "fsplugin-key") {
        FileSelectorFeatureKeys.PLUGIN_INSTALL_KEY
    } else {
        FileSelectorFeatureKeys.PLUGIN_INSTALL_PACKAGE
    }
    val pathMemory = rememberFileSelectorPathMemory(
        featureKey = featureKey,
        defaultOpenPath = PathUtils.getHomePath(),
    )
    FullSizeFileSelectorDialog(onDismiss, title = { Text(title) },
        dismissButton = { TextButton(onDismiss) { Text(AppStrings.ui_cancel) } },
        confirmButton = {
            Button(
                onClick = {
                    selected?.let { file ->
                        pathMemory.recordConfirm()
                        onFile(file)
                    }
                },
                enabled = selected != null,
            ) { Text(AppStrings.ui_confirm) }
        }) {
        FileSelectorEntryRegion(
            openPath = pathMemory.initialOpenPath,
            pathMemory = pathMemory,
            isSingleSelection = true,
            onFilesSelected = { selected = it.singleOrNull() },
            displayConstraints = FileSelectorConstraints(allowedExtensions = setOf(extension)),
            selectionConstraints = FileSelectorConstraints(allowedKinds = setOf(FileSelectorEntryKind.File), allowedExtensions = setOf(extension), maxSizeBytes = if (extension == "fsplugin-key") 4096 else 20L * 1024 * 1024),
        )
    }
}

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginManagePreview() {
    MaterialTheme {
        PluginManageContent(emptyList(), null, emptyList(), null, false, remember { SnackbarHostState() },
            {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, onMarketplace = {})
    }
}


@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginManageStorageBlockedPreview() {
    MaterialTheme {
        PluginManageContent(emptyList(), null, emptyList(), "插件密钥不可用：请解锁系统密钥库后重启宿主。", false,
            remember { SnackbarHostState() }, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {})
    }
}

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginManageFailedRecordPreview() {
    MaterialTheme {
        PluginManageContent(emptyList(), null, emptyList(), null, false,
            remember { SnackbarHostState() }, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {},
            storageFailures = mapOf("org.example.old" to "插件清单缺少 licensing，请卸载后重新安装。"))
    }
}
