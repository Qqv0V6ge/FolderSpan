package com.folderspan.ui.screen.network.form

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.network.Network
import com.folderspan.service.network.*
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.ui.components.dialog.FullSizeFileSelectorDialog
import com.folderspan.ui.components.file.FileSelectorConstraints
import com.folderspan.ui.components.file.FileSelectorEntryKind
import com.folderspan.ui.components.file.FileSelectorEntryRegion
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import strings.AppStrings
import kotlin.uuid.Uuid

internal fun storageContentConfigForForm(
    protocol: String,
    values: StorageFormValues,
    existing: Network?,
): NetworkConnectionConfig? {
    val config = existing?.connectionConfig() ?: return null
    val cloud = config.extras.cloud
    val explicitScope = if (protocol == "Seafile") values.library.isNotBlank() else values.root.isNotBlank()
    return config.takeIf {
        protocol in setOf("GoogleDrive", "Dropbox", "Nextcloud", "Seafile") && explicitScope &&
            config.protocol == protocol && config.host == values.server.trim() &&
            cloud.accountId.isNotBlank() && cloud.connectionId.isNotBlank() &&
            cloud.accountId == values.account && cloud.connectionId == values.connection &&
            cloud.rootId == values.root && cloud.libraryId == values.library
    }
}

@Composable
internal fun StorageContentSection(config: NetworkConnectionConfig?) {
    val runtime = WebUiAttachment.target?.httpUrl("/").orEmpty() + "|" + WebUiAttachment.sessionToken
    key(config, runtime) {
        val scope = rememberCoroutineScope()
        var status by remember { mutableStateOf<StorageContentStatus?>(null) }
        var busy by remember { mutableStateOf(false) }
        var password by remember { mutableStateOf("") }
        var message by remember { mutableStateOf<String?>(null) }
        var selectingExport by remember { mutableStateOf<Boolean?>(null) }
        suspend fun refresh() {
            if (config != null) status = StorageContentPlatform.status(config).getOrThrow()
        }
        LaunchedEffect(config) {
            if (config != null) try { refresh() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Throwable) { message = AppStrings.storage_content_unavailable }
        }
        fun action(block: suspend () -> Unit) {
            if (busy || config == null) return
            busy = true
            message = null
            scope.launch {
                try { block() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Throwable) { message = AppStrings.storage_content_action_failed }
                finally {
                    password = ""
                    try { refresh() }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Throwable) { status = null }
                    busy = false
                }
            }
        }
        StorageContentSectionContent(
            status = status, scopeAvailable = config != null, busy = busy, password = password,
            message = message, onPassword = { password = it },
            onExport = { selectingExport = true },
            onImport = { selectingExport = false },
            onUnlock = { action { StorageContentPlatform.unlock(checkNotNull(config)).getOrThrow() } },
            onLock = { action { StorageContentPlatform.lock(checkNotNull(config)).getOrThrow() } },
            onDisable = { action { StorageContentPlatform.setEnabled(checkNotNull(config), false).getOrThrow() } },
            onEnable = { action { StorageContentPlatform.setEnabled(checkNotNull(config), true).getOrThrow() } },
        )
        selectingExport?.let { exporting ->
            StorageRecoveryFileSelector(
                exporting = exporting,
                onDismiss = { selectingExport = null; password = "" },
                onSelected = { selected ->
                    selectingExport = null
                    val pass = password.toCharArray()
                    action {
                        try {
                            val current = checkNotNull(config)
                            if (exporting) {
                                check(selected.isDirectory && !selected.isSymbolicLink)
                                if (status?.hasKey != true) {
                                    check(status?.metadataProtectionAvailable == true)
                                    StorageContentPlatform.create(current).getOrThrow()
                                }
                                val bytes = StorageContentPlatform.exportRecovery(current, pass).getOrThrow()
                                try {
                                    val destination = selected.path.trimEnd('/', '\\') + PathUtils.getPathSeparator() + "folderspan-recovery-" + Uuid.random() + ".fsekey"
                                    check(FileUtils.writeBytes(FileAccessPermission.Allowed, destination, bytes.size.toLong(), bytes, 0).getOrThrow())
                                    message = AppStrings.storage_content_exported_reselect
                                } finally { bytes.fill(0) }
                            } else {
                                val file = FileUtils.getFile(FileAccessPermission.Allowed, selected.path).getOrThrow()
                                require(!file.isDirectory && !file.isSymbolicLink && file.size in 1..1024 * 1024)
                                val bytes = FileUtils.readFileRange(FileAccessPermission.Allowed, file.path, 0, file.size).getOrThrow()
                                try {
                                    require(bytes.size.toLong() == file.size)
                                    // This checks the backup against an existing key without enabling cloud writes.
                                    StorageContentPlatform.importRecovery(current, bytes, pass).getOrThrow()
                                    message = AppStrings.storage_content_backup_verified
                                } finally { bytes.fill(0) }
                            }
                        } finally { pass.fill('\u0000') }
                    }
                },
            )
        }
    }
}

