package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun CryptoKeyDialog(
    initText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initText) }
    var isError by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }

    fun validate(input: String): Pair<Boolean, String> {
        return when {
            input.isBlank() -> Pair(true, "密钥不能为空")
            input.length < 8 -> Pair(true, "密钥长度至少8位")
            else -> Pair(false, "")
        }
    }

    fun generateRandomKey(length: Int = 32): String {
        val charset = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        return (1..length)
            .map { charset.random() }
            .joinToString("")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改加密密钥") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { newText ->
                        text = newText
                        val (error, message) = validate(newText)
                        isError = error
                        errorMessage = message
                    },
                    label = { Text("密钥") },
                    isError = isError,
                    supportingText = if (isError) {
                        { Text(errorMessage, color = MaterialTheme.colorScheme.error) }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = {
                        text = generateRandomKey(32)
                        val (error, message) = validate(text)
                        isError = error
                        errorMessage = message
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Text("生成随机密钥")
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
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
