package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import org.jetbrains.compose.ui.tooling.preview.Preview

/**
 * 通用的搜索弹窗组件，用于替换各页面重复的对话框实现。
 */
@Composable
fun SearchDialog(
    title: String,
    query: String,
    onQueryChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
    confirmText: String = "搜索",
    dismissText: String? = "取消",
    onDismissButtonClick: (() -> Unit)? = null,
    label: String? = null,
    placeholder: String? = null,
    leadingIcon: (@Composable () -> Unit)? = { Icon(Icons.Default.Search, contentDescription = null) },
    showClearButton: Boolean = true,
    onClear: (() -> Unit)? = null,
    clearIcon: ImageVector = Icons.Default.Clear,
    focusOnShow: Boolean = true,
    syncQueryOnShow: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Search),
    keyboardActions: KeyboardActions = KeyboardActions(onSearch = { onConfirm() })
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        if (focusOnShow) {
            focusRequester.requestFocus()
        }
        if (syncQueryOnShow) {
            onQueryChange(query)
        }
    }

    val dismissHandler = onDismissButtonClick ?: onDismissRequest
    val clearHandler = onClear ?: { onQueryChange("") }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(title) },
        text = {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
                label = label?.let { labelText -> { Text(labelText) } },
                placeholder = placeholder?.let { placeholderText -> { Text(placeholderText) } },
                leadingIcon = leadingIcon,
                trailingIcon = {
                    if (showClearButton && query.isNotEmpty()) {
                        IconButton(onClick = clearHandler) {
                            Icon(clearIcon, contentDescription = null)
                        }
                    }
                },
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText)
            }
        },
        dismissButton = dismissText?.let { text ->
            {
                TextButton(onClick = dismissHandler) {
                    Text(text)
                }
            }
        }
    )
}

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
