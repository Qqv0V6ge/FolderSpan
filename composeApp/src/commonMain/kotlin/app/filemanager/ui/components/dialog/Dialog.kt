package app.filemanager.ui.components.dialog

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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.*
import app.filemanager.ui.components.file.FileIcon
import app.filemanager.ui.state.file.FileFilterState
import app.filemanager.ui.state.file.FileOperationState
import app.filemanager.ui.state.file.FileOperationType
import app.filemanager.ui.state.file.FileState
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
            var tempTotalSize = 0L
            var tempFileCount = 0
            var tempFolderCount = 0

            try {
                fileState.traversePath(fileInfo.path).collect { result ->
                    if (result.isSuccess) {
                        result.getOrNull()?.forEach { file ->
                            if (file.isDirectory) {
                                tempFolderCount++
                            } else {
                                tempFileCount++
                                tempTotalSize += file.size
                            }
                        }
                        totalSize = tempTotalSize
                        fileCount = tempFileCount
                        folderCount = tempFolderCount
                    } else {
                        errorText = result.exceptionOrNull()?.message ?: ""
                    }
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
                                "获取大小失败：$errorText",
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
                                        Text("已用", style = MaterialTheme.typography.labelSmall)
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
                                        Text("剩余", style = MaterialTheme.typography.labelSmall)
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
                                        Text("总计", style = MaterialTheme.typography.labelSmall)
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
                                Text("位置", Modifier.weight(0.3f))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(fileInfo.path.replace(fileInfo.name, ""), Modifier.weight(0.7f))
                        }
                        Row(Modifier.fillMaxWidth().padding(4.dp)) {
                            DisableSelection {
                                Text("类型", Modifier.weight(0.3f))
                            }
                            Spacer(Modifier.width(8.dp))
                            DisableSelection {
                                if (fileInfo.isDirectory) {
                                    Text("文件夹", Modifier.weight(0.7f))
                                } else {
                                    val fileFilter =
                                        fileFilterState.filterFileTypes.getFilterByExtension(fileInfo.mineType)
                                    Text(
                                        "文件${if (fileFilter != null) "(${fileFilter.name})" else ""}",
                                        Modifier.weight(0.7f)
                                    )
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(4.dp)) {
                            DisableSelection {
                                Text("权限", Modifier.weight(0.3f))
                            }
                            Spacer(Modifier.width(8.dp))
                            val info = fullInfo
                            if (info == null) {
                                Text(if (fullInfoError.isNotEmpty()) "-" else "加载中…", Modifier.weight(0.7f))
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
                                    DisableSelection { Text("用户", Modifier.weight(0.3f)) }
                                    Spacer(Modifier.width(8.dp))
                                    Text(info.user, Modifier.weight(0.7f))
                                }
                            }
                            if (info.userGroup.isNotEmpty()) {
                                Row(Modifier.fillMaxWidth().padding(4.dp)) {
                                    DisableSelection { Text("用户组", Modifier.weight(0.3f)) }
                                    Spacer(Modifier.width(8.dp))
                                    Text(info.userGroup, Modifier.weight(0.7f))
                                }
                            }
                        }
                        val countStatusSuffix = when {
                            errorText.isNotEmpty() -> "（失败）"
                            isTraversing -> "(统计中)"
                            else -> ""
                        }
                        if (fileCount > 0 || fileInfo.isDirectory || errorText.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth().padding(4.dp)) {
                                DisableSelection {
                                    Text("文件", Modifier.weight(0.3f))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text("$fileCount$countStatusSuffix", Modifier.weight(0.7f))
                            }
                        }
                        if (folderCount > 0 || fileInfo.isDirectory || errorText.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth().padding(4.dp)) {
                                DisableSelection {
                                    Text("文件夹", Modifier.weight(0.3f))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text("$folderCount$countStatusSuffix", Modifier.weight(0.7f))
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(4.dp)) {
                            DisableSelection {
                                Text("创建时间", Modifier.weight(0.3f))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(fileInfo.createdDate.timestampToSyncDate(), Modifier.weight(0.7f))
                        }
                        Row(Modifier.fillMaxWidth().padding(4.dp)) {
                            DisableSelection {
                                Text("更新时间", Modifier.weight(0.3f))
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
    fileInfos: List<FileSimpleInfo>,
    selectionPath: String,
    onCancel: () -> Unit,
) {
    val fileState = koinInject<FileState>()
    val rootPath by fileState.rootPath.collectAsState()

    val fileFilterState = koinInject<FileFilterState>()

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
        var tempTotalSize = fileInfos.filterNot { item -> item.isDirectory }.sumOf { item -> item.size }
        var tempFileCount = selectedFileCount
        var tempFolderCount = selectedFolderCount
        var traverseError = ""

        totalSize = tempTotalSize
        fileCount = tempFileCount
        folderCount = tempFolderCount
        isTraversing = fileInfos.any { item -> item.isDirectory }

        try {
            fileInfos.filter { item -> item.isDirectory }.forEach { fileInfo ->
                fileState.traversePath(fileInfo.path).collect { result ->
                    if (result.isSuccess) {
                        result.getOrNull()?.forEach { child ->
                            if (child.isDirectory) {
                                tempFolderCount++
                            } else {
                                tempFileCount++
                                tempTotalSize += child.size
                            }
                        }
                        totalSize = tempTotalSize
                        fileCount = tempFileCount
                        folderCount = tempFolderCount
                    } else if (traverseError.isEmpty()) {
                        traverseError = result.exceptionOrNull()?.message ?: ""
                    }
                }
            }
        } finally {
            errorText = traverseError
            isTraversing = false
        }
    }

    val progressValue =
        if (rootPath.totalSpace <= 0) 0F else (totalSize.toFloat() / rootPath.totalSpace.toFloat())
    val countStatusSuffix = when {
        errorText.isNotEmpty() -> "（失败）"
        isTraversing -> "(统计中)"
        else -> ""
    }
    val typeText = when {
        fileInfos.isEmpty() -> "-"
        selectedFolderCount == fileInfos.size -> if (fileInfos.size == 1) "文件夹" else "文件夹（$selectedFolderCount 项）"
        selectedFileCount == fileInfos.size -> {
            val filterNames = fileInfos.mapNotNull { item ->
                fileFilterState.filterFileTypes.getFilterByExtension(item.mineType)?.name
            }.distinct()
            when {
                filterNames.size == 1 -> "文件(${filterNames.first()})"
                fileInfos.size == 1 -> "文件"
                else -> "文件（$selectedFileCount 项）"
            }
        }

        else -> "混合（$selectedFileCount 个文件，$selectedFolderCount 个文件夹）"
    }

    AlertDialog(
        icon = { Icon(Icons.Default.Info, null) },
        title = { SelectionContainer { Text("属性（${fileInfos.size} 项）") } },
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
                                "获取大小失败：$errorText",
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
                                        Text("已用", style = MaterialTheme.typography.labelSmall)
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
                                        Text("剩余", style = MaterialTheme.typography.labelSmall)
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
                                        Text("总计", style = MaterialTheme.typography.labelSmall)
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
                        BatchInfoRow("位置", selectionPath)
                        BatchInfoRow("类型", typeText)
                        BatchInfoRow("项目", fileInfos.size.toString())
                        BatchInfoRow("文件", "$fileCount$countStatusSuffix")
                        BatchInfoRow("文件夹", "$folderCount$countStatusSuffix")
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
        title = { Text("打开远程文件") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("该文件位于远程设备，需要下载后才能打开。")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = dontShowAgain,
                        onCheckedChange = { item ->  dontShowAgain = item }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("下次不再提示")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(dontShowAgain) }) {
                Text("确认")
            }
        },
        dismissButton = {
            TextButton(onClick = { onCancel(dontShowAgain) }) {
                Text("取消")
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
        title = { Text("复制文件") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("检测到拖拽 $fileCount 项，是否复制到当前目录？")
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
                Text("确认")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("取消")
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
        title = { Text("重命名") },
        text = {
            TextField(
                value = text,
                onValueChange = { item ->  text = item },
                label = { Text("名称") },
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
                enabled = if (text.isEmpty()) false else !verify.first
            ) {
                Text("确认")
            }
        },
        dismissButton = {
            TextButton({ onCancel("") }) {
                Text("取消")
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
    verifyFun: suspend (String) -> Pair<Boolean, String> = { _ -> Pair(false, "") },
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
    var verify by remember { mutableStateOf(Pair(false, "")) }

    LaunchedEffect(textFieldValue.text) {
        verify = verifyFun(textFieldValue.text)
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
                enabled = if (textFieldValue.text.isEmpty()) false else !verify.first
            ) {
                Text("确认")
            }
        },
        dismissButton = {
            TextButton({ onCancel("") }) {
                Text("取消")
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

@OptIn(ExperimentalLayoutApi::class)
// 文本输入 + 类型选择弹窗
@Composable
fun TextFieldWithTypeDialog(
    title: String,
    label: String = "",
    initText: String = "",
    initType: FileType = FileType.FILE,
    leadingIcon: @Composable (() -> Unit)? = null,
    verifyFun: suspend (String, FileType) -> Pair<Boolean, String> = { _, _ -> Pair(false, "") },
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
    var verify by remember { mutableStateOf(Pair(false, "")) }

    LaunchedEffect(textFieldValue.text, selectedType) {
        verify = verifyFun(textFieldValue.text, selectedType)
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
                        label = { Text("文件") },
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
                        label = { Text("文件夹") },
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
                Text("确认")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("取消")
            }
        }
    )

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
}

@OptIn(ExperimentalLayoutApi::class)
// 文件冲突处理弹窗
@Composable
fun FileWarningOperationDialog() {
    val operationState = koinInject<FileOperationState>()

    AlertDialog(
        modifier = Modifier.padding(16.dp),
        onDismissRequest = {},
        title = { Text("是否需要替换") },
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
                                    leadingContent = { FileIcon(file.src) },
                                    trailingContent = {
                                        Badge(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer
                                        ) { Text("新") }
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
                                    leadingContent = { FileIcon(file.dest) },
                                    trailingContent = {
                                        Badge { Text("旧") }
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
                                                FileOperationType.Replace -> "覆盖文件夹"
                                                FileOperationType.Jump -> "跳过文件夹"
                                                FileOperationType.Reserve -> "保留文件夹"
                                            }

                                            else -> when (operationType) {
                                                FileOperationType.Replace -> "覆盖文件"
                                                FileOperationType.Jump -> "跳过文件"
                                                FileOperationType.Reserve -> "保留文件"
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
//                                text = "应用此操作到所有文件夹和文件",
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
            }) { Text("确认") }
        },
        dismissButton = {
            TextButton({
                operationState.files.clear()
                operationState.updateWarningOperationDialog(false)
            }) { Text("取消") }
        }
    )
}

// 冲突项信息展示行
@Composable
private fun FileWarningDialogItem(newFile: FileSimpleInfo) {
    Row {
        if (newFile.isDirectory) {
            Text("${newFile.size}项", style = MaterialTheme.typography.bodySmall)
        } else {
            Text(newFile.size.formatFileSize(), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            newFile.path.replace(newFile.name, ""),
            maxLines = 1,
            style = MaterialTheme.typography.bodySmall
        )
    }
}


@Preview
@Composable
private fun FileInfoDialogPreview(){
    FileInfoDialog(
        fileInfo = FileSimpleInfo.nullFileSimpleInfo(),
        onCancel = {}
    )
}

@Preview
@Composable
private fun RemoteOpenConfirmDialogPreview() {
    RemoteOpenConfirmDialog(
        onConfirm = { _ -> },
        onCancel = { _ -> }
    )
}

@Preview
@Composable
private fun TextFieldDialogPreview() {
    TextFieldDialog(
        title = "输入名称",
        label = "名称",
        initText = "新建文件夹",
        onCancel = { _ -> }
    )
}

@Preview
@Composable
private fun TextFieldWithTypeDialogPreview() {
    TextFieldWithTypeDialog(
        title = "新建",
        label = "名称",
        initText = "示例",
        onConfirm = { _, _ -> },
        onCancel = {}
    )
}

@Preview
@Composable
private fun FileWarningDialogItemPreview() {
    FileWarningDialogItem(
        FileSimpleInfo(
            name = "photo.png",
            isDirectory = false,
            isHidden = false,
            path = "/Pictures/photo.png",
            mineType = ".png",
            size = 2048,
            createdDate = 0,
            updatedDate = 0
        )
    )
}
