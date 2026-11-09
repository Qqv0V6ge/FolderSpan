package com.folderspan.ui.screen.network.form

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.ui.components.fields.PasswordOutlinedTextField
import kotlinx.coroutines.launch
import strings.AppStrings

@Composable
internal fun StorageContentSection(state: StorageContentFormState, modifier: Modifier = Modifier) {
    if (!state.supportedProtocol) return
    val scope = rememberCoroutineScope()
    val available = state.canConfigure
    Column(modifier.fillMaxWidth().testTag("storage-content-section"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(AppStrings.storage_content_title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (available || state.location == null || state.enabled) Switch(
                checked = state.enabled,
                enabled = !state.busy && state.config != null && (available || state.enabled),
                onCheckedChange = state::changeEnabled,
                modifier = Modifier.testTag("storage-content-toggle").semantics { contentDescription = AppStrings.storage_content_title },
            )
        }
        when {
            state.config == null -> Text(AppStrings.storage_content_complete_connection,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.location?.available == false -> Text(AppStrings.storage_content_unavailable,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.location?.writable == false -> Text(AppStrings.ui_read_only,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (available || state.canUnlock || state.location == null) {
            TextButton(
                onClick = { state.openPassword() },
                enabled = !state.busy && (available || state.canUnlock),
                modifier = Modifier.testTag("storage-content-password-entry"),
            ) {
                Text(when {
                    state.passwordReady -> AppStrings.storage_content_password_ready
                    state.status?.unlocked == true -> AppStrings.storage_content_password_unlocked
                    state.existingLocation -> AppStrings.storage_content_password_locked
                    else -> AppStrings.storage_content_set_password
                })
            }
        }
        if (state.enabled && !state.passwordReady && state.reference == null && !state.busy) {
            Text(AppStrings.storage_content_password_required, style = MaterialTheme.typography.bodySmall)
        }
        state.message?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (state.dialogVisible) AlertDialog(
        onDismissRequest = state::cancelPassword,
        modifier = Modifier.testTag("storage-content-password-dialog"),
        title = { Text(if (state.existingLocation) AppStrings.storage_content_unlock_title else AppStrings.storage_content_set_password_title) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(AppStrings.storage_content_password_notice, style = MaterialTheme.typography.bodySmall)
                Text(AppStrings.storage_content_loss_notice, style = MaterialTheme.typography.bodySmall)
                PasswordOutlinedTextField(
                    value = state.password, onValueChange = state::editPassword,
                    label = { Text(AppStrings.storage_content_password) }, singleLine = true,

                    modifier = Modifier.fillMaxWidth().testTag("storage-content-password-input"),
                )
                if (!state.existingLocation) PasswordOutlinedTextField(
                    value = state.confirmation, onValueChange = state::editConfirmation,
                    label = { Text(AppStrings.storage_content_password_confirmation) }, singleLine = true,
                    supportingText = { Text(AppStrings.storage_content_password_length) },

                    modifier = Modifier.fillMaxWidth().testTag("storage-content-password-confirmation"),
                )
                state.validationMessage?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { scope.launch { state.confirmPassword() } }, enabled = !state.busy) {
                Text(if (state.existingLocation) AppStrings.storage_content_unlock_action else AppStrings.ui_confirm)
            }
        },
        dismissButton = {
            TextButton(onClick = state::cancelPassword, enabled = !state.busy) { Text(AppStrings.ui_cancel) }
        },
    )
}
