package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import app.filemanager.ui.components.fields.PasswordOutlinedTextField
import app.filemanager.ui.components.menu.EditableExposedOutlinedDropdownMenu
import app.filemanager.ui.components.model.StringListUiState
import app.filemanager.ui.screen.network.NetworkEditSectionTitle

internal enum class SftpAuthType {
    Password,
    PrivateKey,
}

internal fun LazyGridScope.NetworkSftpForm(
    name: String,
    onNameChange: (String) -> Unit,
    nameError: Boolean,
    host: String,
    onHostChange: (String) -> Unit,
    hostError: Boolean,
    hostErrorMessage: String = "链接地址不能为空",
    resolvedBaseUrl: String = "",
    authType: SftpAuthType,
    onAuthTypeChange: (SftpAuthType) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    privateKey: String,
    onPrivateKeyChange: (String) -> Unit,
    knownHosts: String,
    onKnownHostsChange: (String) -> Unit,
) {
    val resolvedLabel = resolvedBaseUrl.ifBlank { host }
    val authOptions = SftpAuthType.entries.map { item -> item.label() }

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
    item(span = { GridItemSpan(maxLineSpan) }) {
        EditableExposedOutlinedDropdownMenu(
            optionsUiState = StringListUiState(authOptions),
            value = authType.label(),
            onValueChange = { label -> onAuthTypeChange(sftpAuthTypeFromLabel(label)) },
            label = { Text("认证方式") },
            singleLine = true,
            readOnly = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            label = { Text("用户名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
    when (authType) {
        SftpAuthType.Password -> {
            item(span = { GridItemSpan(maxLineSpan) }) {
                PasswordOutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = { Text("密码") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        SftpAuthType.PrivateKey -> {
            item(span = { GridItemSpan(maxLineSpan) }) {
                OutlinedTextField(
                    value = privateKey,
                    onValueChange = onPrivateKeyChange,
                    label = { Text("私钥") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    item(span = { GridItemSpan(maxLineSpan) }) {
        NetworkEditSectionTitle("SFTP 设置")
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

internal fun sftpAuthTypeFromPrivateKey(privateKey: String): SftpAuthType {
    return if (privateKey.isNotBlank()) SftpAuthType.PrivateKey else SftpAuthType.Password
}

internal fun SftpAuthType.selectedPassword(password: String): String {
    return if (this == SftpAuthType.Password) password else ""
}

internal fun SftpAuthType.selectedPrivateKey(privateKey: String): String {
    return if (this == SftpAuthType.PrivateKey) privateKey else ""
}

private fun SftpAuthType.label(): String = when (this) {
    SftpAuthType.Password -> "密码"
    SftpAuthType.PrivateKey -> "私钥"
}

private fun sftpAuthTypeFromLabel(label: String): SftpAuthType {
    return when (label) {
        "私钥" -> SftpAuthType.PrivateKey
        else -> SftpAuthType.Password
    }
}
