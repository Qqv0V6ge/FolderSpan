package com.folderspan.ui.screen.mcp

import strings.AppStrings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.folderspan.clipboard.writeClipboardText
import com.folderspan.permission.PermissionIds
import com.folderspan.permission.PermissionStatus
import com.folderspan.permission.PlatformPermissionProvider
import com.folderspan.service.mcp.McpServerSettings
import com.folderspan.service.mcp.McpServerSettingsStore
import com.folderspan.service.mcp.isValidMcpOrigin
import com.folderspan.service.mcp.isValidMcpPort
import com.folderspan.service.mcp.normalizeMcpOrigins
import com.folderspan.service.mcp.auth.McpOneTimeTokenSecret
import com.folderspan.service.mcp.auth.McpTokenRecord
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.http.McpAdvertisedEndpoint
import com.folderspan.service.mcp.http.McpHttpServiceInterface
import com.folderspan.service.mcp.http.McpHttpServiceStatus
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.seiko.imageloader.component.fetcher.ByteArrayFetcher
import com.seiko.imageloader.model.ImageRequest
import com.seiko.imageloader.rememberImagePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import qrcode.QRCode

internal object McpManageScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val service = koinInject<McpHttpServiceInterface>()
        val settingsStore = koinInject<McpServerSettingsStore>()
        val tokenRepository = koinInject<McpTokenRepository>()
        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }

        var savedSettings by remember { mutableStateOf(settingsStore.read()) }
        var portText by remember(savedSettings.port) { mutableStateOf(savedSettings.port.toString()) }
        var originsText by remember(savedSettings.allowedOrigins) {
            mutableStateOf(savedSettings.allowedOrigins.joinToString("\n"))
        }
        var status by remember { mutableStateOf(service.status()) }
        var tokens by remember { mutableStateOf<List<McpTokenRecord>>(emptyList()) }
        var busy by remember { mutableStateOf(false) }
        var showTokenEditor by remember { mutableStateOf(false) }
        var editingToken by remember { mutableStateOf<McpTokenRecord?>(null) }
        var rotatingToken by remember { mutableStateOf<McpTokenRecord?>(null) }
        var deletingToken by remember { mutableStateOf<McpTokenRecord?>(null) }
        var oneTimeSecret by remember { mutableStateOf<McpOneTimeTokenSecret?>(null) }
        var qrCodeUrl by remember { mutableStateOf<String?>(null) }

        fun showMessage(message: String) {
            scope.launch { snackbarHostState.showSnackbar(message) }
        }

        fun refreshTokens() {
            scope.launch {
                tokens = runCatching { tokenRepository.list() }
                    .getOrElse {
                        showMessage(AppStrings.ui_mcp_action_failed)
                        tokens
                    }
            }
        }

        fun runServiceAction(action: suspend () -> McpHttpServiceStatus) {
            if (busy) return
            scope.launch {
                busy = true
                try {
                    status = action()
                    status.errorMessage?.takeIf(String::isNotBlank)?.let(::showMessage)
                } catch (_: Throwable) {
                    showMessage(AppStrings.ui_mcp_action_failed)
                } finally {
                    busy = false
                }
            }
        }

        fun applyServiceEnabled(enabled: Boolean) {
            val next = settingsStore.write(savedSettings.copy(enabled = enabled))
            savedSettings = next
            runServiceAction {
                if (enabled) service.start(next) else service.stop()
            }
        }

        fun requestServiceEnabled(enabled: Boolean) {
            if (!enabled) {
                applyServiceEnabled(false)
                return
            }
            val permission = PlatformPermissionProvider.permissions()
                .firstOrNull { item -> item.id == PermissionIds.LocalNetwork }
            if (permission == null) {
                applyServiceEnabled(true)
                return
            }
            scope.launch {
                if (PlatformPermissionProvider.status(permission) == PermissionStatus.Granted) {
                    applyServiceEnabled(true)
                } else {
                    PlatformPermissionProvider.request(permission) { result ->
                        if (result == PermissionStatus.Granted) {
                            applyServiceEnabled(true)
                        } else {
                            showMessage(AppStrings.ui_mcp_local_network_permission_denied)
                        }
                    }
                }
            }
        }

        fun requestServiceRestart() {
            val restart = { runServiceAction { service.restart(savedSettings) } }
            val permission = PlatformPermissionProvider.permissions()
                .firstOrNull { item -> item.id == PermissionIds.LocalNetwork }
            if (permission == null) {
                restart()
                return
            }
            scope.launch {
                if (PlatformPermissionProvider.status(permission) == PermissionStatus.Granted) {
                    restart()
                } else {
                    PlatformPermissionProvider.request(permission) { result ->
                        if (result == PermissionStatus.Granted) restart()
                        else showMessage(AppStrings.ui_mcp_local_network_permission_denied)
                    }
                }
            }
        }

        LaunchedEffect(Unit) {
            status = service.status()
            tokens = runCatching { tokenRepository.list() }.getOrDefault(emptyList())
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(AppStrings.ui_mcp_management) },
                    navigationIcon = {
                        IconButton(
                            onClick = { navigator.pop() },
                            modifier = Modifier.sizeIn(minWidth = McpDimensions.touchTarget, minHeight = McpDimensions.touchTarget),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Default.ArrowBack,
                                contentDescription = AppStrings.ui_close,
                            )
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            McpManageResponsiveLayout(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                primaryColumn = {
                    McpServiceCard(
                        settings = savedSettings,
                        status = status,
                        portText = portText,
                        originsText = originsText,
                        busy = busy,
                        onPortChange = { portText = it.filter(Char::isDigit).take(5) },
                        onEnabledChange = ::requestServiceEnabled,
                        onRestart = ::requestServiceRestart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mcp_service_card"),
                    )

                    McpEndpointCard(
                        status = status,
                        onShowQrCode = { qrCodeUrl = it },
                        onCopy = { value ->
                            scope.launch {
                                val message = if (writeClipboardText(value)) {
                                    AppStrings.ui_copied
                                } else {
                                    AppStrings.ui_copy_failed
                                }
                                showMessage(message)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mcp_endpoint_card"),
                    )

                    val port = portText.toIntOrNull()
                    val origins = parseMcpOriginDraft(originsText)
                    val portValid = port != null && isValidMcpPort(port)
                    val originsValid = origins.all(::isValidMcpOrigin)
                    val changed = port != savedSettings.port ||
                        normalizeMcpOrigins(origins) != savedSettings.allowedOrigins
                    McpOriginCard(
                        originsText = originsText,
                        originsValid = originsValid,
                        canSave = portValid && originsValid && changed && !busy,
                        onOriginsChange = { originsText = it },
                        onSave = {
                            val next = McpServerSettings(
                                enabled = savedSettings.enabled,
                                port = requireNotNull(port),
                                allowedOrigins = origins,
                            ).let(settingsStore::write)
                            savedSettings = next
                            portText = next.port.toString()
                            originsText = next.allowedOrigins.joinToString("\n")
                            showMessage(AppStrings.ui_mcp_saved)
                            if (next.enabled) {
                                requestServiceRestart()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mcp_origin_card"),
                    )
                },
                secondaryColumn = {
                    McpTokenCard(
                        tokens = tokens,
                        busy = busy,
                        onCreate = {
                            editingToken = null
                            showTokenEditor = true
                        },
                        onEdit = { token ->
                            editingToken = token
                            showTokenEditor = true
                        },
                        onEnabledChange = { token, enabled ->
                            scope.launch {
                                runCatching { tokenRepository.setEnabled(token.lookupId, enabled) }
                                    .onSuccess { refreshTokens() }
                                    .onFailure { showMessage(AppStrings.ui_mcp_action_failed) }
                            }
                        },
                        onRotate = { rotatingToken = it },
                        onDelete = { deletingToken = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mcp_token_card"),
                    )
                },
            )
        }

        if (showTokenEditor) {
            McpTokenEditorDialog(
                token = editingToken,
                onDismiss = {
                    showTokenEditor = false
                    editingToken = null
                },
                onConfirm = { name, scopes ->
                    val token = editingToken
                    scope.launch {
                        runCatching {
                            if (token == null) {
                                tokenRepository.create(name, scopes).also { oneTimeSecret = it }
                            } else {
                                tokenRepository.rename(token.lookupId, name)
                                tokenRepository.setScopes(token.lookupId, scopes)
                                null
                            }
                        }.onSuccess {
                            showTokenEditor = false
                            editingToken = null
                            refreshTokens()
                        }.onFailure {
                            showMessage(AppStrings.ui_mcp_action_failed)
                        }
                    }
                },
            )
        }

        rotatingToken?.let { token ->
            McpConfirmationDialog(
                title = AppStrings.ui_mcp_rotate_token,
                message = AppStrings.ui_mcp_rotate_confirmation,
                confirmText = AppStrings.ui_restart,
                onDismiss = { rotatingToken = null },
                onConfirm = {
                    rotatingToken = null
                    scope.launch {
                        runCatching { tokenRepository.rotate(token.lookupId) }
                            .onSuccess { secret ->
                                oneTimeSecret = secret
                                refreshTokens()
                            }
                            .onFailure { showMessage(AppStrings.ui_mcp_action_failed) }
                    }
                },
            )
        }

        deletingToken?.let { token ->
            McpConfirmationDialog(
                title = AppStrings.ui_mcp_delete_token,
                message = AppStrings.ui_mcp_delete_confirmation,
                confirmText = AppStrings.ui_delete,
                onDismiss = { deletingToken = null },
                onConfirm = {
                    deletingToken = null
                    scope.launch {
                        runCatching { tokenRepository.delete(token.lookupId) }
                            .onSuccess { refreshTokens() }
                            .onFailure { showMessage(AppStrings.ui_mcp_action_failed) }
                    }
                },
            )
        }

        oneTimeSecret?.let { secret ->
            McpOneTimeSecretDialog(
                secret = secret.token,
                onCopy = { content ->
                    scope.launch {
                        showMessage(
                            if (writeClipboardText(content)) AppStrings.ui_copied else AppStrings.ui_copy_failed
                        )
                    }
                },
                onClose = { oneTimeSecret = null },
            )
        }

        qrCodeUrl?.let { url ->
            McpQrCodeDialog(
                url = url,
                onCopy = {
                    scope.launch {
                        showMessage(if (writeClipboardText(url)) AppStrings.ui_copied else AppStrings.ui_copy_failed)
                    }
                },
                onDismiss = { qrCodeUrl = null },
            )
        }
    }
}

internal enum class McpTokenPreset {
    ReadOnly,
    Operator,
    Administrator,
}

internal fun mcpPresetScopes(preset: McpTokenPreset): Set<McpTokenScope> {
    val readOnly = setOf(
        McpTokenScope.BookmarksRead,
        McpTokenScope.FavoritesRead,
        McpTokenScope.RecentsRead,
        McpTokenScope.TasksRead,
        McpTokenScope.DevicesRead,
        McpTokenScope.NetworksRead,
        McpTokenScope.SyncRead,
        McpTokenScope.FilesRead,
    )
    return when (preset) {
        McpTokenPreset.ReadOnly -> readOnly
        McpTokenPreset.Operator -> readOnly + setOf(
            McpTokenScope.BookmarksWrite,
            McpTokenScope.FavoritesWrite,
            McpTokenScope.RecentsWrite,
            McpTokenScope.TasksControl,
            McpTokenScope.DevicesScan,
            McpTokenScope.DevicesConnect,
            McpTokenScope.NetworksConnect,
            McpTokenScope.SyncRun,
            McpTokenScope.FilesWrite,
        )
        McpTokenPreset.Administrator -> McpTokenScope.entries.toSet()
    }
}

internal enum class McpPermissionLevel {
    ReadOnly,
    Operator,
    Administrator,
    Custom,
}

internal enum class McpPermissionArea {
    Bookmarks,
    Favorites,
    Recents,
    Tasks,
    Devices,
    Networks,
    Sync,
    Files,
}

internal data class McpPermissionGroup(
    val area: McpPermissionArea,
    val scopes: List<McpTokenScope>,
)

internal fun mcpPermissionLevel(scopes: Set<McpTokenScope>): McpPermissionLevel = when (scopes) {
    mcpPresetScopes(McpTokenPreset.ReadOnly) -> McpPermissionLevel.ReadOnly
    mcpPresetScopes(McpTokenPreset.Operator) -> McpPermissionLevel.Operator
    mcpPresetScopes(McpTokenPreset.Administrator) -> McpPermissionLevel.Administrator
    else -> McpPermissionLevel.Custom
}

internal fun McpTokenScope.permissionArea(): McpPermissionArea = when (this) {
    McpTokenScope.BookmarksRead,
    McpTokenScope.BookmarksWrite -> McpPermissionArea.Bookmarks
    McpTokenScope.FavoritesRead,
    McpTokenScope.FavoritesWrite -> McpPermissionArea.Favorites
    McpTokenScope.RecentsRead,
    McpTokenScope.RecentsWrite -> McpPermissionArea.Recents
    McpTokenScope.TasksRead,
    McpTokenScope.TasksControl -> McpPermissionArea.Tasks
    McpTokenScope.DevicesRead,
    McpTokenScope.DevicesScan,
    McpTokenScope.DevicesConnect -> McpPermissionArea.Devices
    McpTokenScope.NetworksRead,
    McpTokenScope.NetworksConnect -> McpPermissionArea.Networks
    McpTokenScope.SyncRead,
    McpTokenScope.SyncRun -> McpPermissionArea.Sync
    McpTokenScope.FilesRead,
    McpTokenScope.FilesWrite,
    McpTokenScope.FilesShare -> McpPermissionArea.Files
}

internal fun mcpPermissionGroups(scopes: Set<McpTokenScope>): List<McpPermissionGroup> =
    McpPermissionArea.entries.mapNotNull { area ->
        scopes.filter { scope -> scope.permissionArea() == area }
            .sortedBy(McpTokenScope::ordinal)
            .takeIf(List<McpTokenScope>::isNotEmpty)
            ?.let { matchingScopes -> McpPermissionGroup(area, matchingScopes) }
    }

internal fun McpAdvertisedEndpoint.selectionKey(): String = "$host|$port"

internal fun preferredMcpEndpoints(endpoints: List<McpAdvertisedEndpoint>): List<McpAdvertisedEndpoint> =
    endpoints.groupBy { endpoint -> endpoint.host to endpoint.port }
        .values
        .map { candidates ->
            candidates.firstOrNull { endpoint -> endpoint.scheme.equals("https", ignoreCase = true) }
                ?: candidates.first()
        }
        .sortedWith(compareBy(McpAdvertisedEndpoint::host, McpAdvertisedEndpoint::port))

internal fun filterMcpEndpoints(
    endpoints: List<McpAdvertisedEndpoint>,
    query: String,
): List<McpAdvertisedEndpoint> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return endpoints
    return endpoints.filter { endpoint ->
        endpoint.host.contains(normalizedQuery, ignoreCase = true) ||
            endpoint.scheme.contains(normalizedQuery, ignoreCase = true) ||
            endpoint.port.toString().contains(normalizedQuery) ||
            endpoint.statefulUrl.contains(normalizedQuery, ignoreCase = true) ||
            endpoint.statelessUrl.contains(normalizedQuery, ignoreCase = true)
    }
}

internal fun mcpManageColumnCount(width: Dp): Int = if (width >= 760.dp) 2 else 1

internal fun mcpPermissionEditorColumnCount(width: Dp): Int =
    if (width >= McpDimensions.permissionGridBreakpoint) 2 else 1

@Composable
internal fun McpManageResponsiveLayout(
    modifier: Modifier = Modifier,
    primaryColumn: @Composable ColumnScope.() -> Unit,
    secondaryColumn: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val columnCount = mcpManageColumnCount(maxWidth)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("mcp_manage_layout"),
            contentPadding = McpDimensions.contentPadding,
            verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
        ) {
            item(key = "mcp-sections", contentType = "section-columns") {
                if (columnCount == 1) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
                    ) {
                        primaryColumn()
                        secondaryColumn()
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(McpDimensions.gap),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
                            content = primaryColumn,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
                            content = secondaryColumn,
                        )
                    }
                }
            }
        }
    }
}

