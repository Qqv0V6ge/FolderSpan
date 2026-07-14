package com.folderspan.ui.components.dialog

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview(name = "文件信息 · 手机", widthDp = 360, heightDp = 640)
@Composable
private fun EditorDialogPreview() {
    MaterialTheme {
        EditorDialog(
            title = "文件信息",
            onDismissRequest = {},
            actions = {
                EditorDialogAction(
                    text = "关闭",
                    onClick = {},
                )
            },
        ) {
            EditorDialogSection(title = "文件") {
                EditorDialogPropertyRow("路径", "/Documents/example.txt", monospace = true)
                EditorDialogPropertyRow("大小", "24.6 KB（25,219 字节）")
            }
            EditorDialogSection(title = "当前位置") {
                EditorDialogPropertyRow("字节偏移", "4,096")
                EditorDialogPropertyRow("行号", "128")
            }
        }
    }
}

@Preview(name = "危险确认 · 窄屏", widthDp = 360, heightDp = 480)
@Composable
private fun EditorConfirmationDialogPreview() {
    MaterialTheme {
        EditorDialog(
            title = "清空最近搜索？",
            onDismissRequest = {},
            contentScrollable = false,
            forceFullScreen = false,
            actions = {
                EditorDialogAction(
                    text = "取消",
                    onClick = {},
                )
                EditorDialogAction(
                    text = "清空全部",
                    onClick = {},
                )
            },
        ) {
            Text("清空后无法恢复，但不会影响当前查询和搜索结果。")
        }
    }
}
