package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import app.filemanager.ui.screen.network.NetworkEditSectionTitle

internal fun LazyGridScope.NetworkFtpForm(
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
    passiveMode: Boolean,
    onPassiveModeChange: (Boolean) -> Unit,
    ftpsEnabled: Boolean,
    onFtpsEnabledChange: (Boolean) -> Unit,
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
        NetworkEditSectionTitle("FTP 设置")
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        ListItem(
            headlineContent = { Text("被动模式") },
            trailingContent = {
                Switch(
                    checked = passiveMode,
                    onCheckedChange = onPassiveModeChange
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        ListItem(
            headlineContent = { Text("启用 FTPS") },
            trailingContent = {
                Switch(
                    checked = ftpsEnabled,
                    onCheckedChange = onFtpsEnabledChange
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}
