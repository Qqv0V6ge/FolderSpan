package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.filemanager.ui.screen.network.NetworkEditSectionTitle

@Composable
internal fun NetworkStandardForm(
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
    showSections: Boolean,
    showPathSeparatorHint: Boolean,
    itemSpacing: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(itemSpacing)
    ) {
        if (showSections) {
            NetworkEditSectionTitle("基本信息")
        }
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text("名称") },
            isError = nameError,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = host,
            onValueChange = onHostChange,
            label = { Text("主机") },
            isError = hostError,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (showSections) {
            NetworkEditSectionTitle("认证")
        }
        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            label = { Text("用户名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text("密码") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (showSections) {
            NetworkEditSectionTitle("高级")
        }
        OutlinedTextField(
            value = pathSeparator,
            onValueChange = onPathSeparatorChange,
            label = { Text("路径分隔符") },
            singleLine = true,
            supportingText = if (showPathSeparatorHint) {
                { Text("默认 /") }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}
