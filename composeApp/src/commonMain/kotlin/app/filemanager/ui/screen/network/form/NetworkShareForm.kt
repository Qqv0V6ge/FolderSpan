package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.filemanager.ui.screen.network.NetworkEditSectionTitle
import app.filemanager.utils.ShareNetworkLink

@Composable
internal fun NetworkShareForm(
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
    showSections: Boolean,
    itemSpacing: Dp = 8.dp,
    modifier: Modifier = Modifier,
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
            supportingText = nameSupportingText,
            modifier = Modifier.fillMaxWidth()
        )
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
        if (showSections) {
            NetworkEditSectionTitle("访问凭证")
        }
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text(passwordLabel) },
            singleLine = true,
            supportingText = passwordSupportingText,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
