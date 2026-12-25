package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.permission.PermissionIds
import com.folderspan.permission.PermissionStatus
import com.folderspan.permission.PlatformPermissionProvider
import com.folderspan.sync.rules.SyncRule
import com.folderspan.sync.rules.SyncRulePackage
import com.folderspan.sync.rules.SyncRulePackageError
import com.folderspan.sync.rules.SyncRulePackageException
import com.folderspan.ui.components.dialog.FullSizeFileSelectorDialog
import com.folderspan.ui.components.file.*
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import strings.AppStrings
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private val ruleFileSelection = FileSelectorConstraints(
    allowedKinds = setOf(FileSelectorEntryKind.File),
    allowedExtensions = setOf("fsrule"),
    maxSizeBytes = SyncRulePackage.MAX_BYTES.toLong(),
)

@Composable
internal fun RuleFileDialog(onDismiss: () -> Unit, onFile: (FileSimpleInfo) -> Unit) {
    var selected by remember { mutableStateOf<FileSimpleInfo?>(null) }
    val permission = remember { PlatformPermissionProvider.permissions().firstOrNull { it.id == PermissionIds.AllFilesAccess } }
    var denied by remember { mutableStateOf(false) }
    LaunchedEffect(permission) {
        if (permission != null) denied = PlatformPermissionProvider.status(permission) == PermissionStatus.Denied
    }
    val memory = rememberFileSelectorPathMemory(
        featureKey = "sync-rule-import",
        defaultOpenPath = PathUtils.getHomePath(),
    )
    FullSizeFileSelectorDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.sync_rule_ui_select_file) },
        dismissButton = { TextButton(onDismiss) { Text(AppStrings.ui_cancel) } },
        confirmButton = {
            Button(
                onClick = {
                    selected?.let {
                        memory.recordConfirm()
                        onFile(it)
                    }
                },
                enabled = selected != null,
            ) { Text(AppStrings.ui_confirm) }
        },
    ) {
        Column {
            if (denied && permission != null) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(AppStrings.sync_rule_ui_storage_hint, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton({
                            PlatformPermissionProvider.request(permission) { status ->
                                if (status == PermissionStatus.Granted) {
                                    selected = null
                                    denied = false
                                }
                            }
                        }, Modifier.testTag("rule-file-access")) { Text(AppStrings.ui_go_settings) }
                    }
                }
            }
            key(denied) {
                val start = remember { memory.currentBrowsedPath }
                FileSelectorEntryRegion(
                    openPath = start,
                    pathMemory = memory,
                    isSingleSelection = true,
                    onFilesSelected = { selected = it.singleOrNull() },
                    displayConstraints = FileSelectorConstraints(allowedExtensions = setOf("fsrule")),
                    selectionConstraints = ruleFileSelection,
                    emptyMessage = AppStrings.sync_rule_ui_no_files,
                )
            }
        }
    }
}

internal suspend fun readRuleFile(file: FileSimpleInfo): SyncRule = SyncRulePackage.decode(readRuleBytes(file))

internal suspend fun readRuleBytes(file: FileSimpleInfo): ByteArray = withContext(Dispatchers.Default) {
    if (file.size > SyncRulePackage.MAX_BYTES) throw SyncRulePackageException(SyncRulePackageError.TooLarge)
    require(ruleFileSelection.evaluate(file) is FileSelectorConstraintResult.Allowed)
    // Do not trust stale selector metadata, or permit growth to turn an accepted prefix into a package.
    val permission = FileAccessPermission.Allowed
    fun checkSize(size: Long) {
        if (size > SyncRulePackage.MAX_BYTES) throw SyncRulePackageException(SyncRulePackageError.TooLarge)
        if (size <= 0 || size != file.size) throw SyncRulePackageException(SyncRulePackageError.InvalidFormat)
    }
    checkSize(FileUtils.getFile(permission, file.path).getOrThrow().size)
    val data = FileUtils.readFileRange(permission, file.path, 0, file.size).getOrThrow()
    checkSize(data.size.toLong())
    checkSize(FileUtils.getFile(permission, file.path).getOrThrow().size)
    data
}

@OptIn(ExperimentalUuidApi::class)
internal suspend fun saveRuleFile(directory: String, data: ByteArray): String = withContext(Dispatchers.Default) {
    require(data.size in 1..SyncRulePackage.MAX_BYTES && directory.isNotBlank())
    val base = directory.trimEnd('/', '\\') + PathUtils.getPathSeparator()
    val name = "rule-" + Uuid.random().toString()
    val pending = "$name.part"
    val finalName = "$name.fsrule"
    val permission = FileAccessPermission.Allowed
    var moved = false
    try {
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + 64 * 1024, data.size)
            check(FileUtils.writeBytes(
                permission, base + pending, data.size.toLong(), data.copyOfRange(offset, end), offset.toLong(),
            ).getOrThrow())
            offset = end
        }
        check(FileUtils.rename(permission, directory, pending, finalName).getOrThrow())
        moved = true
        base + finalName
    } finally {
        if (!moved) withContext(NonCancellable) { FileUtils.deleteFile(permission, base + pending) }
    }
}
