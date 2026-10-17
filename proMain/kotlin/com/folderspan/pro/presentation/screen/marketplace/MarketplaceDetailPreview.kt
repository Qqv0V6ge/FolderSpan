package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.folderspan.pro.domain.model.MarketplaceDetail
import com.folderspan.pro.domain.model.MarketplacePackage
import com.folderspan.pro.domain.model.MarketplaceVersion
import com.folderspan.ui.theme.FolderSpanTheme

@Preview(name = "Compact", widthDp = 360, heightDp = 800)
@Preview(name = "Short landscape", widthDp = 640, heightDp = 360)
@Preview(name = "Medium", widthDp = 720, heightDp = 900)
@Preview(name = "Expanded", widthDp = 1024, heightDp = 768)
@Preview(name = "Large", widthDp = 1366, heightDp = 900)
@Preview(name = "Extra-large", widthDp = 1600, heightDp = 900)
@Composable
private fun MarketplaceDetailPreview() {
    FolderSpanTheme(dynamicColor = false) {
        Surface(Modifier.fillMaxSize()) {
            MarketplaceDetailContent(
                state = MarketplaceUiState(
                    selectedId = "org.example.rename",
                    detail = MarketplaceDetail(
                        pluginId = "org.example.rename", name = "批量重命名", authorId = "author", authorName = "FolderSpan Labs",
                        shortDescription = "从杂乱到有序，轻松整理每个文件名。",
                        description = "按规则整理文件名，支持前后缀、序号和文本替换，执行前可预览结果。",
                        isFree = true, priceMinor = 0, currency = "CNY",
                    ),
                    versions = listOf(MarketplaceVersion(1, "1.2.0", "新增序号与文本替换规则。")),
                    pack = MarketplacePackage(
                        pluginId = "org.example.rename", versionId = 1, version = "1.2.0", publishedSnapshotId = "preview",
                        quoteId = "preview", authorId = "author", priceMinor = 0, currency = "CNY", sha256 = "preview",
                        size = 1024, publicKey = "preview", platforms = listOf("android", "ios", "linux", "windows", "mac", "js", "wasm"),
                        apiVersion = 1, canInstall = true,
                    ),
                ),
                onEvent = {}, onLogin = {}, modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
