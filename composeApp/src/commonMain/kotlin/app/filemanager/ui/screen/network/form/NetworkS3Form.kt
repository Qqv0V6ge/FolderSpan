package app.filemanager.ui.screen.network.form

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.filemanager.ui.components.fields.PasswordOutlinedTextField
import app.filemanager.ui.screen.network.NetworkEditSectionTitle

internal fun LazyGridScope.NetworkS3Form(
    name: String,
    onNameChange: (String) -> Unit,
    nameError: Boolean,
    endpoint: String,
    onEndpointChange: (String) -> Unit,
    endpointError: Boolean,
    endpointErrorMessage: String,
    resolvedEndpoint: String,
    accessKeyId: String,
    onAccessKeyIdChange: (String) -> Unit,
    accessKeyIdError: Boolean,
    secretAccessKey: String,
    onSecretAccessKeyChange: (String) -> Unit,
    secretAccessKeyError: Boolean,
    sessionToken: String,
    onSessionTokenChange: (String) -> Unit,
    bucket: String,
    onBucketChange: (String) -> Unit,
    bucketError: Boolean,
    region: String,
    onRegionChange: (String) -> Unit,
    regionError: Boolean,
    forcePathStyle: Boolean,
    onForcePathStyleChange: (Boolean) -> Unit,
) {
    val secretAccessKeySupportingText: (@Composable () -> Unit)? =
        if (secretAccessKeyError) {
            { Text("SecretAccessKey 不能为空", color = MaterialTheme.colorScheme.error) }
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
            modifier = Modifier.fillMaxWidth()
        )
    }
    item {
        OutlinedTextField(
            value = endpoint,
            onValueChange = onEndpointChange,
            label = { Text("Endpoint") },
            placeholder = { Text("https://s3.us-east-1.amazonaws.com") },
            isError = endpointError,
            singleLine = true,
            supportingText = {
                when {
                    endpointError -> Text(endpointErrorMessage, color = MaterialTheme.colorScheme.error)
                    endpoint.isNotBlank() -> Text("将使用 $resolvedEndpoint")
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
            value = accessKeyId,
            onValueChange = onAccessKeyIdChange,
            label = { Text("AccessKeyId") },
            isError = accessKeyIdError,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item {
        PasswordOutlinedTextField(
            value = secretAccessKey,
            onValueChange = onSecretAccessKeyChange,
            label = { Text("SecretAccessKey") },
            singleLine = true,
            supportingText = secretAccessKeySupportingText,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        PasswordOutlinedTextField(
            value = sessionToken,
            onValueChange = onSessionTokenChange,
            label = { Text("SessionToken(可选)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }

    item(span = { GridItemSpan(maxLineSpan) }) {
        NetworkEditSectionTitle("S3 设置")
    }
    item {
        OutlinedTextField(
            value = bucket,
            onValueChange = onBucketChange,
            label = { Text("Bucket") },
            isError = bucketError,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
    item {
        OutlinedTextField(
            value = region,
            onValueChange = onRegionChange,
            label = { Text("Region") },
            isError = regionError,
            singleLine = true,
            supportingText = {
                if (regionError) {
                    Text("Region 不能为空", color = MaterialTheme.colorScheme.error)
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        ListItem(
            headlineContent = { Text("Force Path Style") },
            trailingContent = {
                Switch(
                    checked = forcePathStyle,
                    onCheckedChange = onForcePathStyleChange
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}
