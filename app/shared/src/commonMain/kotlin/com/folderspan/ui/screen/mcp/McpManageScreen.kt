package com.folderspan.ui.screen.mcp

import strings.AppStrings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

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
            McpManageResponsiveGrid(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
            ) {
                    item(key = "service", contentType = "section") {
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
                    }

                    item(key = "endpoints", contentType = "section") {
                        McpEndpointCard(
                            status = status,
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
                    }

                    item(key = "origins", contentType = "section") {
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
                    }

                    item(key = "tokens", contentType = "section") {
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
                    }
            }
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
                onCopy = {
                    scope.launch {
                        showMessage(
                            if (writeClipboardText(secret.token)) AppStrings.ui_copied else AppStrings.ui_copy_failed
                        )
                    }
                },
                onClose = { oneTimeSecret = null },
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

internal fun mcpManageColumnCount(width: Dp): Int = if (width >= 760.dp) 2 else 1

@Composable
internal fun McpManageResponsiveGrid(
    modifier: Modifier = Modifier,
    content: LazyGridScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(mcpManageColumnCount(maxWidth)),
            modifier = Modifier
                .fillMaxSize()
                .testTag("mcp_manage_grid"),
            contentPadding = McpDimensions.contentPadding,
            horizontalArrangement = Arrangement.spacedBy(McpDimensions.gap),
            verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
            content = content,
        )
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
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val endpoints = remember(status.endpoints) {
        status.endpoints.sortedWith(
            compareBy<McpAdvertisedEndpoint>({ it.scheme != "https" }, { it.host }, { it.port })
        )
    }
    McpSectionCard(
        title = AppStrings.ui_mcp_endpoints,
        modifier = modifier,
    ) {
        Text(
            text = AppStrings.ui_mcp_http_warning,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        if (endpoints.isEmpty()) {
            Text(
                text = AppStrings.ui_mcp_no_endpoints,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            endpoints.forEachIndexed { index, endpoint ->
                if (index > 0) HorizontalDivider()
                Text(
                    text = "${endpoint.scheme.uppercase()} · ${endpoint.host}",
                    style = MaterialTheme.typography.titleSmall,
                )
                McpCopyRow(
                    label = AppStrings.ui_mcp_stateful_endpoint,
                    value = endpoint.statefulUrl,
                    copyDescription = AppStrings.ui_mcp_copy_stateful,
                    onCopy = onCopy,
                )
                McpCopyRow(
                    label = AppStrings.ui_mcp_stateless_endpoint,
                    value = endpoint.statelessUrl,
                    copyDescription = AppStrings.ui_mcp_copy_stateless,
                    onCopy = onCopy,
                )
            }
        }
        status.tlsFingerprintSha256.takeIf(String::isNotBlank)?.let { fingerprint ->
            HorizontalDivider()
            McpCopyRow(
                label = AppStrings.ui_mcp_tls_fingerprint,
                value = fingerprint,
                copyDescription = AppStrings.ui_mcp_copy_fingerprint,
                onCopy = onCopy,
            )
        }
    }
}

@Composable
private fun McpCopyRow(
    label: String,
    value: String,
    copyDescription: String,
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
        IconButton(
            onClick = { onCopy(value) },
            modifier = Modifier.sizeIn(minWidth = McpDimensions.touchTarget, minHeight = McpDimensions.touchTarget),
        ) {
            Icon(Icons.Default.ContentCopy, contentDescription = copyDescription)
        }
    }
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

@OptIn(ExperimentalLayoutApi::class)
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
        if (tokens.isEmpty()) {
            Text(
                text = AppStrings.ui_mcp_no_tokens,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        tokens.forEachIndexed { index, token ->
            if (index > 0) HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(token.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${AppStrings.ui_mcp_lookup_id}: ${token.lookupId}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = token.enabled,
                    onCheckedChange = { onEnabledChange(token, it) },
                    modifier = Modifier.sizeIn(minWidth = McpDimensions.touchTarget, minHeight = McpDimensions.touchTarget),
                )
            }
            Text(
                text = token.scopes.sortedBy(McpTokenScope::value).joinToString(" · ") { it.value },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(McpDimensions.smallGap, Alignment.End),
            ) {
                TextButton(
                    onClick = { onEdit(token) },
                    modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
                ) {
                    Text(AppStrings.ui_edit)
                }
                TextButton(
                    onClick = { onRotate(token) },
                    modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
                ) {
                    Text(AppStrings.ui_mcp_rotate_token)
                }
                TextButton(
                    onClick = { onDelete(token) },
                    modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
                ) {
                    Text(AppStrings.ui_delete)
                }
            }
        }
        Button(
            onClick = onCreate,
            enabled = !busy,
            modifier = Modifier
                .fillMaxWidth()
                .sizeIn(minHeight = McpDimensions.touchTarget),
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Text(AppStrings.ui_mcp_create_token)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (token == null) AppStrings.ui_mcp_create_token else AppStrings.ui_mcp_edit_token)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(McpDimensions.gap),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(AppStrings.ui_mcp_token_name) },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
                    verticalArrangement = Arrangement.spacedBy(McpDimensions.smallGap),
                ) {
                    McpTokenPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = selectedPreset == preset,
                            onClick = { scopes = mcpPresetScopes(preset) },
                            label = { Text(preset.title()) },
                            modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
                        )
                    }
                }
                Text(
                    text = AppStrings.ui_mcp_scopes,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                )
                McpTokenScope.entries.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sizeIn(minHeight = McpDimensions.touchTarget),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = item in scopes,
                            onCheckedChange = { checked ->
                                scopes = if (checked) scopes + item else scopes - item
                            },
                        )
                        Text(item.value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim(), scopes) },
                enabled = name.isNotBlank() && scopes.isNotEmpty(),
                modifier = Modifier.sizeIn(minHeight = McpDimensions.touchTarget),
            ) {
                Text(AppStrings.ui_save)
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

@Composable
private fun McpOneTimeSecretDialog(
    secret: String,
    onCopy: () -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(AppStrings.ui_mcp_secret_title) },
        icon = { Icon(Icons.Default.SettingsEthernet, contentDescription = null) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(McpDimensions.gap)) {
                Text(AppStrings.ui_mcp_secret_description)
                SelectionContainer {
                    Text(
                        text = secret,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(McpDimensions.smallGap),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
                Text(
                    text = AppStrings.ui_mcp_secret_close_warning,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = McpDimensions.touchTarget),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                    Text(AppStrings.ui_mcp_copy_secret)
                }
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
    )
}

@Composable
private fun McpTokenPreset.title(): String = when (this) {
    McpTokenPreset.ReadOnly -> AppStrings.ui_mcp_read_only
    McpTokenPreset.Operator -> AppStrings.ui_mcp_operator
    McpTokenPreset.Administrator -> AppStrings.ui_mcp_administrator
}

private object McpDimensions {
    val contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)
    val cardPadding = 16.dp
    val gap = 12.dp
    val smallGap = 8.dp
    val touchTarget = 48.dp
}
