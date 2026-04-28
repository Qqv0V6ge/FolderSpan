package app.filemanager.ui.components.drawer

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview
@Composable
private fun AppDrawerHeaderPreview() {
    AppDrawerHeader(title = "设备") {
        TextButton(onClick = {}) { Text("编辑") }
    }
}

@Preview
@Composable
private fun AppDrawerItemPreview() {
    AppDrawerItem(
        title = "书签",
        actions = { TextButton(onClick = {}) { Text("添加") } },
        content = { Text("示例内容") }
    )
}
