package com.folderspan.ui.components.dialog

import strings.AppStrings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.*
import com.folderspan.ui.components.file.FileIcon
import com.folderspan.ui.components.model.FileListUiState
import com.folderspan.ui.state.file.FileFilterState
import com.folderspan.ui.state.file.FileOperationState
import com.folderspan.ui.state.file.FileOperationType
import com.folderspan.ui.state.file.FileState
import org.koin.compose.koinInject
import kotlin.math.roundToInt


// 文件信息弹窗（大小统计与详情展示）
@Composable
fun FileInfoDialog(fileInfo: FileSimpleInfo, onCancel: () -> Unit) {
    val fileState = koinInject<FileState>()
    val rootPath by fileState.rootPath.collectAsState()

    val fileFilterState = koinInject<FileFilterState>()

    var errorText by remember {
        mutableStateOf("")
    }
    var totalSize by remember {
        mutableStateOf(0L)
    }
    var fileCount by remember {
        mutableStateOf(0)
    }
    var folderCount by remember {
        mutableStateOf(0)
    }
    var isTraversing by remember(fileInfo.path) {
        mutableStateOf(false)
    }

    var fullInfo by remember(fileInfo.path) { mutableStateOf<FileInfo?>(null) }
    var fullInfoError by remember { mutableStateOf("") }

    LaunchedEffect(fileInfo) launched@{
        errorText = ""
        if (fileInfo.isDirectory) {
            isTraversing = true
            try {
                val result = fileState.summarizeFileProperties(fileInfo) { summary ->
                    totalSize = summary.totalSize
                    fileCount = summary.fileCount
                    folderCount = summary.folderCount
                }
                if (result.isFailure) {
                    errorText = result.exceptionOrNull()?.message ?: ""
                }
            } finally {
                isTraversing = false
            }
        } else {
            totalSize = fileInfo.size
            fileCount = 1
            folderCount = 0
            isTraversing = false
        }
    }

    LaunchedEffect(fileInfo.path) {
        fullInfoError = ""
        val result = fileState.getFileInfo(fileInfo.path)
        if (result.isSuccess) {
            fullInfo = result.getOrNull()
        } else {
            fullInfoError = result.exceptionOrNull()?.message ?: ""
        }
    }

    AlertDialog(
        icon = { FileIcon(fileInfo) },
        title = { SelectionContainer { Text(fileInfo.name) } },
        text = {
            SelectionContainer {
                Column {
                    val progressValue =
                        if (rootPath.totalSpace <= 0) 0F else (totalSize.toFloat() / rootPath.totalSpace.toFloat())
                    LinearProgressIndicator(
                        progress = { progressValue },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .height(10.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    DisableSelection {
                        if (errorText.isNotEmpty()) {
                            Text(
                                AppStrings.ui_failed_get_size_arg0.format(arg0 = (errorText).toString()),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center
                            )
                            return@DisableSelection
                        }
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // 已用
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(
                                            Modifier
                                                .size(6.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(ProgressIndicatorDefaults.linearColor)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(AppStrings.ui_used, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${totalSize.formatFileSize()} (${(progressValue * 100).roundToInt()}%)",
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // 剩余
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(
                                            Modifier
                                                .size(6.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(ProgressIndicatorDefaults.linearTrackColor)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(AppStrings.ui_remaining, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        rootPath.freeSpace.formatFileSize(),
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // 总计
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(
                                            Modifier
                                                .size(6.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(MaterialTheme.colorScheme.outlineVariant)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(AppStrings.ui_total, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        rootPath.totalSpace.formatFileSize(),
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(Modifier.height(4.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))

                    Column(
                        Modifier.verticalScroll(
                            rememberScrollState()
                        )
                    ) {
                        Row(Modifier.fillMaxWidth().padding(4.dp)) {
                            DisableSelection {
                                Text(AppStrings.ui_location, Modifier.weight(0.3f))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(fileInfo.path.replace(fileInfo.name, ""), Modifier.weight(0.7f))
                        }
                        Row(Modifier.fillMaxWidth().padding(4.dp)) {
                            DisableSelection {
                                Text(AppStrings.ui_type, Modifier.weight(0.3f))
                            }
                            Spacer(Modifier.width(8.dp))
                            DisableSelection {
                                if (fileInfo.isDirectory) {
                                    Text(AppStrings.ui_folder, Modifier.weight(0.7f))
                                } else {
                                    val fileFilter =
                                        fileFilterState.filterFileTypes.getFilterByExtension(fileInfo.mineType)
                                    Text(
                                        AppStrings.ui_file_arg0.format(arg0 = (if (fileFilter != null) "(${fileFilter.name})" else "").toString()),
                                        Modifier.weight(0.7f)
                                    )
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(4.dp)) {
                            DisableSelection {
                                Text(AppStrings.ui_permissions, Modifier.weight(0.3f))
                            }
                            Spacer(Modifier.width(8.dp))
                            val info = fullInfo
                            if (info == null) {
                                Text(if (fullInfoError.isNotEmpty()) "-" else AppStrings.ui_loading_300ee3de, Modifier.weight(0.7f))
                            } else {
                                Text(
                                    "${info.permissions.formatPermissionsOctal()} (${info.permissions.formatPermissionsRwx()})",
                                    Modifier.weight(0.7f)
                                )
                            }
                        }
                        val info = fullInfo
                        if (info != null) {
                            if (info.user.isNotEmpty()) {
                                Row(Modifier.fillMaxWidth().padding(4.dp)) {
                                    DisableSelection { Text(AppStrings.ui_user, Modifier.weight(0.3f)) }
                                    Spacer(Modifier.width(8.dp))
                                    Text(info.user, Modifier.weight(0.7f))
                                }
                            }
                            if (info.userGroup.isNotEmpty()) {
                                Row(Modifier.fillMaxWidth().padding(4.dp)) {
                                    DisableSelection { Text(AppStrings.ui_user_group, Modifier.weight(0.3f)) }
                                    Spacer(Modifier.width(8.dp))
                                    Text(info.userGroup, Modifier.weight(0.7f))
                                }
                            }
                        }
                        val countStatusSuffix = when {
                            errorText.isNotEmpty() -> AppStrings.ui_failed_79e1b59b
                            isTraversing -> AppStrings.ui_statistical
                            else -> ""
                        }
                        if (fileCount > 0 || fileInfo.isDirectory || errorText.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth().padding(4.dp)) {
                                DisableSelection {
                                    Text(AppStrings.ui_file, Modifier.weight(0.3f))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text("$fileCount$countStatusSuffix", Modifier.weight(0.7f))
                            }
                        }
                        if (folderCount > 0 || fileInfo.isDirectory || errorText.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth().padding(4.dp)) {
                                DisableSelection {
                                    Text(AppStrings.ui_folder, Modifier.weight(0.3f))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text("$folderCount$countStatusSuffix", Modifier.weight(0.7f))
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(4.dp)) {
                            DisableSelection {
                                Text(AppStrings.ui_creation_time, Modifier.weight(0.3f))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(fileInfo.createdDate.timestampToSyncDate(), Modifier.weight(0.7f))
                        }
                        Row(Modifier.fillMaxWidth().padding(4.dp)) {
                            DisableSelection {
                                Text(AppStrings.ui_update_time, Modifier.weight(0.3f))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(fileInfo.updatedDate.timestampToSyncDate(), Modifier.weight(0.7f))
                        }
                    }
                }
            }
        },
        onDismissRequest = onCancel,
        confirmButton = {},
        dismissButton = {}
    )
}

@Composable
fun BatchFileInfoDialog(
    fileListUiState: FileListUiState,
    selectionPath: String,
    onCancel: () -> Unit,
) {
    val fileState = koinInject<FileState>()
    val rootPath by fileState.rootPath.collectAsState()

    val fileFilterState = koinInject<FileFilterState>()
    val fileInfos = fileListUiState.files

    val dialogKey = remember(fileInfos) { fileInfos.joinToString(separator = "|") { item -> item.path } }
    val selectedFileCount = remember(fileInfos) { fileInfos.count { item -> !item.isDirectory } }
    val selectedFolderCount = remember(fileInfos) { fileInfos.count { item -> item.isDirectory } }

    var errorText by remember(dialogKey) { mutableStateOf("") }
    var totalSize by remember(dialogKey) { mutableStateOf(0L) }
    var fileCount by remember(dialogKey) { mutableStateOf(selectedFileCount) }
    var folderCount by remember(dialogKey) { mutableStateOf(selectedFolderCount) }
    var isTraversing by remember(dialogKey) { mutableStateOf(false) }

    LaunchedEffect(dialogKey) {
        errorText = ""
        isTraversing = fileInfos.any { item -> item.isDirectory }

        try {
            val result = fileState.summarizeFileProperties(fileInfos) { summary ->
                totalSize = summary.totalSize
                fileCount = summary.fileCount
                folderCount = summary.folderCount
            }
            if (result.isFailure) {
                errorText = result.exceptionOrNull()?.message ?: ""
            }
        } finally {
            isTraversing = false
        }
    }

    val progressValue =
        if (rootPath.totalSpace <= 0) 0F else (totalSize.toFloat() / rootPath.totalSpace.toFloat())
    val countStatusSuffix = when {
        errorText.isNotEmpty() -> AppStrings.ui_failed_79e1b59b
        isTraversing -> AppStrings.ui_statistical
        else -> ""
    }
    val typeText = when {
        fileInfos.isEmpty() -> "-"
        selectedFolderCount == fileInfos.size -> if (fileInfos.size == 1) {
            AppStrings.ui_folder
        } else {
            AppStrings.ui_folder_arg0.format(arg0 = selectedFolderCount.toString())
        }
        selectedFileCount == fileInfos.size -> {
            val filterNames = fileInfos.mapNotNull { item ->
                fileFilterState.filterFileTypes.getFilterByExtension(item.mineType)?.name
            }.distinct()
            when {
                filterNames.size == 1 ->
                    AppStrings.ui_file_arg0_92fcc6ae.format(arg0 = filterNames.first())
                fileInfos.size == 1 -> AppStrings.ui_file
                else -> AppStrings.ui_file_arg0_item.format(arg0 = (selectedFileCount).toString())
            }
        }

        else -> AppStrings.ui_mixed_arg0_files_arg1_folders.format(arg0 = (selectedFileCount).toString(), arg1 = (selectedFolderCount).toString())
    }

    AlertDialog(
        icon = { Icon(Icons.Default.Info, null) },
        title = { SelectionContainer { Text(AppStrings.ui_properties_arg0_items.format(arg0 = (fileInfos.size).toString())) } },
        text = {
            SelectionContainer {
                Column {
                    LinearProgressIndicator(
                        progress = { progressValue },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .height(10.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    DisableSelection {
                        if (errorText.isNotEmpty()) {
                            Text(
                                AppStrings.ui_failed_get_size_arg0.format(arg0 = (errorText).toString()),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center
                            )
                            return@DisableSelection
                        }
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(
                                            Modifier
                                                .size(6.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(ProgressIndicatorDefaults.linearColor)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(AppStrings.ui_used, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${totalSize.formatFileSize()} (${(progressValue * 100).roundToInt()}%)",
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(
                                            Modifier
                                                .size(6.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(ProgressIndicatorDefaults.linearTrackColor)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(AppStrings.ui_remaining, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        rootPath.freeSpace.formatFileSize(),
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(
                                            Modifier
                                                .size(6.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(MaterialTheme.colorScheme.outlineVariant)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(AppStrings.ui_total, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        rootPath.totalSpace.formatFileSize(),
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(Modifier.height(4.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))

                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        BatchInfoRow(AppStrings.ui_location, selectionPath)
                        BatchInfoRow(AppStrings.ui_type, typeText)
                        BatchInfoRow(AppStrings.ui_project, fileInfos.size.toString())
                        BatchInfoRow(AppStrings.ui_file, "$fileCount$countStatusSuffix")
                        BatchInfoRow(AppStrings.ui_folder, "$folderCount$countStatusSuffix")
                    }
                }
            }
        },
        onDismissRequest = onCancel,
        confirmButton = {},
        dismissButton = {}
    )
}

@Composable
private fun BatchInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(4.dp)) {
        DisableSelection {
            Text(label, Modifier.weight(0.3f))
        }
        Spacer(Modifier.width(8.dp))
        Text(value, Modifier.weight(0.7f))
    }
}

// 远程文件打开确认弹窗（带“下次不再提示”选项）
@Composable
fun RemoteOpenConfirmDialog(
    initialDontShowAgain: Boolean = true,
    onConfirm: (Boolean) -> Unit,
    onCancel: (Boolean) -> Unit
) {
    var dontShowAgain by rememberSaveable(initialDontShowAgain) { mutableStateOf(initialDontShowAgain) }

    AlertDialog(
        onDismissRequest = { onCancel(dontShowAgain) },
        title = { Text(AppStrings.ui_open_remote_file) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(AppStrings.ui_file_located_remote_device_needs_downloaded_before_it_can)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = dontShowAgain,
                        onCheckedChange = { item ->  dontShowAgain = item }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(AppStrings.ui_don_t_prompt_again_next_time)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(dontShowAgain) }) {
                Text(AppStrings.ui_confirm)
            }
        },
        dismissButton = {
            TextButton(onClick = { onCancel(dontShowAgain) }) {
                Text(AppStrings.ui_cancel)
            }
        }
    )
}

@Composable
fun DeviceDropUploadConfirmDialog(
    fileCount: Int,
    targetPath: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(AppStrings.ui_copy_files) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AppStrings.ui_drag_drop_arg0_item_detected_copy_current_directory.format(arg0 = (fileCount).toString()))
                if (targetPath.isNotBlank()) {
                    Text(
                        text = targetPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(AppStrings.ui_confirm)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(AppStrings.ui_cancel)
            }
        }
    )
}

// 重命名弹窗
@Composable
fun FileRenameDialog(
    fileInfo: FileSimpleInfo,
    verifyFun: (String) -> Pair<Boolean, String>,
    onCancel: (String) -> Unit
) {
    var text by rememberSaveable { mutableStateOf(fileInfo.name) }
    val verify = verifyFun(text)

    AlertDialog(
        icon = { Icon(Icons.Outlined.Edit, null) },
        title = { Text(AppStrings.ui_rename) },
        text = {
            TextField(
                value = text,
                onValueChange = { item ->  text = item },
                label = { Text(AppStrings.ui_name) },
                isError = verify.first,
                leadingIcon = { FileIcon(fileInfo) },
                modifier = Modifier.semantics { if (verify.first) verify.second },
                trailingIcon = {
                    if (text.isNotEmpty()) {
                        IconButton({ text = "" }) {
                            Icon(Icons.Default.Close, null)
                        }
                    }
                },
                supportingText = {
                    if (verify.first) {
                        Text(
                            modifier = Modifier.fillMaxWidth(),
                            text = verify.second,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                },
            )
        },
        onDismissRequest = {},
        confirmButton = {
            TextButton(
                { onCancel(text) },
                enabled = text.isNotEmpty() && !verify.first
            ) {
                Text(AppStrings.ui_confirm)
            }
        },
        dismissButton = {
            TextButton({ onCancel("") }) {
                Text(AppStrings.ui_cancel)
            }
        }
    )
}

// 文本输入弹窗
@Composable
fun TextFieldDialog(
    title: String,
    label: String = "",
    initText: String = "",
    leadingIcon: @Composable (() -> Unit)? = null,
    verifyFun: (String) -> Pair<Boolean, String> = { _ -> Pair(false, "") },
    onCancel: (String) -> Unit
) {
    var textFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = initText,
                selection = TextRange(initText.length) // 光标位置在文本末尾
            )
        )
    }
    val focusRequester = remember { FocusRequester() }
    val verify = remember(textFieldValue.text, verifyFun) {
        verifyFun(textFieldValue.text)
    }

    AlertDialog(
        title = { Text(title) },
        text = {
            TextField(
                value = textFieldValue,
                onValueChange = { item ->  textFieldValue = item },
                label = { Text(label) },
                isError = verify.first,
                modifier = Modifier.focusRequester(focusRequester),
                leadingIcon = leadingIcon,
                trailingIcon = {
                    if (textFieldValue.text.isNotEmpty()) {
                        IconButton({
                            textFieldValue = TextFieldValue(
                                text = "",
                                selection = TextRange(0)
                            )
                        }) {
                            Icon(Icons.Default.Close, null)
                        }
                    }
                },
                supportingText = {
                    if (verify.first) {
                        Text(
                            modifier = Modifier.fillMaxWidth(),
                            text = verify.second,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                },
            )
        },
        onDismissRequest = {},
        confirmButton = {
            TextButton(
                { onCancel(textFieldValue.text) },
                enabled = textFieldValue.text.isNotEmpty() && !verify.first
            ) {
                Text(AppStrings.ui_confirm)
            }
        },
        dismissButton = {
            TextButton({ onCancel("") }) {
                Text(AppStrings.ui_cancel)
            }
        }
    )

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
}

enum class FileType {
    FILE, FOLDER
}

// 文本输入 + 类型选择弹窗
@Composable
fun TextFieldWithTypeDialog(
    title: String,
    label: String = "",
    initText: String = "",
    initType: FileType = FileType.FILE,
    leadingIcon: @Composable (() -> Unit)? = null,
    verifyFun: (String, FileType) -> Pair<Boolean, String> = { _, _ -> Pair(false, "") },
    onConfirm: (String, FileType) -> Unit,
    onCancel: () -> Unit
) {
    var textFieldValue by rememberSaveable(initText, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(
            TextFieldValue(
                text = initText,
                selection = TextRange(initText.length)
            )
        )
    }
    var selectedType by rememberSaveable(initType) { mutableStateOf(initType) }
    val focusRequester = remember { FocusRequester() }
    val verify = remember(textFieldValue.text, selectedType, verifyFun) {
        verifyFun(textFieldValue.text, selectedType)
    }

    AlertDialog(
        title = { Text(title) },
        text = {
            Column {
                TextField(
                    value = textFieldValue,
                    onValueChange = { item ->  textFieldValue = item },
                    label = { Text(label) },
                    isError = verify.first,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    leadingIcon = leadingIcon,
                    trailingIcon = {
                        if (textFieldValue.text.isNotEmpty()) {
                            IconButton({
                                textFieldValue = TextFieldValue(
                                    text = "",
                                    selection = TextRange(0)
                                )
                            }) {
                                Icon(Icons.Default.Close, null)
                            }
                        }
                    },
                    supportingText = {
                        if (verify.first) {
                            Text(
                                modifier = Modifier.fillMaxWidth(),
                                text = verify.second,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    },
                )

                // 文件类型选择器
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedType == FileType.FILE,
                        onClick = { selectedType = FileType.FILE },
                        label = { Text(AppStrings.ui_file) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (selectedType == FileType.FILE) {
                                    Icons.Default.Check
                                } else {
                                    Icons.AutoMirrored.Outlined.InsertDriveFile
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )

                    FilterChip(
                        selected = selectedType == FileType.FOLDER,
                        onClick = { selectedType = FileType.FOLDER },
                        label = { Text(AppStrings.ui_folder) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (selectedType == FileType.FOLDER) {
                                    Icons.Default.Check
                                } else {
                                    Icons.Default.Folder
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }
            }
        },
        onDismissRequest = {},
        confirmButton = {
            TextButton(
                onClick = { onConfirm(textFieldValue.text, selectedType) },
                enabled = textFieldValue.text.isNotEmpty() && !verify.first
            ) {
                Text(AppStrings.ui_confirm)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(AppStrings.ui_cancel)
            }
        }
    )

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
}

// 文件冲突处理弹窗
@Composable
fun FileWarningOperationDialog() {
    val operationState = koinInject<FileOperationState>()
    val fileFilterState = koinInject<FileFilterState>()

    AlertDialog(
        modifier = Modifier.padding(16.dp),
        onDismissRequest = {},
        title = { Text(AppStrings.ui_do_you_need_replace) },
        text = {
            LazyColumn {
                val fileOperations = operationState.files.filter { item ->  item.isConflict }

                itemsIndexed(
                    items = fileOperations,
                    key = { _, file -> "${file.src.path}->${file.dest.path}" }
                ) { index, file ->
                    Column {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(
                                top = 12.dp,
                                bottom = 14.dp
                            )
                        ) {
                            OutlinedCard {
                                ListItem(
                                    headlineContent = { Text(file.src.name) },
                                    supportingContent = { FileWarningDialogItem(file.src) },
                                    leadingContent = { FileIcon(file.src, fileFilterState = fileFilterState) },
                                    trailingContent = {
                                        Badge(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer
                                        ) { Text(AppStrings.ui_new) }
                                    },
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Icon(Icons.Default.KeyboardArrowDown, null, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.height(4.dp))
                            OutlinedCard {
                                ListItem(
                                    headlineContent = { Text(file.dest.name) },
                                    supportingContent = { FileWarningDialogItem(file.dest) },
                                    leadingContent = { FileIcon(file.dest, fileFilterState = fileFilterState) },
                                    trailingContent = {
                                        Badge { Text(AppStrings.ui_old) }
                                    },
                                )
                            }
                        }

                        FlowRow {
                            FileOperationType.entries.forEach { operationType ->
                                FilterChip(
                                    onClick = {
                                        operationState.files.indexOf(file).takeIf { item ->  item >= 0 }?.let { index ->
                                            operationState.files[index] = file.withCopy(type = operationType)
                                        }
                                    },
                                    label = {
                                        val labelText = when {
                                            file.dest.isDirectory && file.src.isDirectory -> when (operationType) {
                                                FileOperationType.Replace -> AppStrings.ui_overwrite_folder
                                                FileOperationType.Jump -> AppStrings.ui_skip_folder
                                                FileOperationType.Reserve -> AppStrings.ui_keep_folder
                                            }

                                            else -> when (operationType) {
                                                FileOperationType.Replace -> AppStrings.ui_overwrite_file
                                                FileOperationType.Jump -> AppStrings.ui_skip_files
                                                FileOperationType.Reserve -> AppStrings.ui_keep_files
                                            }
                                        }
                                        Text(labelText)
                                    },
                                    selected = file.type == operationType
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                        }

                        if (!file.dest.isDirectory && !file.src.isDirectory) return@Column

                        Spacer(Modifier.height(8.dp))

//                        Row(
//                            Modifier
//                                .toggleable(
//                                    value = file.isUseAll,
//                                    onValueChange = {
//                                        operationState.files.indexOf(file).takeIf { currentIndex -> currentIndex >= 0 }
//                                            ?.let { index ->
//                                            operationState.files[index] = file.withCopy(
//                                                isUseAll = !file.isUseAll
//                                            )
//                                        }
//                                    },
//                                    role = Role.Checkbox
//                                ),
//                            verticalAlignment = Alignment.CenterVertically
//                        ) {
//                            Checkbox(
//                                checked = file.isUseAll,
//                                onCheckedChange = null
//                            )
//                            Text(
//                                text = AppStrings.ui_apply_this_action_all_folders_files,
//                                style = MaterialTheme.typography.bodyLarge,
//                                modifier = Modifier.padding(start = 16.dp)
//                            )
//                        }
                    }

                    if (index < fileOperations.size - 1) {
                        HorizontalDivider(Modifier.padding(vertical = 16.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                operationState.updateWarningOperationDialog(false)
            }) { Text(AppStrings.ui_confirm) }
        },
        dismissButton = {
            TextButton({
                operationState.files.clear()
                operationState.updateWarningOperationDialog(false)
            }) { Text(AppStrings.ui_cancel) }
        }
    )
}

// 冲突项信息展示行
@Composable
internal fun FileWarningDialogItem(newFile: FileSimpleInfo) {
    val sizeText = remember(newFile.size, newFile.isDirectory) {
        if (newFile.isDirectory) AppStrings.ui_arg0_items.format(arg0 = (newFile.size).toString()) else newFile.size.formatFileSize()
    }
    val parentPath = remember(newFile.path, newFile.name) {
        newFile.path.replace(newFile.name, "")
    }
    Row {
        Text(sizeText, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(8.dp))
        Text(
            parentPath,
            maxLines = 1,
            style = MaterialTheme.typography.bodySmall
        )
    }
}
