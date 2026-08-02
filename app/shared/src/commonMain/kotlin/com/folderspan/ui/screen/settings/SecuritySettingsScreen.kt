package com.folderspan.ui.screen.settings

import strings.AppStrings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.ui.components.dialog.CryptoKeyDialog
import com.folderspan.ui.components.dialog.SyncEncryptionKeyDialog
import com.folderspan.ui.components.dialog.TextFieldDialog
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 设置 -> 安全（二级页面）
 */
class SecuritySettingsScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        val cryptoKey by settingsState.cryptoKey.collectAsState()
        val cryptoAlgorithm by settingsState.cryptoAlgorithm.collectAsState()
        val cryptoKeyAlgorithm by settingsState.cryptoKeyAlgorithm.collectAsState()
        val cryptoKeyDigestAlgorithm by settingsState.cryptoKeyDigestAlgorithm.collectAsState()
        val cryptoIvSize by settingsState.cryptoIvSize.collectAsState()
        val syncEncryptionKeyConfigured by settingsState.syncEncryptionKeyConfigured.collectAsState()

        val showEditKeyDialog = remember { mutableStateOf(false) }
        val showSyncEncryptionKeyDialog = remember { mutableStateOf(false) }
        val showEditAlgorithmDialog = remember { mutableStateOf(false) }
        val showEditKeyAlgorithmDialog = remember { mutableStateOf(false) }
        val showEditKeyDigestAlgorithmDialog = remember { mutableStateOf(false) }
        val showEditIvSizeDialog = remember { mutableStateOf(false) }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(AppStrings.ui_safe) },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = AppStrings.ui_sync_data_encryption,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text(AppStrings.ui_sync_encryption_key) },
                        supportingContent = {
                            Text(
                                if (syncEncryptionKeyConfigured) {
                                    AppStrings.ui_sync_encryption_key_configured
                                } else {
                                    AppStrings.ui_sync_encryption_key_not_configured
                                },
                            )
                        },
                        trailingContent = {
                            IconButton(onClick = { showSyncEncryptionKeyDialog.value = true }) {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = AppStrings.ui_edit_key,
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = AppStrings.ui_local_data_encryption,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text(AppStrings.ui_encryption_key) },
                        supportingContent = { Text(AppStrings.ui_used_locally_saved_sensitive_data_without_affecting_https_file) },
                        trailingContent = {
                            IconButton(onClick = { showEditKeyDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = AppStrings.ui_edit_key)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SecuritySettingItem(
                        title = AppStrings.ui_encryption_algorithm,
                        subtitle = AppStrings.ui_current_algorithm_arg0.format(arg0 = (cryptoAlgorithm).toString()),
                        contentDescription = AppStrings.ui_editing_algorithm,
                        onClick = { showEditAlgorithmDialog.value = true }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SecuritySettingItem(
                        title = AppStrings.ui_key_algorithm,
                        subtitle = AppStrings.ui_current_algorithm_arg0.format(arg0 = (cryptoKeyAlgorithm).toString()),
                        contentDescription = AppStrings.ui_edit_key_algorithm,
                        onClick = { showEditKeyAlgorithmDialog.value = true }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SecuritySettingItem(
                        title = AppStrings.ui_summary_algorithm,
                        subtitle = AppStrings.ui_current_algorithm_arg0.format(arg0 = (cryptoKeyDigestAlgorithm).toString()),
                        contentDescription = AppStrings.ui_edit_summary_algorithm,
                        onClick = { showEditKeyDigestAlgorithmDialog.value = true }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SecuritySettingItem(
                        title = AppStrings.ui_initialization_vector_size,
                        subtitle = AppStrings.ui_current_size_arg0_bytes.format(arg0 = (cryptoIvSize).toString()),
                        contentDescription = AppStrings.ui_edit_iv_size,
                        onClick = { showEditIvSizeDialog.value = true }
                    )
                }
            }
        }

        if (showSyncEncryptionKeyDialog.value) {
            SyncEncryptionKeyDialog(
                configured = syncEncryptionKeyConfigured,
                onDismiss = { showSyncEncryptionKeyDialog.value = false },
                onConfirm = { key ->
                    if (settingsState.setSyncEncryptionKey(key)) {
                        showSyncEncryptionKeyDialog.value = false
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                message = AppStrings.ui_sync_encryption_key_saved,
                            )
                        }
                    }
                },
                onClear = {
                    settingsState.clearSyncEncryptionKey()
                    showSyncEncryptionKeyDialog.value = false
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            message = AppStrings.ui_sync_encryption_key_removed,
                        )
                    }
                },
            )
        }

        if (showEditKeyDialog.value) {
            CryptoKeyDialog(
                initText = cryptoKey,
                onDismiss = {
                    showEditKeyDialog.value = false
                },
                onConfirm = { text ->
                    showEditKeyDialog.value = false
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = AppStrings.ui_key_modifications_need_restart_application_take_effect,
                            actionLabel = AppStrings.ui_ok,
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoKey(text)
                        }
                    }
                }
            )
        }

        if (showEditAlgorithmDialog.value) {
            TextFieldDialog(
                title = AppStrings.ui_modify_encryption_algorithm,
                label = AppStrings.ui_algorithm,
                initText = cryptoAlgorithm,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, AppStrings.ui_algorithm_cannot_empty)
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditAlgorithmDialog.value = false
                if (text.isNotBlank()) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = AppStrings.ui_algorithm_modifications_require_restarting_application_take_effect,
                            actionLabel = AppStrings.ui_ok,
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoAlgorithm(text)
                        }
                    }
                }
            }
        }

        if (showEditKeyAlgorithmDialog.value) {
            TextFieldDialog(
                title = AppStrings.ui_modify_key_algorithm,
                label = AppStrings.ui_key_algorithm,
                initText = cryptoKeyAlgorithm,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, AppStrings.ui_key_algorithm_cannot_empty)
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditKeyAlgorithmDialog.value = false
                if (text.isNotBlank()) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = AppStrings.ui_key_algorithm_modifications_require_restarting_application_take_effect,
                            actionLabel = AppStrings.ui_ok,
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoKeyAlgorithm(text)
                        }
                    }
                }
            }
        }

        if (showEditKeyDigestAlgorithmDialog.value) {
            TextFieldDialog(
                title = AppStrings.ui_modify_summary_algorithm,
                label = AppStrings.ui_summary_algorithm,
                initText = cryptoKeyDigestAlgorithm,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, AppStrings.ui_digest_algorithm_cannot_empty)
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditKeyDigestAlgorithmDialog.value = false
                if (text.isNotBlank()) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = AppStrings.ui_summary_algorithm_modifications_need_restart_application_take_effect,
                            actionLabel = AppStrings.ui_ok,
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoKeyDigestAlgorithm(text)
                        }
                    }
                }
            }
        }

        if (showEditIvSizeDialog.value) {
            TextFieldDialog(
                title = AppStrings.ui_modify_initialization_vector_size,
                label = AppStrings.ui_iv_size_bytes,
                initText = cryptoIvSize.toString(),
                verifyFun = { text ->
                    val size = text.toIntOrNull()
                    when {
                        text.isBlank() -> Pair(true, AppStrings.ui_iv_size_cannot_empty)
                        size == null -> Pair(true, AppStrings.ui_invalid_number)
                        size !in 8..32 -> Pair(true, AppStrings.ui_iv_size_range_8_32_bytes)
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditIvSizeDialog.value = false
                val size = text.toIntOrNull()
                if (size != null && size in 8..32) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = AppStrings.ui_modifying_iv_size_requires_restarting_application_take_effect,
                            actionLabel = AppStrings.ui_ok,
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoIvSize(size)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SecuritySettingItem(
    title: String,
    subtitle: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            IconButton(onClick = onClick) {
                Icon(Icons.Filled.Edit, contentDescription = contentDescription)
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    )
}
