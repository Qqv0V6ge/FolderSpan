package app.filemanager.ui.components.fileshare

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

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
