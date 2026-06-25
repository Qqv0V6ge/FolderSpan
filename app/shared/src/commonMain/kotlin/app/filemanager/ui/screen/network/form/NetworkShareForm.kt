package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.filemanager.ui.components.fields.PasswordOutlinedTextField
import app.filemanager.ui.screen.network.NetworkEditSectionTitle
import app.filemanager.utils.ShareNetworkLink

internal fun LazyGridScope.NetworkShareForm(
    name: String,
    onNameChange: (String) -> Unit,
    nameError: Boolean,
    showNameHint: Boolean,
    address: String,
    onAddressChange: (String) -> Unit,
    addressError: Boolean,
    addressErrorMessage: String,
    resolvedBaseUrl: String,
    password: String,
    onPasswordChange: (String) -> Unit,
    passwordLabel: String,
    parsedShare: ShareNetworkLink?,
) {
    val nameSupportingText: (@Composable () -> Unit)? =
        if (showNameHint && name.isBlank() && parsedShare != null) {
            { Text("留空将使用 ${parsedShare.hostLabel}") }
        } else {
            null
        }
    val passwordSupportingText: (@Composable () -> Unit)? =
        if (password.isBlank() && parsedShare?.password?.isNotBlank() == true) {
            { Text("检测到链接内密码") }
        } else {
            null
        }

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
            supportingText = nameSupportingText,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item {
        OutlinedTextField(
            value = address,
            onValueChange = onAddressChange,
            label = { Text("链接地址") },
            isError = addressError,
            singleLine = true,
            supportingText = {
                if (addressError) {
                    Text(addressErrorMessage, color = MaterialTheme.colorScheme.error)
                } else {
                    Text("将使用 $resolvedBaseUrl")
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        NetworkEditSectionTitle("访问凭证")
    }
    item {
        PasswordOutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text(passwordLabel) },
            singleLine = true,
            supportingText = passwordSupportingText,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
