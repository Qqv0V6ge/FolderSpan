package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import app.filemanager.ui.screen.network.NetworkEditSectionTitle

internal fun LazyGridScope.NetworkStandardForm(
    name: String,
    onNameChange: (String) -> Unit,
    nameError: Boolean,
    host: String,
    onHostChange: (String) -> Unit,
    hostError: Boolean,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    pathSeparator: String,
    onPathSeparatorChange: (String) -> Unit,
    pathSeparatorHint: String? = null,
    resolvedBaseUrl: String = "",
    hostErrorMessage: String = "链接地址不能为空",
) {
    val resolvedLabel = resolvedBaseUrl.ifBlank { host }
    item(span = { GridItemSpan(maxLineSpan) }) {
        NetworkEditSectionTitle("基本信息")
    }
    item {
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text("名称") },
            isError = nameError,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item {
        OutlinedTextField(
            value = host,
            onValueChange = onHostChange,
            label = { Text("链接地址") },
            isError = hostError,
            singleLine = true,
            supportingText = {
                if (hostError) {
                    Text(hostErrorMessage, color = MaterialTheme.colorScheme.error)
                } else {
                    Text("将使用 $resolvedLabel")
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        NetworkEditSectionTitle("认证")
    }
    item {
        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            label = { Text("用户名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item {
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text("密码") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        NetworkEditSectionTitle("高级")
    }
    item {
        OutlinedTextField(
            value = pathSeparator,
            onValueChange = onPathSeparatorChange,
            label = { Text("路径分隔符") },
            singleLine = true,
            supportingText = pathSeparatorHint?.let { hint -> { Text(hint) } },
            modifier = Modifier.fillMaxWidth()
        )
    }
}
