package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.network.WebDavAuthType
import app.filemanager.ui.components.fields.PasswordOutlinedTextField
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu
import app.filemanager.ui.components.model.StringListUiState
import app.filemanager.ui.screen.network.NetworkEditSectionTitle

internal data class WebDavHeaderEntry(
    val key: String,
    val value: String,
)

internal val WebDavHeaderEntryListSaver = listSaver<List<WebDavHeaderEntry>, String>(
    save = { headers -> headers.flatMap { header -> listOf(header.key, header.value) } },
    restore = { values ->
        values.chunked(2).map { chunk ->
            WebDavHeaderEntry(
                key = chunk.getOrElse(0) { "" },
                value = chunk.getOrElse(1) { "" }
            )
        }
    }
)

internal fun LazyGridScope.NetworkWebDavForm(
    name: String,
    onNameChange: (String) -> Unit,
    nameError: Boolean,
    host: String,
    onHostChange: (String) -> Unit,
    hostError: Boolean,
    hostErrorMessage: String = "链接地址不能为空",
    resolvedBaseUrl: String = "",
    authType: WebDavAuthType,
    onAuthTypeChange: (WebDavAuthType) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    token: String,
    onTokenChange: (String) -> Unit,
    tokenHeaderName: String,
    onTokenHeaderNameChange: (String) -> Unit,
    tokenPrefix: String,
    onTokenPrefixChange: (String) -> Unit,
    headers: List<WebDavHeaderEntry>,
    onHeaderKeyChange: (Int, String) -> Unit,
    onHeaderValueChange: (Int, String) -> Unit,
    onAddHeader: () -> Unit,
    onRemoveHeader: (Int) -> Unit,
) {
    val resolvedLabel = resolvedBaseUrl.ifBlank { host }
    val authOptions = WebDavAuthType.entries.map { it.label() }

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
        EditableExposedDropdownMenu(
            optionsUiState = StringListUiState(authOptions),
            value = authType.label(),
            onValueChange = { label -> onAuthTypeChange(webDavAuthTypeFromLabel(label)) },
            label = { Text("认证类型") },
            singleLine = true,
            readOnly = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
    if (authType == WebDavAuthType.Basic || authType == WebDavAuthType.Digest) {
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
            PasswordOutlinedTextField(
                value = password,
                onValueChange = onPasswordChange,
                label = { Text("密码") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
    if (authType == WebDavAuthType.Token) {
        item {
            OutlinedTextField(
                value = token,
                onValueChange = onTokenChange,
                label = { Text("Token") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedTextField(
                value = tokenHeaderName,
                onValueChange = onTokenHeaderNameChange,
                label = { Text("Token Header 名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedTextField(
                value = tokenPrefix,
                onValueChange = onTokenPrefixChange,
                label = { Text("Token 前缀") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    item(span = { GridItemSpan(maxLineSpan) }) {
        NetworkEditSectionTitle("自定义 Header")
    }
    headers.forEachIndexed { index, header ->
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = header.key,
                    onValueChange = { onHeaderKeyChange(index, it) },
                    label = { Text("Header 名称") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = header.value,
                    onValueChange = { onHeaderValueChange(index, it) },
                    label = { Text("Header 值") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { onRemoveHeader(index) },
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = "删除")
                }
            }
        }
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        TextButton(onClick = onAddHeader) {
            Icon(Icons.Default.Add, contentDescription = null)
            Text("添加 Header")
        }
    }
}

private fun WebDavAuthType.label(): String = when (this) {
    WebDavAuthType.Basic -> "Basic"
    WebDavAuthType.Digest -> "Digest"
    WebDavAuthType.Token -> "Token"
}

private fun webDavAuthTypeFromLabel(label: String): WebDavAuthType {
    return when (label) {
        "Digest" -> WebDavAuthType.Digest
        "Token" -> WebDavAuthType.Token
        else -> WebDavAuthType.Basic
    }
}
