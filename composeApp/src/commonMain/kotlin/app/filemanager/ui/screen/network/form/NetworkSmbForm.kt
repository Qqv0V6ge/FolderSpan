package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import app.filemanager.ui.screen.network.NetworkEditSectionTitle

internal fun LazyGridScope.NetworkSmbForm(
    name: String,
    onNameChange: (String) -> Unit,
    nameError: Boolean,
    host: String,
    onHostChange: (String) -> Unit,
    hostError: Boolean,
    hostErrorMessage: String = "链接地址不能为空",
    resolvedBaseUrl: String = "",
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    pathSeparator: String,
    onPathSeparatorChange: (String) -> Unit,
    pathSeparatorHint: String? = null,
    shareName: String,
    onShareNameChange: (String) -> Unit,
    shareNameError: Boolean,
    domain: String,
    onDomainChange: (String) -> Unit,
) {
    NetworkStandardForm(
        name = name,
        onNameChange = onNameChange,
        nameError = nameError,
        host = host,
        onHostChange = onHostChange,
        hostError = hostError,
        hostErrorMessage = hostErrorMessage,
        resolvedBaseUrl = resolvedBaseUrl,
        username = username,
        onUsernameChange = onUsernameChange,
        password = password,
        onPasswordChange = onPasswordChange,
        pathSeparator = pathSeparator,
        onPathSeparatorChange = onPathSeparatorChange,
        pathSeparatorHint = pathSeparatorHint
    )

    item(span = { GridItemSpan(maxLineSpan) }) {
        NetworkEditSectionTitle("SMB 设置")
    }
    item {
        OutlinedTextField(
            value = shareName,
            onValueChange = onShareNameChange,
            label = { Text("共享名") },
            isError = shareNameError,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item {
        OutlinedTextField(
            value = domain,
            onValueChange = onDomainChange,
            label = { Text("域/工作组(可选)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
