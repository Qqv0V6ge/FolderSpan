package app.filemanager.ui.components.dialog

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview
@Composable
private fun SearchDialogPreview() {
    SearchDialog(
        title = "搜索",
        query = "report",
        onQueryChange = { _ -> },
        onConfirm = {},
        onDismissRequest = {},
        label = "关键字",
        placeholder = "输入文件名"
    )
}
