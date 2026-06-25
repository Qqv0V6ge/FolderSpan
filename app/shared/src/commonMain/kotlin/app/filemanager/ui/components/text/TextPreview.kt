package app.filemanager.ui.components.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview
@Composable
private fun HighlightedTextPreview() {
    HighlightedText(
        text = "文件管理器支持快速搜索",
        keyword = "搜索"
    )
}
