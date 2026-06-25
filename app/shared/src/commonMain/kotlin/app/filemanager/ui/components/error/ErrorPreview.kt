package app.filemanager.ui.components.error

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview
@Composable
private fun ErrorEmptyDataPreview() {
    ErrorEmptyData()
}

@Preview
@Composable
private fun ErrorConnectionPreview() {
    ErrorConnection()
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
