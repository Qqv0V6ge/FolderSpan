package app.filemanager.ui.components.dialog

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.Device
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.model.FileSelectionUiState
import app.filemanager.ui.components.model.StringListUiState
import app.filemanager.utils.scrollToItemAfterFrame
import com.seiko.imageloader.model.ImageRequest
import com.seiko.imageloader.rememberImagePainter

@Composable
fun FileShareSelectFilesDialog(
    openPath: String,
    initialSelectionUiState: FileSelectionUiState = FileSelectionUiState(),
    onDismiss: () -> Unit,
    onConfirm: (FileSelectionUiState) -> Unit
) {
    val selectedFiles = remember(initialSelectionUiState) {
        mutableStateListOf<FileSimpleInfo>().apply {
            addAll(initialSelectionUiState.files)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择分享文件") },
        text = {
            FileSelector(
                openPath = openPath,
                initialSelectionUiState = FileSelectionUiState(selectedFiles.toList()),
                onFilesSelected = { selected ->
                    selectedFiles.clear()
                    selectedFiles.addAll(selected)
                }
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(FileSelectionUiState(selectedFiles.toList())) },
                enabled = selectedFiles.isNotEmpty()
            ) {
                Text("添加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
fun FileShareMergeDialog(
    existingCount: Int,
    uniqueIncomingCount: Int,
    onReplace: () -> Unit,
    onAppend: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("更新分享列表") },
        text = {
            Column {
                Text("检测到新的分享文件。")
                Spacer(Modifier.height(8.dp))
                Text("当前列表: $existingCount 项")
                Text("新选择: $uniqueIncomingCount 项")
                Spacer(Modifier.height(8.dp))
                Text("请选择如何处理新数据：")
                Spacer(Modifier.height(4.dp))
                Text("- 替换列表：清空当前分享列表并使用新选择。", style = MaterialTheme.typography.bodySmall)
                Text("- 追加文件：仅追加列表中不存在的文件。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = onReplace) {
                Text("替换列表")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onCancel) {
                    Text("取消")
                }
                TextButton(onClick = onAppend) {
                    Text("追加文件")
                }
            }
        }
    )
}

@Composable
fun FileShareQrCodeDialog(
    data: Pair<String, ImageRequest>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        modifier = Modifier.padding(16.dp),
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painter = rememberImagePainter(data.second),
                    contentDescription = null,
                    modifier = Modifier.size(256.dp)
                )
                Spacer(Modifier.height(8.dp))
                SelectionContainer { Text(data.first) }
            }
        },
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = {}
    )
}

@Composable
fun FileShareDeviceLogDialog(
    device: Device,
    pathsUiState: StringListUiState,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("访问日志") },
        text = {
            Column {
                Text("设备: ${device.name}")
                Spacer(Modifier.height(8.dp))
                Text("设备ID: ${device.id}")
                Spacer(Modifier.height(8.dp))
                Text("请求路径 (${pathsUiState.items.size}):")
                Spacer(Modifier.height(4.dp))
                val listState = rememberLazyListState()
                LaunchedEffect(pathsUiState.items.size) {
                    if (pathsUiState.items.isNotEmpty()) {
                        listState.scrollToItemAfterFrame(pathsUiState.items.size - 1)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.heightIn(max = 200.dp)
                ) {
                    itemsIndexed(
                        items = pathsUiState.items,
                        key = { index, path -> "$index:$path" }
                    ) { index, path ->
                        Text("${index + 1} | $path", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("确定")
            }
        }
    )
}
