package app.filemanager.ui.components.banner

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview
@Composable
private fun MaterialBannerPreview() {
    MaterialBanner(
        title = "同步完成",
        message = "已成功同步 12 个文件",
        onActionClick = {},
        onDismiss = {}
    )
}