@Composable
internal fun StorageContentSectionContent(
    status: StorageContentStatus?,
    scopeAvailable: Boolean,
    busy: Boolean,
    password: String,
    message: String?,
    onPassword: (String) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onUnlock: () -> Unit,
    onLock: () -> Unit,
    onDisable: () -> Unit,
    onEnable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmingEnable by remember(status, busy, scopeAvailable) { mutableStateOf(false) }
    val canEnable = scopeAvailable && !busy && status?.available == true && !status.enabled &&
        status.metadataProtectionAvailable && status.backupVerified && status.hasKey && status.unlocked
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text(AppStrings.storage_content_title, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() })
        Text(AppStrings.storage_content_scope_notice, style = MaterialTheme.typography.bodySmall)
        Text(AppStrings.storage_content_metadata_notice, style = MaterialTheme.typography.bodySmall)
        Text(AppStrings.storage_content_loss_notice, style = MaterialTheme.typography.bodySmall)
        when {
            !scopeAvailable -> Text(AppStrings.storage_content_save_scope_first)
            status?.available != true -> Text(AppStrings.storage_content_unavailable)
            else -> {
                Text(when {
                    status.enabled && status.unlocked -> AppStrings.storage_content_enabled_unlocked
                    status.enabled -> AppStrings.storage_content_enabled_locked
                    else -> AppStrings.storage_content_disabled
                }, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (!status.metadataProtectionAvailable) {
                    Text(AppStrings.storage_content_metadata_unsupported, style = MaterialTheme.typography.bodySmall)
                }
                Text(AppStrings.storage_content_recovery_notice, style = MaterialTheme.typography.bodySmall)
                if (status.backupVerified) Text(AppStrings.storage_content_backup_verified, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = password, onValueChange = onPassword, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(AppStrings.storage_content_backup_password) },
                    supportingText = { Text(AppStrings.storage_content_password_hint) },
                    enabled = !busy, modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onExport, enabled = !busy && password.length >= 12 &&
                        (status.hasKey || status.metadataProtectionAvailable)) {
                        Text(if (status.hasKey) AppStrings.storage_content_export_backup else AppStrings.storage_content_create_export)
                    }
                    TextButton(onClick = onImport, enabled = !busy && password.length >= 12) { Text(AppStrings.storage_content_import_verify) }
                    if (status.hasKey && status.backupVerified) {
                        TextButton(onClick = if (status.unlocked) onLock else onUnlock, enabled = !busy) {
                            Text(if (status.unlocked) AppStrings.storage_content_lock else AppStrings.storage_content_unlock)
                        }
                    }
                    if (status.enabled) TextButton(onClick = onDisable, enabled = !busy) { Text(AppStrings.storage_content_disable) }
                    else TextButton(onClick = { confirmingEnable = true }, enabled = canEnable) {
                        Text(AppStrings.storage_content_enable)
                    }
                }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
    }
    if (confirmingEnable && canEnable) {
        AlertDialog(
            onDismissRequest = { confirmingEnable = false },
            title = { Text(AppStrings.storage_content_enable_confirm_title) },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(AppStrings.storage_content_enable_confirm_notice)
                    Text(AppStrings.storage_content_metadata_notice)
                    Text(AppStrings.storage_content_loss_notice)
                }
            },
            confirmButton = {
                TextButton(enabled = canEnable, onClick = {
                    if (canEnable) {
                        confirmingEnable = false
                        onEnable()
                    }
                }) { Text(AppStrings.storage_confirm_action) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingEnable = false }) { Text(AppStrings.ui_cancel) }
            },
        )
    }
}

@Composable
private fun StorageRecoveryFileSelector(exporting: Boolean, onDismiss: () -> Unit, onSelected: (FileSimpleInfo) -> Unit) {
    var selected by remember { mutableStateOf<FileSimpleInfo?>(null) }
    val constraints = remember(exporting) {
        FileSelectorConstraints(
            allowedKinds = setOf(if (exporting) FileSelectorEntryKind.Directory else FileSelectorEntryKind.File),
            maxSizeBytes = if (exporting) null else 1024 * 1024,
        )
    }
    FullSizeFileSelectorDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (exporting) AppStrings.storage_content_select_backup_folder else AppStrings.storage_content_select_backup_file) },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppStrings.ui_cancel) } },
        confirmButton = {
            TextButton(enabled = selected != null, onClick = { selected?.let(onSelected) }) { Text(AppStrings.storage_confirm_action) }
        },
    ) {
        FileSelectorEntryRegion(
            openPath = PathUtils.getHomePath(),
            isSingleSelection = true,
            onFilesSelected = { selected = it.singleOrNull() },
            selectionConstraints = constraints,
        )
    }
}


@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Preview(widthDp = 640, heightDp = 360)
@Composable
private fun StorageContentSectionPreview() {
    MaterialTheme {
        StorageContentSectionContent(
            StorageContentStatus("preview", hasKey = true, backupVerified = true,
                unlocked = true, metadataProtectionAvailable = true),
            true, false, "", null, {}, {}, {}, {}, {}, {}, {},
            modifier = Modifier.verticalScroll(rememberScrollState()),
        )
    }
}
