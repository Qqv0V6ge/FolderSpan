package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import app.filemanager.ui.screen.network.NetworkEditSectionTitle

internal fun LazyGridScope.NetworkSftpForm(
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
    privateKey: String,
    onPrivateKeyChange: (String) -> Unit,
    knownHosts: String,
    onKnownHostsChange: (String) -> Unit,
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
        NetworkEditSectionTitle("SFTP 设置")
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        OutlinedTextField(
            value = privateKey,
            onValueChange = onPrivateKeyChange,
            label = { Text("私钥(可选)") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        OutlinedTextField(
            value = knownHosts,
            onValueChange = onKnownHostsChange,
            label = { Text("known_hosts(可选)") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