internal fun parseMcpOriginDraft(value: String): List<String> = value
    .lineSequence()
    .map(String::trim)
    .filter(String::isNotEmpty)
    .toList()

@Composable
private fun McpSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    action: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(McpDimensions.cardPadding),
            verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
            ) {
                Text(
                    text = title,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                action?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun McpServiceCard(
    settings: McpServerSettings,
    status: McpHttpServiceStatus,
    portText: String,
    originsText: String,
    busy: Boolean,
    onPortChange: (String) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onRestart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val port = portText.toIntOrNull()
    val portValid = port != null && isValidMcpPort(port)
    val pendingListenerChanges = port != settings.port ||
        normalizeMcpOrigins(parseMcpOriginDraft(originsText)) != settings.allowedOrigins
    McpSectionCard(
        title = AppStrings.ui_mcp_service_status,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
        ) {
            Icon(
                imageVector = if (status.running) Icons.Default.CheckCircle else Icons.Default.Error,
                contentDescription = null,
                tint = if (status.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (status.running) AppStrings.ui_mcp_running else AppStrings.ui_mcp_stopped,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = if (status.supported) AppStrings.ui_mcp_supported else AppStrings.ui_mcp_unsupported,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.enabled,
                onCheckedChange = onEnabledChange,
                enabled = status.supported && !busy && !pendingListenerChanges,
                modifier = Modifier.sizeIn(minWidth = McpDimensions.touchTarget, minHeight = McpDimensions.touchTarget),
            )
        }
        Text(
            text = AppStrings.ui_mcp_management_description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = portText,
            onValueChange = onPortChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = status.supported && !busy,
            singleLine = true,
            label = { Text(AppStrings.ui_mcp_port) },
            isError = portText.isNotBlank() && !portValid,
            supportingText = if (!portValid) {
                { Text(AppStrings.ui_mcp_port_error) }
            } else {
                null
            },
        )
        status.errorMessage?.takeIf(String::isNotBlank)?.let { error ->
            Text(
                text = error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(McpDimensions.smallGap, Alignment.End),
        ) {
            OutlinedButton(
                onClick = onRestart,
                enabled = status.supported && settings.enabled && portValid && !busy && !pendingListenerChanges,
                modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Text(AppStrings.ui_restart)
            }
        }
    }
}

@Composable
private fun McpEndpointCard(
    status: McpHttpServiceStatus,
    onShowQrCode: (String) -> Unit,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val endpoints = remember(status.endpoints) {
        preferredMcpEndpoints(status.endpoints)
    }
    var selectedEndpointKey by remember { mutableStateOf<String?>(null) }
    var showEndpointPicker by remember { mutableStateOf(false) }
    val selectedEndpoint = endpoints.firstOrNull { endpoint ->
        endpoint.selectionKey() == selectedEndpointKey
    } ?: endpoints.firstOrNull()

    McpSectionCard(
        title = AppStrings.ui_mcp_endpoints,
        modifier = modifier,
        action = if (endpoints.size > 1) {
            {
                TextButton(
                    onClick = { showEndpointPicker = true },
                    modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
                ) {
                    Text(AppStrings.ui_mcp_choose_address)
                }
            }
        } else {
            null
        },
    ) {
        if (selectedEndpoint == null) {
            Text(
                text = AppStrings.ui_mcp_no_endpoints,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            if (endpoints.size > 1) {
                Text(
                    text = AppStrings.ui_mcp_available_addresses_arg0.format(arg0 = endpoints.size.toString()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                color = if (selectedEndpoint.scheme == "https") {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                contentColor = if (selectedEndpoint.scheme == "https") {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(McpDimensions.gap),
                    verticalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
                ) {
                    Text(
                        text = if (selectedEndpoint.scheme == "https") {
                            AppStrings.ui_mcp_encrypted_connection
                        } else {
                            AppStrings.ui_mcp_standard_connection
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                    SelectionContainer {
                        Text(
                            text = selectedEndpoint.host,
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                }
            }
            Text(
                text = AppStrings.ui_mcp_endpoint_help,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (selectedEndpoint.scheme == "http") {
                Text(
                    text = AppStrings.ui_mcp_http_warning,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            McpCopyRow(
                label = AppStrings.ui_mcp_stateful_endpoint,
                value = selectedEndpoint.statefulUrl,
                copyDescription = AppStrings.ui_mcp_copy_stateful,
                qrCodeDescription = AppStrings.ui_mcp_show_stateful_qr,
                onShowQrCode = onShowQrCode,
                onCopy = onCopy,
            )
            McpCopyRow(
                label = AppStrings.ui_mcp_stateless_endpoint,
                value = selectedEndpoint.statelessUrl,
                copyDescription = AppStrings.ui_mcp_copy_stateless,
                qrCodeDescription = AppStrings.ui_mcp_show_stateless_qr,
                onShowQrCode = onShowQrCode,
                onCopy = onCopy,
            )
        }
        status.tlsFingerprintSha256
            .takeIf { fingerprint -> selectedEndpoint?.scheme == "https" && fingerprint.isNotBlank() }
            ?.let { fingerprint ->
                HorizontalDivider()
                McpCopyRow(
                    label = AppStrings.ui_mcp_tls_fingerprint,
                    value = fingerprint,
                    copyDescription = AppStrings.ui_mcp_copy_fingerprint,
                    onCopy = onCopy,
                )
            }
    }

    if (showEndpointPicker) {
        McpEndpointPickerDialog(
            endpoints = endpoints,
            selectedEndpointKey = selectedEndpoint?.selectionKey(),
            onSelect = { endpoint ->
                selectedEndpointKey = endpoint.selectionKey()
                showEndpointPicker = false
            },
            onDismiss = { showEndpointPicker = false },
        )
    }
}

@Composable
private fun McpCopyRow(
    label: String,
    value: String,
    copyDescription: String,
    qrCodeDescription: String? = null,
    onShowQrCode: ((String) -> Unit)? = null,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SelectionContainer {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (qrCodeDescription != null && onShowQrCode != null) {
            IconButton(
                onClick = { onShowQrCode(value) },
                modifier = Modifier.sizeIn(
                    minWidth = McpDimensions.touchTarget,
                    minHeight = McpDimensions.touchTarget,
                ),
            ) {
                Icon(Icons.Default.QrCode2, contentDescription = qrCodeDescription)
            }
        }
        IconButton(
            onClick = { onCopy(value) },
            modifier = Modifier.sizeIn(minWidth = McpDimensions.touchTarget, minHeight = McpDimensions.touchTarget),
        ) {
            Icon(Icons.Default.ContentCopy, contentDescription = copyDescription)
        }
    }
}

@Composable
private fun McpEndpointPickerDialog(
    endpoints: List<McpAdvertisedEndpoint>,
    selectedEndpointKey: String?,
    onSelect: (McpAdvertisedEndpoint) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filteredEndpoints = remember(endpoints, query) { filterMcpEndpoints(endpoints, query) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.ui_mcp_choose_address) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
            ) {
                if (endpoints.size > McpDimensions.endpointSearchThreshold) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(AppStrings.ui_mcp_search_address) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    )
                }
                if (filteredEndpoints.isEmpty()) {
                    Text(
                        text = AppStrings.ui_mcp_no_matching_address,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = McpDimensions.endpointPickerHeight),
                    ) {
                        items(
                            items = filteredEndpoints,
                            key = McpAdvertisedEndpoint::selectionKey,
                        ) { endpoint ->
                            val selected = endpoint.selectionKey() == selectedEndpointKey
                            ListItem(
                                headlineContent = {
                                    Text(
                                        text = endpoint.host,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        text = if (endpoint.scheme == "https") {
                                            AppStrings.ui_mcp_encrypted_connection
                                        } else {
                                            AppStrings.ui_mcp_standard_connection
                                        },
                                    )
                                },
                                leadingContent = {
                                    RadioButton(selected = selected, onClick = null)
                                },
                                modifier = Modifier.selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { onSelect(endpoint) },
                                ),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
            ) {
                Text(AppStrings.ui_cancel)
            }
        },
    )
}

@Composable
private fun McpQrCodeDialog(
    url: String,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val qrCodeColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val qrCodeBackground = MaterialTheme.colorScheme.surface.toArgb()
    var imageRequest by remember(url) { mutableStateOf<ImageRequest?>(null) }
    var generationFailed by remember(url) { mutableStateOf(false) }

    LaunchedEffect(url, qrCodeColor, qrCodeBackground) {
        imageRequest = null
        generationFailed = false
        runCatching {
            val qrCodeBytes = withContext(Dispatchers.Default) {
                QRCode.ofSquares()
                    .withColor(qrCodeColor)
                    .withBackgroundColor(qrCodeBackground)
                    .withSize(10)
                    .build(url)
                    .renderToBytes()
            }
            ImageRequest(data = qrCodeBytes) {
                components { add(ByteArrayFetcher.Factory()) }
            }
        }.onSuccess { request ->
            imageRequest = request
        }.onFailure {
            generationFailed = true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.ui_mcp_qr_title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
            ) {
                Text(
                    text = AppStrings.ui_mcp_qr_description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier.size(McpDimensions.qrCodeSize),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        generationFailed -> Text(
                            text = AppStrings.ui_mcp_qr_failed,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        imageRequest == null -> CircularProgressIndicator()
                        else -> Image(
                            painter = rememberImagePainter(requireNotNull(imageRequest)),
                            contentDescription = AppStrings.ui_mcp_qr_code_description,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                SelectionContainer {
                    Text(
                        text = url,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
            ) {
                Text(AppStrings.ui_close)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCopy,
                modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null)
                Text(AppStrings.ui_copy)
            }
        },
    )
}

@Composable
private fun McpOriginCard(
    originsText: String,
    originsValid: Boolean,
    canSave: Boolean,
    onOriginsChange: (String) -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    McpSectionCard(
        title = AppStrings.ui_mcp_origins,
        modifier = modifier,
    ) {
        Text(
            text = AppStrings.ui_mcp_origins_description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = originsText,
            onValueChange = onOriginsChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 128.dp),
            label = { Text(AppStrings.ui_mcp_origins) },
            placeholder = { Text(AppStrings.ui_mcp_origins_hint) },
            minLines = 4,
            isError = !originsValid,
            supportingText = {
                Text(
                    if (originsValid) AppStrings.ui_mcp_restart_required else AppStrings.ui_mcp_invalid_origin
                )
            },
        )
        Button(
            onClick = onSave,
            enabled = canSave,
            modifier = Modifier
                .align(Alignment.End)
                .sizeIn(minHeight = McpDimensions.touchTarget),
        ) {
            Text(AppStrings.ui_mcp_save_restart)
        }
    }
}

@Composable
private fun McpPermissionLevel.title(): String = when (this) {
    McpPermissionLevel.ReadOnly -> AppStrings.ui_mcp_read_only
    McpPermissionLevel.Operator -> AppStrings.ui_mcp_operator
    McpPermissionLevel.Administrator -> AppStrings.ui_mcp_administrator
    McpPermissionLevel.Custom -> AppStrings.ui_mcp_custom_permissions
}

@Composable
private fun McpPermissionLevel.description(): String = when (this) {
    McpPermissionLevel.ReadOnly -> AppStrings.ui_mcp_read_only_effect
    McpPermissionLevel.Operator -> AppStrings.ui_mcp_operator_effect
    McpPermissionLevel.Administrator -> AppStrings.ui_mcp_administrator_effect
    McpPermissionLevel.Custom -> AppStrings.ui_mcp_custom_effect
}

@Composable
private fun McpPermissionArea.title(): String = when (this) {
    McpPermissionArea.Bookmarks -> AppStrings.ui_mcp_area_bookmarks
    McpPermissionArea.Favorites -> AppStrings.ui_mcp_area_favorites
    McpPermissionArea.Recents -> AppStrings.ui_mcp_area_recents
    McpPermissionArea.Tasks -> AppStrings.ui_mcp_area_tasks
    McpPermissionArea.Devices -> AppStrings.ui_mcp_area_devices
    McpPermissionArea.Networks -> AppStrings.ui_mcp_area_networks
    McpPermissionArea.Sync -> AppStrings.ui_mcp_area_sync
    McpPermissionArea.Files -> AppStrings.ui_mcp_area_files
}

@Composable
private fun McpTokenScope.actionTitle(): String = when (this) {
    McpTokenScope.BookmarksRead,
    McpTokenScope.FavoritesRead,
    McpTokenScope.RecentsRead,
    McpTokenScope.TasksRead,
    McpTokenScope.DevicesRead,
    McpTokenScope.NetworksRead,
    McpTokenScope.SyncRead,
    McpTokenScope.FilesRead -> AppStrings.ui_mcp_action_view
    McpTokenScope.BookmarksWrite,
    McpTokenScope.FavoritesWrite,
    McpTokenScope.RecentsWrite -> AppStrings.ui_mcp_action_manage
    McpTokenScope.TasksControl -> AppStrings.ui_mcp_action_control
    McpTokenScope.DevicesScan -> AppStrings.ui_mcp_action_scan
    McpTokenScope.DevicesConnect,
    McpTokenScope.NetworksConnect -> AppStrings.ui_mcp_action_connect
    McpTokenScope.SyncRun -> AppStrings.ui_mcp_action_run
    McpTokenScope.FilesWrite -> AppStrings.ui_mcp_action_modify
    McpTokenScope.FilesShare -> AppStrings.ui_mcp_action_share
}

@Composable
private fun McpPermissionGroup.label(): String {
    val actions = scopes.map { scope -> scope.actionTitle() }
    return "${area.title()} · ${actions.joinToString(AppStrings.ui_mcp_scope_separator)}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpPermissionSummary(
    scopes: Set<McpTokenScope>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val level = mcpPermissionLevel(scopes)
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceContainerHighest
        level == McpPermissionLevel.ReadOnly -> MaterialTheme.colorScheme.secondaryContainer
        level == McpPermissionLevel.Operator -> MaterialTheme.colorScheme.tertiaryContainer
        level == McpPermissionLevel.Administrator -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        level == McpPermissionLevel.ReadOnly -> MaterialTheme.colorScheme.onSecondaryContainer
        level == McpPermissionLevel.Operator -> MaterialTheme.colorScheme.onTertiaryContainer
        level == McpPermissionLevel.Administrator -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.padding(McpDimensions.gap),
            verticalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
        ) {
            Text(
                text = if (enabled) level.title() else AppStrings.ui_mcp_token_disabled,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = if (enabled) level.description() else AppStrings.ui_mcp_disabled_effect,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = AppStrings.ui_mcp_permission_range,
                style = MaterialTheme.typography.labelMedium,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
                verticalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
            ) {
                mcpPermissionGroups(scopes).forEach { group ->
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = MaterialTheme.shapes.extraLarge,
                    ) {
                        Text(
                            text = group.label(),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun McpTokenCard(
    tokens: List<McpTokenRecord>,
    busy: Boolean,
    onCreate: () -> Unit,
    onEdit: (McpTokenRecord) -> Unit,
    onEnabledChange: (McpTokenRecord, Boolean) -> Unit,
    onRotate: (McpTokenRecord) -> Unit,
    onDelete: (McpTokenRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    McpSectionCard(
        title = AppStrings.ui_mcp_tokens,
        modifier = modifier,
        action = {
            IconButton(
                onClick = onCreate,
                enabled = !busy,
                modifier = Modifier.sizeIn(minWidth = McpDimensions.touchTarget, minHeight = McpDimensions.touchTarget),
            ) {
                Icon(Icons.Default.Add, contentDescription = AppStrings.ui_mcp_create_token)
            }
        },
    ) {
        Text(
            text = AppStrings.ui_mcp_tokens_description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (tokens.isEmpty()) {
            Text(
                text = AppStrings.ui_mcp_no_tokens,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        tokens.forEach { token ->
            McpTokenItemCard(
                token = token,
                onEdit = { onEdit(token) },
                onEnabledChange = { enabled -> onEnabledChange(token, enabled) },
                onRotate = { onRotate(token) },
                onDelete = { onDelete(token) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mcp_token_item_${token.lookupId}"),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun McpTokenItemCard(
    token: McpTokenRecord,
    onEdit: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onRotate: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(token.lookupId) { mutableStateOf(false) }
    val permissionLevel = mcpPermissionLevel(token.scopes)
    val statusLabel = if (token.enabled) {
        AppStrings.ui_mcp_token_enabled
    } else {
        AppStrings.ui_mcp_token_disabled
    }
    val containerColor = if (token.enabled) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val headerColor = if (token.enabled) {
        MaterialTheme.colorScheme.surfaceContainerLow
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    OutlinedCard(
        modifier = modifier,
        colors = CardDefaults.outlinedCardColors(containerColor = containerColor),
    ) {
        ListItem(
            headlineContent = {
                Text(
                    text = token.name,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            supportingContent = {
                Text(
                    text = "${AppStrings.ui_mcp_lookup_id}: ${token.lookupId}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            },
            overlineContent = {
                Text(
                    text = "$statusLabel · ${permissionLevel.title()}",
                )
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = token.enabled,
                        onCheckedChange = onEnabledChange,
                    )
                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("mcp_token_details_toggle_${token.lookupId}"),
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (expanded) {
                                AppStrings.ui_mcp_collapse_token_details
                            } else {
                                AppStrings.ui_mcp_expand_token_details
                            },
                        )
                    }
                }
            },
            colors = ListItemDefaults.colors(containerColor = headerColor),
        )

        AnimatedVisibility(
            visible = expanded,
        ) {
            Column(
                modifier = Modifier.testTag("mcp_token_details_${token.lookupId}"),
            ) {
                HorizontalDivider()
                Column(
                    modifier = Modifier.padding(McpDimensions.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
                ) {
                    McpPermissionSummary(
                        scopes = token.scopes,
                        enabled = token.enabled,
                    )
                    HorizontalDivider()
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(
                            McpDimensions.smallGap,
                            Alignment.End,
                        ),
                    ) {
                        TextButton(onClick = onEdit) {
                            Text(AppStrings.ui_edit)
                        }
                        TextButton(onClick = onRotate) {
                            Text(AppStrings.ui_mcp_rotate_token)
                        }
                        TextButton(onClick = onDelete) {
                            Text(AppStrings.ui_delete)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun McpTokenEditorDialog(
    token: McpTokenRecord?,
    onDismiss: () -> Unit,
    onConfirm: (String, Set<McpTokenScope>) -> Unit,
) {
    var name by remember(token?.lookupId) { mutableStateOf(token?.name.orEmpty()) }
    var scopes by remember(token?.lookupId) {
        mutableStateOf(token?.scopes ?: mcpPresetScopes(McpTokenPreset.ReadOnly))
    }
    val selectedPreset = McpTokenPreset.entries.firstOrNull { mcpPresetScopes(it) == scopes }
    val allPermissionGroups = remember { mcpPermissionGroups(McpTokenScope.entries.toSet()) }
    BasicAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxSize(),
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val dialogWidth = (maxWidth - McpDimensions.dialogOuterPadding * 2)
                .coerceAtLeast(1.dp)
                .coerceAtMost(McpDimensions.tokenDialogMaxWidth)
            val dialogHeight = (maxHeight - McpDimensions.dialogOuterPadding * 2)
                .coerceAtLeast(1.dp)
                .coerceAtMost(McpDimensions.tokenDialogMaxHeight)

            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(dialogWidth, dialogHeight),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = McpDimensions.dialogTonalElevation,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = McpDimensions.dialogContentPadding,
                            vertical = McpDimensions.dialogHeaderPadding,
                        ),
                        verticalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
                    ) {
                        Text(
                            text = if (token == null) {
                                AppStrings.ui_mcp_create_token
                            } else {
                                AppStrings.ui_mcp_edit_token
                            },
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = AppStrings.ui_mcp_token_editor_description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    HorizontalDivider()

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(
                            horizontal = McpDimensions.dialogContentPadding,
                            vertical = McpDimensions.dialogSectionPadding,
                        ),
                        verticalArrangement = Arrangement.spacedBy(McpDimensions.dialogSectionGap),
                    ) {
                        item(key = "token-name") {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it.take(80) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text(AppStrings.ui_mcp_token_name) },
                            )
                        }

                        item(key = "permission-presets") {
                            McpTokenEditorSection(
                                title = AppStrings.ui_mcp_quick_permissions,
                                supportingText = AppStrings.ui_mcp_quick_permissions_description,
                            ) {
                                SingleChoiceSegmentedButtonRow(
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    McpTokenPreset.entries.forEachIndexed { index, preset ->
                                        SegmentedButton(
                                            selected = selectedPreset == preset,
                                            onClick = { scopes = mcpPresetScopes(preset) },
                                            shape = SegmentedButtonDefaults.itemShape(
                                                index = index,
                                                count = McpTokenPreset.entries.size,
                                            ),
                                            label = {
                                                Text(
                                                    text = preset.title(),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        item(key = "permission-effect") {
                            McpTokenPermissionOverview(scopes = scopes)
                        }

                        item(key = "permission-groups") {
                            McpTokenEditorSection(
                                title = AppStrings.ui_mcp_scopes,
                                supportingText = AppStrings.ui_mcp_scopes_description,
                            ) {
                                McpPermissionEditorGrid(
                                    groups = allPermissionGroups,
                                    scopes = scopes,
                                    onScopesChange = { scopes = it },
                                )
                            }
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = McpDimensions.dialogContentPadding,
                                vertical = McpDimensions.dialogActionPadding,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(
                            McpDimensions.smallGap,
                            Alignment.End,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onDismiss,
                        ) {
                            Text(AppStrings.ui_cancel)
                        }
                        Button(
                            onClick = { onConfirm(name.trim(), scopes) },
                            enabled = name.isNotBlank() && scopes.isNotEmpty(),
                        ) {
                            Text(AppStrings.ui_save)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun McpTokenEditorSection(
    title: String,
    supportingText: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(McpDimensions.sectionLabelGap)) {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        content()
    }
}

@Composable
private fun McpTokenPermissionOverview(scopes: Set<McpTokenScope>) {
    val permissionLevel = mcpPermissionLevel(scopes)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        ListItem(
            headlineContent = { Text(permissionLevel.title()) },
            supportingContent = { Text(permissionLevel.description()) },
            overlineContent = {
                Text(
                    AppStrings.ui_mcp_selected_permissions_arg0.format(
                        arg0 = scopes.size.toString(),
                    )
                )
            },
            leadingContent = {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                )
            },
            colors = ListItemDefaults.colors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                headlineColor = MaterialTheme.colorScheme.onSecondaryContainer,
                supportingColor = MaterialTheme.colorScheme.onSecondaryContainer,
                overlineColor = MaterialTheme.colorScheme.onSecondaryContainer,
                leadingIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
        )
    }
}

@Composable
private fun McpPermissionEditorGrid(
    groups: List<McpPermissionGroup>,
    scopes: Set<McpTokenScope>,
    onScopesChange: (Set<McpTokenScope>) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columnCount = mcpPermissionEditorColumnCount(maxWidth)
        Column(verticalArrangement = Arrangement.spacedBy(McpDimensions.gap)) {
            groups.chunked(columnCount).forEach { groupRow ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(McpDimensions.gap),
                    verticalAlignment = Alignment.Top,
                ) {
                    groupRow.forEach { group ->
                        McpPermissionGroupCard(
                            group = group,
                            selectedScopes = scopes,
                            onScopesChange = onScopesChange,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(columnCount - groupRow.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun McpPermissionGroupCard(
    group: McpPermissionGroup,
    selectedScopes: Set<McpTokenScope>,
    onScopesChange: (Set<McpTokenScope>) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(McpDimensions.cardPadding),
            verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
        ) {
            Text(
                text = group.area.title(),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            MultiChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth(),
            ) {
                group.scopes.forEachIndexed { index, item ->
                    val selected = item in selectedScopes
                    SegmentedButton(
                        checked = selected,
                        onCheckedChange = { checked ->
                            onScopesChange(
                                if (checked) selectedScopes + item else selectedScopes - item
                            )
                        },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = group.scopes.size,
                        ),
                        label = {
                            Text(
                                text = item.actionTitle(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun McpConfirmationDialog(
    title: String,
    message: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
            ) {
                Text(AppStrings.ui_cancel)
            }
        },
    )
}

internal fun mcpAuthorizationHeaders(token: String): String =
    "Authorization: Bearer $token\nContent-Type: application/json"

@Composable
internal fun McpOneTimeSecretDialog(
    secret: String,
    onCopy: (String) -> Unit,
    onClose: () -> Unit,
) {
    val requestHeaders = remember(secret) { mcpAuthorizationHeaders(secret) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(AppStrings.ui_mcp_secret_title) },
        icon = { Icon(Icons.Default.SettingsEthernet, contentDescription = null) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
            ) {
                Text(AppStrings.ui_mcp_secret_description)
                McpCopyableCodeCard(
                    label = AppStrings.ui_mcp_complete_token,
                    value = secret,
                    onClick = { onCopy(secret) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mcp_secret_token_copy_region"),
                )
                McpCopyableCodeCard(
                    label = AppStrings.ui_mcp_request_headers,
                    value = requestHeaders,
                    onClick = { onCopy(requestHeaders) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mcp_secret_headers_copy_region"),
                )
                Text(
                    text = AppStrings.ui_mcp_secret_close_warning,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onClose,
                modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
            ) {
                Text(AppStrings.ui_close)
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onCopy(secret) },
                modifier = Modifier
                    .sizeIn(minHeight = McpDimensions.touchTarget)
                    .testTag("mcp_secret_copy_action"),
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null)
                Text(AppStrings.ui_mcp_copy_secret)
            }
        },
    )
}

@Composable
private fun McpCopyableCodeCard(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(
        onClick = onClick,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(McpDimensions.gap),
            horizontalArrangement = Arrangement.spacedBy(McpDimensions.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
            Icon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun McpTokenPreset.title(): String = when (this) {
    McpTokenPreset.ReadOnly -> AppStrings.ui_mcp_read_only
    McpTokenPreset.Operator -> AppStrings.ui_mcp_operator
    McpTokenPreset.Administrator -> AppStrings.ui_mcp_administrator
}

private object McpDimensions {
    val contentPadding = PaddingValues(16.dp)
    val cardPadding = 16.dp
    val gap = 12.dp
    val smallGap = 8.dp
    val sectionLabelGap = 4.dp
    val touchTarget = 48.dp
    val endpointPickerHeight = 360.dp
    val qrCodeSize = 240.dp
    val dialogOuterPadding = 16.dp
    val dialogContentPadding = 24.dp
    val dialogHeaderPadding = 20.dp
    val dialogSectionPadding = 20.dp
    val dialogActionPadding = 12.dp
    val dialogSectionGap = 24.dp
    val dialogTonalElevation = 6.dp
    val tokenDialogMaxWidth = 760.dp
    val tokenDialogMaxHeight = 760.dp
    val permissionGridBreakpoint = 560.dp
    const val endpointSearchThreshold = 6
}
