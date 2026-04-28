package app.filemanager.ui.components.buttons

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.filemanager.data.file.FileFilterSort

@Preview
@Composable
private fun SortButtonPreview() {
    SortButton(sortType = FileFilterSort.NameAsc, onUpdateSort = { _ -> })
}
