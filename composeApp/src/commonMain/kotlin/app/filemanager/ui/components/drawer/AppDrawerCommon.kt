package app.filemanager.ui.components.drawer

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview

@Composable
fun AppDrawerItem(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    AppDrawerHeader(title = title, modifier = modifier, actions = actions)
    content()
    Spacer(Modifier.height(12.dp))
}

@Composable
fun AppDrawerHeader(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit
) {
    Row(modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp)) {
        Text(title)
        Spacer(Modifier.weight(1f))
        actions()
    }
}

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
