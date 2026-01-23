package app.filemanager.ui.components.fileshare

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileShareHistory
import app.filemanager.extensions.formatFileSize
import app.filemanager.extensions.timestampToSyncDate
import app.filemanager.extensions.timestampToYMDHM
import app.filemanager.ui.state.file.FileShareStatus
import org.jetbrains.compose.ui.tooling.preview.Preview

@Composable
fun FileShareHistoryListItem(
    history: FileShareHistory,
    onDelete: () -> Unit,
    onClick: () -> Unit = {}
) {
    val statusColor = when (history.status) {
        FileShareStatus.WAITING -> MaterialTheme.colorScheme.tertiary
        FileShareStatus.SENDING -> MaterialTheme.colorScheme.secondary
        FileShareStatus.COMPLETED -> MaterialTheme.colorScheme.primary
        FileShareStatus.REJECTED -> MaterialTheme.colorScheme.error
        FileShareStatus.ERROR -> MaterialTheme.colorScheme.error
    }

    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        overlineContent = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Badge(
                    containerColor = if (history.isOutgoing) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                ) {
                    Text(if (history.isOutgoing) "发送" else "接收")
                }

                Badge(
                    containerColor = statusColor
                ) {
                    Text(
                        when (history.status) {
                            FileShareStatus.WAITING -> "等待中"
                            FileShareStatus.SENDING -> "传输中"
                            FileShareStatus.COMPLETED -> "已完成"
                            FileShareStatus.REJECTED -> "已拒绝"
                            FileShareStatus.ERROR -> "错误"
                        }
                    )
                }
            }
        },
        headlineContent = {
            Text(
                history.fileName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Row {
                Text(
                    if (history.isDirectory) {
                        "${history.fileSize}项"
                    } else {
                        history.fileSize.formatFileSize()
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    history.timestamp.timestampToYMDHM(),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        leadingContent = {
            if (history.isDirectory) {
                Icon(Icons.Default.Folder, null)
            } else {
                Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null)
            }
        },
        trailingContent = {
            IconButton(
                onClick = onDelete,
                modifier = Modifier.padding(start = 8.dp)
            ) {
                Icon(Icons.Default.Delete, "删除记录")
            }
        }
    )
}

@Composable
fun FileShareHistoryDetailDialog(
    history: FileShareHistory,
    onDismiss: () -> Unit
) {
    val statusColor = when (history.status) {
        FileShareStatus.WAITING -> MaterialTheme.colorScheme.tertiary
        FileShareStatus.SENDING -> MaterialTheme.colorScheme.secondary
        FileShareStatus.COMPLETED -> MaterialTheme.colorScheme.primary
        FileShareStatus.REJECTED -> MaterialTheme.colorScheme.error
        FileShareStatus.ERROR -> MaterialTheme.colorScheme.error
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    if (history.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text("分享详情")
            }
        },
        text = {
            Surface(
                shape = RoundedCornerShape(12.dp),
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                SelectionContainer {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier
                            .padding(16.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        FileShareHistoryDetailSection(
                            title = "文件信息",
                            icon = Icons.Default.Description
                        ) {
                            FileShareHistoryLabeledText("文件名", history.fileName)
                            FileShareHistoryLabeledText("类型", if (history.isDirectory) "文件夹" else "文件")
                            FileShareHistoryLabeledText(
                                "大小",
                                if (history.isDirectory) "${history.fileSize}项" else history.fileSize.formatFileSize()
                            )
                            FileShareHistoryLabeledText("路径", history.filePath)

                            if (history.savePath != null && !history.isOutgoing) {
                                FileShareHistoryLabeledText("保存路径", history.savePath)
                            }
                        }

                        FileShareHistoryDetailSection(
                            title = "传输信息",
                            icon = Icons.Default.SwapHoriz
                        ) {
                            FileShareHistoryLabeledText(
                                if (history.isOutgoing) "接收设备" else "发送设备",
                                if (history.isOutgoing) history.targetDeviceName else history.sourceDeviceName
                            )

                            FileShareHistoryLabeledText("时间", history.timestamp.timestampToSyncDate())

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "状态",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(80.dp)
                                )

                                Badge(
                                    containerColor = statusColor
                                ) {
                                    Text(
                                        when (history.status) {
                                            FileShareStatus.WAITING -> "等待中"
                                            FileShareStatus.SENDING -> "传输中"
                                            FileShareStatus.COMPLETED -> "已完成"
                                            FileShareStatus.REJECTED -> "已拒绝"
                                            FileShareStatus.ERROR -> "错误"
                                        },
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }

                            val errorMessage = history.errorMessage
                            if (history.status == FileShareStatus.ERROR && errorMessage != null) {
                                Spacer(Modifier.height(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Error,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(end = 8.dp)
                                        )
                                        Text(
                                            text = errorMessage,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
            Button(onClick = onDismiss) {
                Text("跳转")
            }
        }
    )
}

@Composable
fun FileShareHistoryDetailSection(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Surface(
            shape = RoundedCornerShape(8.dp),
            tonalElevation = 0.5.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
fun FileShareHistoryLabeledText(label: String, value: String?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(80.dp)
        )

        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
        } else {
            Text(
                text = "无",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private fun sampleFileShareHistory(): FileShareHistory {
    return FileShareHistory(
        id = 1L,
        fileName = "report.pdf",
        filePath = "/Documents/report.pdf",
        fileSize = 2_048_000,
        isDirectory = false,
        isOutgoing = true,
        timestamp = 0L,
        status = FileShareStatus.COMPLETED,
        errorMessage = null,
        savePath = "/Downloads/report.pdf",
        sourceDeviceId = "device-a",
        sourceDeviceName = "Pixel",
        sourceDeviceType = app.filemanager.data.main.DeviceType.Android,
        targetDeviceId = "device-b",
        targetDeviceName = "Mac",
        targetDeviceType = app.filemanager.data.main.DeviceType.JVM
    )
}

@Preview
@Composable
private fun FileShareHistoryListItemPreview() {
    FileShareHistoryListItem(
        history = sampleFileShareHistory(),
        onDelete = {}
    )
}

@Preview
@Composable
private fun FileShareHistoryDetailDialogPreview() {
    FileShareHistoryDetailDialog(
        history = sampleFileShareHistory(),
        onDismiss = {}
    )
}

@Preview
@Composable
private fun FileShareHistoryDetailSectionPreview() {
    FileShareHistoryDetailSection(
        title = "文件信息",
        icon = Icons.Default.Description
    ) {
        FileShareHistoryLabeledText("文件名", "report.pdf")
        FileShareHistoryLabeledText("大小", "2.0 MB")
    }
}

@Preview
@Composable
private fun FileShareHistoryLabeledTextPreview() {
    FileShareHistoryLabeledText("路径", "/Documents/report.pdf")
}
