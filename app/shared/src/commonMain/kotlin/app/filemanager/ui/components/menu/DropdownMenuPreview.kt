package app.filemanager.ui.components.menu

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.tooling.preview.Preview
import app.filemanager.ui.components.model.StringListUiState

@Preview
@Composable
private fun EditableExposedDropdownMenuPreview() {
    var value by remember { mutableStateOf("选项 1") }
    EditableExposedDropdownMenu(
        optionsUiState = StringListUiState(listOf("选项 1", "选项 2", "选项 3")),
        value = value,
        onValueChange = { item -> value = item },
        label = { Text("选择") }
    )
}

@Preview
@Composable
private fun EditableExposedOutlinedDropdownMenuPreview() {
    var value by remember { mutableStateOf("选项 1") }
    EditableExposedOutlinedDropdownMenu(
        optionsUiState = StringListUiState(listOf("选项 1", "选项 2", "选项 3")),
        value = value,
        onValueChange = { item -> value = item },
        label = { Text("选择") }
    )
}
