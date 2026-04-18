package app.filemanager.ui.components.error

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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

// 空数据错误
@Preview
@Composable
fun ErrorEmptyData(
    message: String = "找不到数据！",
    modifier: Modifier = Modifier
) {
    ErrorBase(message, modifier = modifier)
}

// 连接错误
@Preview
@Composable
fun ErrorConnection(
    message: String? = null,
    modifier: Modifier = Modifier
) {
    ErrorBase(
        text = message ?: "连接失败，请检查网络连接或设备状态",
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

@Preview
@Composable
private fun ErrorBlockPreview() {
    ErrorBlock("权限受限，无法访问")
}

@Preview
@Composable
private fun ErrorBasePreview() {
    ErrorBase("出现异常，请稍后重试")
}
