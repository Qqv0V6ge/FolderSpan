package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.PRO_AVAILABLE
import com.folderspan.ui.components.plugin.PluginEmptyState
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.plugin.*
import com.folderspan.proMarketplaceScreen
import com.folderspan.proPluginAuthorizationGeneration
import com.folderspan.proPluginOrdersScreen
import com.folderspan.proPluginSignInScreen
import com.folderspan.service.mcp.file.*
import com.folderspan.ui.components.dialog.FullSizeFileSelectorDialog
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
        val authorizationGeneration = proPluginAuthorizationGeneration()
        val resolver = koinInject<FileEndpointResolver>()
        val navigator = LocalAppNavigator.currentOrThrow
        val plugins by repository.plugins.collectAsState()
        val logs by runtime.logs.collectAsState()
        val runStates by runtime.states.collectAsState()
        val runtimeUnavailable by runtime.unavailableReason.collectAsState()
        val storageFailures by repository.storageFailures.collectAsState()
        val recoveryErrors by PluginRecoveryStatus.errors.collectAsState()
        val unavailable = storageFailures["*"] ?: runtimeUnavailable
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(recoveryErrors) { recoveryErrors.values.firstOrNull()?.let { snackbar.showSnackbar(it, withDismissAction = true) } }
        var selected by remember { mutableStateOf<String?>(null) }
        var editingDirectories by remember { mutableStateOf<InstalledPlugin?>(null) }
        var busy by remember { mutableStateOf(false) }
        var selectingFile by remember { mutableStateOf(false) }
        var uninstall by remember { mutableStateOf<String?>(null) }
        var signerConflict by remember { mutableStateOf<PluginSignerMismatchException?>(null) }
        var pendingPackage by remember { mutableStateOf<ByteArray?>(null) }
        var selectingKey by remember { mutableStateOf(false) }
        var authorizationFailures by remember { mutableStateOf<Map<String?, PluginOperationRejection>>(emptyMap()) }
        var authorizationRetryPackage by remember { mutableStateOf<ByteArray?>(null) }
        var installationFailure by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(runtime) { runtime.toasts.collect { if (!it.global) snackbar.showSnackbar(it.message) } }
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
            require(size in 1..limit) { "文件为空或超过大小限制" }
            val bytes = ByteArray(size.toInt())
            var offset = 0
            while (offset < bytes.size) {
                val chunk = gateway.readRange(file.path, offset.toLong(), minOf(1024 * 1024, bytes.size - offset)).getOrThrow()
                require(chunk.totalSize == size && chunk.bytes.isNotEmpty()) { "文件在读取时发生变化" }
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
            onUninstall = { uninstall = it }, onClearLogs = { selected?.let(runtime::clearLogs) },
            onDirectories = { id -> editingDirectories = plugins[id] },
        )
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
                title = { Text("无法升级插件") },
                text = {
                    SelectionContainer {
                        Text(requireNotNull(conflict.message), Modifier.verticalScroll(rememberScrollState())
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

private val PluginFilterPermissionOptions = listOf(
    "storage",
    "files.read",
    "files.write",
    "network",
    "notifications",
    "alarms",
    "account.read",
)

private fun pluginFilterPermissionChipLabel(permission: String): String = when (permission) {
    "storage" -> AppStrings.plugin_filter_perm_storage
    "files.read" -> AppStrings.plugin_filter_perm_files_read
    "files.write" -> AppStrings.plugin_filter_perm_files_write
    "network" -> AppStrings.plugin_filter_perm_network
    "notifications" -> AppStrings.plugin_filter_perm_notifications
    "alarms" -> AppStrings.plugin_filter_perm_alarms
    "account.read" -> AppStrings.plugin_filter_perm_account
    else -> permission
}

@OptIn(ExperimentalMaterial3Api::class)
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
) {
    var moreActions by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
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
        unavailable != null && hasListItems -> AppStrings.plugin_unavailable + ": " + unavailable
        storageFailures[selectedId] != null -> storageFailures[selectedId] + "；请卸载后重新安装并确认权限。"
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
                        PageViewState.Error(PageErrorState(PageErrorType.General, unavailable))
                    } else {
                        PageViewState.Empty(if (onMarketplace != null) AppStrings.plugin_empty else AppStrings.plugin_empty_local)
                    }
                    PageStateLayout(
                        state = emptyState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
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
                                color = if (twoPanes) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.surface,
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
                                                                ?: storageFailures[plugin.manifest.id]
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
                                                        Surface(
                                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                                                            shape = MaterialTheme.shapes.small,
                                                            modifier = Modifier.size(40.dp),
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                PluginPackageIcon(
                                                                    plugin,
                                                                    plugin.manifest.icon,
                                                                    tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                                                                )
                                                            }
                                                        }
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
                                                            Text("${AppStrings.ui_error}: $reason")
                                                            TextButton({ onUninstall(id) }, enabled = !busy && unavailable == null) {
                                                                Text(AppStrings.plugin_uninstall)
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
                    PluginFilterPermissionOptions.forEach { permission ->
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

@Composable
private fun PluginDetails(
    plugin: InstalledPlugin, logs: List<PluginLogEntry>, busy: Boolean,
    onEnabled: (String, Boolean) -> Unit, onPermission: (String, String, Boolean) -> Unit,
    onUninstall: (String) -> Unit, onClearLogs: () -> Unit, modifier: Modifier = Modifier,
    onDirectories: (String) -> Unit = {},
    language: String = "en",
    authorizationFailure: PluginLicenseFailure? = null,
    onAuthorizationRecovery: ((PluginAuthorizationRecovery) -> Unit)? = null,
    storageFailure: String? = null,
) {
    val manifest = plugin.manifest
    var level by remember(manifest.id) { mutableStateOf<String?>(null) }
    val visibleLogs = logs.filter { level == null || it.level == level }
    Box(modifier) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        item("identity") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.size(52.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            PluginPackageIcon(
                                plugin,
                                manifest.icon,
                                modifier = Modifier.size(28.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = plugin.i18n.name(manifest, language),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "${manifest.id} · ${manifest.version}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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
                plugin.i18n.description(manifest, language)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item("enabled-switch") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
            ) {
                ListItem(
                    headlineContent = { Text(AppStrings.plugin_enabled) },
                    supportingContent = {
                        val statusText = authorizationFailure?.let { pluginAuthorizationMessage(it).title }
                            ?: plugin.incompatibleReason
                            ?: when {
                                !plugin.enabled -> AppStrings.plugin_disabled
                                manifest.licensing.mode == "account-online" -> AppStrings.plugin_license_enabled_intent
                                else -> null
                            }
                        statusText?.let { Text(it) }
                    },
                    trailingContent = {
                        Switch(plugin.enabled, { onEnabled(manifest.id, it) }, enabled = !busy && storageFailure == null && plugin.incompatibleReason == null)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }

        storageFailure?.let { reason ->
            item("storage-failure") {
                StatusWidget(AppStrings.ui_error, supportingText = reason,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    liveRegionMode = LiveRegionMode.Assertive,
                ) { Icon(Icons.Outlined.Info, null, Modifier.size(StatusWidgetDefaults.VisualSize)) }
            }
        }

          authorizationFailure?.let { reason ->
              item("authorization") { PluginAuthorizationFeedback(reason, onRecover = onAuthorizationRecovery,
                  pluginName = plugin.i18n.name(manifest, language)) }
          }

          if (manifest.licensing.mode == "account-online") {
              item("online-conditions") {
                  Text(AppStrings.plugin_license_online_conditions, style = MaterialTheme.typography.bodyMedium)
              }
          }

        if (manifest.permissions.isNotEmpty()) {
            item("permissions-header") {
                Text(
                    text = AppStrings.plugin_permissions,
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            manifest.permissions.forEachIndexed { index, permission ->
                item("permission-$index") {
                    ListItem(
                        headlineContent = { Text(pluginPermissionLabel(permission)) },
                        trailingContent = {
                            Checkbox(
                                permission in plugin.grants,
                                { onPermission(manifest.id, permission, it) },
                                enabled = !busy && storageFailure == null
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            }

            if (manifest.permissions.any { it.startsWith("files.") } || "network" in manifest.permissions) {
                item("scope-details") {
                    PluginScopeDetails(manifest, directories = plugin.directoryGrants)
                    if (manifest.permissions.any { it.startsWith("files.") }) {
                        TextButton({ onDirectories(manifest.id) }, enabled = !busy && storageFailure == null) { Text("编辑目录授权") }
                    }
                }
            }
        }

        if (manifest.contributes.toolboxPages.isNotEmpty() || manifest.contributes.fileActions.isNotEmpty()) {
            item("contributions-header") {
                Text(
                    text = "功能扩展",
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            manifest.contributes.toolboxPages.forEach { page ->
                item("page-${page.id}") {
                    ListItem(
                        headlineContent = { Text(plugin.i18n.pageTitle(page, language)) },
                        supportingContent = { Text(AppStrings.plugin_pages) },
                        leadingContent = { PluginPackageIcon(plugin, page.icon) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            }
            manifest.contributes.fileActions.forEach { action ->
                item("action-${action.id}") {
                    ListItem(
                        headlineContent = { Text(plugin.i18n.actionTitle(action, language)) },
                        supportingContent = { Text(AppStrings.plugin_actions) },
                        leadingContent = { PluginPackageIcon(plugin, action.icon) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            }
        }

        item("logs-header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = AppStrings.plugin_logs,
                    Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                TextButton(onClearLogs, enabled = logs.isNotEmpty()) {
                    Text(AppStrings.plugin_clear_logs)
                }
            }
        }

        item("logs-filter") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf<String?>(null) + listOf("log", "info", "warn", "error")).forEach { filter ->
                    FilterChip(
                        selected = level == filter,
                        onClick = { level = filter },
                        label = { Text(filter ?: AppStrings.plugin_all_logs) }
                    )
                }
            }
        }

        if (visibleLogs.isEmpty()) {
            item("logs-empty") {
                Text(
                    text = AppStrings.plugin_logs_empty,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            }
        } else {
            visibleLogs.forEach { entry ->
                item("log-${entry.sequence}") {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = when(entry.level) {
                            "error" -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                            "warn" -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.3f)
                            else -> MaterialTheme.colorScheme.surfaceContainerLow
                        },
                    ) {
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = entry.message,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = "${entry.time} [${entry.level.uppercase()}]",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            colors = ListItemDefaults.colors(
                                containerColor = Color.Transparent,
                                headlineColor = when(entry.level) {
                                    "error" -> MaterialTheme.colorScheme.error
                                    "warn" -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                            ),
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun PluginInstallFileDialog(onDismiss: () -> Unit, extension: String = "fsplugin", onFile: (FileSimpleInfo) -> Unit) {
    var selected by remember { mutableStateOf<FileSimpleInfo?>(null) }
    val title = if (extension == "fsplugin-key") AppStrings.plugin_select_key else AppStrings.plugin_install
    FullSizeFileSelectorDialog(onDismiss, title = { Text(title) },
        dismissButton = { TextButton(onDismiss) { Text(AppStrings.ui_cancel) } },
        confirmButton = { Button({ selected?.let(onFile) }, enabled = selected != null) { Text(AppStrings.ui_confirm) } }) {
        FileSelectorEntryRegion(openPath = PathUtils.getHomePath(), isSingleSelection = true, onFilesSelected = { selected = it.singleOrNull() },
            displayConstraints = FileSelectorConstraints(allowedExtensions = setOf(extension)),
            selectionConstraints = FileSelectorConstraints(allowedKinds = setOf(FileSelectorEntryKind.File), allowedExtensions = setOf(extension), maxSizeBytes = if (extension == "fsplugin-key") 4096 else 20L * 1024 * 1024))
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
