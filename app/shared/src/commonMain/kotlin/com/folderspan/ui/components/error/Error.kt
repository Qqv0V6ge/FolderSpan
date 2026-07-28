package com.folderspan.ui.components.error

import strings.AppStrings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

// 空数据错误
@Composable
fun ErrorEmptyData(
    message: String = AppStrings.ui_data_not_found,
    modifier: Modifier = Modifier
) {
    ErrorBase(message, modifier = modifier)
}

// 连接错误
@Composable
fun ErrorConnection(
    message: String? = null,
    modifier: Modifier = Modifier
) {
    ErrorBase(
        text = message ?: AppStrings.ui_connection_failed_please_check_network_connection_device_status,
        imageVector = Icons.Default.CloudOff,
        modifier = modifier,
    )
}

// 静止访问错误
@Composable
fun ErrorBlock(
    message: String?,
    modifier: Modifier = Modifier
) {
    ErrorBase(message ?: "", Icons.Default.Block, modifier)
}

@Composable
fun ErrorBase(
    text: String,
    imageVector: ImageVector = Icons.Outlined.Info,
    modifier: Modifier = Modifier
) {
    Box(contentAlignment = Alignment.Center, modifier = modifier) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(imageVector, null, Modifier.size(48.dp))
            Spacer(Modifier.height(16.dp))
            SelectionContainer {
                Text(text)
            }
        }
    }
}
