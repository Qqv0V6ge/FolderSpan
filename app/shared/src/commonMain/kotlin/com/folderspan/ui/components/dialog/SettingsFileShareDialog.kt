package com.folderspan.ui.components.dialog

import strings.AppStrings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.security.secureRandomToken
import com.folderspan.ui.components.fields.PasswordOutlinedTextField
import com.folderspan.utils.SyncEncryptionKeySettings

@Composable
fun CryptoKeyDialog(
    initText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by rememberSaveable(initText) { mutableStateOf(initText) }

    fun validate(input: String): Pair<Boolean, String> {
        return when {
            input.isBlank() -> Pair(true, AppStrings.ui_key_cannot_empty)
            input.length < 8 -> Pair(true, AppStrings.ui_key_length_must_least_8_bits)
            else -> Pair(false, "")
        }
    }

    val (isError, errorMessage) = validate(text)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.ui_modify_encryption_key) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { newText -> text = newText },
                    label = { Text(AppStrings.ui_key) },
                    isError = isError,
                    supportingText = if (isError) {
                        { Text(errorMessage, color = MaterialTheme.colorScheme.error) }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = {
                        text = secureRandomToken(16)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Text(AppStrings.ui_generate_random_keys)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!isError) {
                        onConfirm(text)
                    }
                },
                enabled = !isError && text.isNotBlank()
            ) {
                Text(AppStrings.ui_ok)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(AppStrings.ui_cancel)
            }
        }
    )
}

@Composable
fun SyncEncryptionKeyDialog(
    configured: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    onClear: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val isError = text.isNotEmpty() && !SyncEncryptionKeySettings.isValidKey(text)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.ui_sync_encryption_key_dialog_title) },
        text = {
            Column {
                Text(
                    text = AppStrings.ui_sync_encryption_key_help,
                    style = MaterialTheme.typography.bodyMedium,
                )
                PasswordOutlinedTextField(
                    value = text,
                    onValueChange = { newText -> text = newText },
                    label = { Text(AppStrings.ui_sync_encryption_key) },
                    isError = isError,
                    supportingText = {
                        Text(
                            text = if (isError) {
                                AppStrings.ui_sync_encryption_key_invalid
                            } else {
                                AppStrings.ui_sync_encryption_key_copy_warning
                            },
                            color = if (isError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
                Button(
                    onClick = { text = SyncEncryptionKeySettings.generateKey() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    Text(AppStrings.ui_generate_random_keys)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank() && !isError,
            ) {
                Text(AppStrings.ui_ok)
            }
        },
        dismissButton = {
            Row {
                if (configured) {
                    TextButton(onClick = onClear) {
                        Text(AppStrings.ui_remove_key)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(AppStrings.ui_cancel)
                }
            }
        },
    )
}
