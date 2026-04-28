package app.filemanager.ui.components.bookmark

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.filemanager.ui.state.file.DrawerBookmark
import app.filemanager.ui.state.file.DrawerBookmarkType

@Preview
@Composable
private fun BookmarkListItemPreview() {
    BookmarkListItem(
        bookmark = DrawerBookmark(
            id = 1L,
            name = "下载",
            type = DrawerBookmarkType.Download,
            path = "/Downloads"
        ),
        onToggleSelect = {},
        onClick = {}
    )
}
