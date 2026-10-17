package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.pro.domain.model.PluginCardUi
import com.folderspan.ui.theme.FolderSpanTheme
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MarketplaceLogoComposeTest {
    @Test
    fun logoLoadsAndChangingItsPathReplacesTheImage() = runSkikoComposeUiTest(size = Size(200f, 200f)) {
        var plugin by mutableStateOf(plugin(logo = "first-logo"))
        val requests = mutableListOf<String>()
        val bytes = ByteArrayOutputStream().use { output ->
            ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", output)
            output.toByteArray()
        }
        val loadLogo: suspend (String) -> ByteArray? = { requests += it; bytes }
        setContent { FolderSpanTheme { MarketplacePluginLogo(plugin, 80.dp, loadLogo) } }
        waitUntil { onAllNodesWithTag("catalog-logo-plugin").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("catalog-logo-plugin").assertIsDisplayed()
        runOnIdle { plugin = plugin.copy(logo = "second-logo") }
        waitUntil { requests.size == 2 && onAllNodesWithTag("catalog-logo-plugin").fetchSemanticsNodes().isNotEmpty() }
        runOnIdle { assertEquals(listOf("first-logo", "second-logo"), requests) }
        onNodeWithTag("catalog-logo-placeholder-plugin").assertDoesNotExist()
    }

    @Test
    fun missingFailedAndInvalidImagesKeepTheCategorySymbol() = runSkikoComposeUiTest(size = Size(200f, 200f)) {
        var plugin by mutableStateOf(plugin(logo = ""))
        val requests = mutableListOf<String>()
        val loadLogo: suspend (String) -> ByteArray? = {
            requests += it
            if (it == "invalid-image") byteArrayOf(1, 2, 3) else null
        }
        setContent { FolderSpanTheme { MarketplacePluginLogo(plugin, 80.dp, loadLogo) } }
        onNodeWithTag("catalog-logo-placeholder-plugin").assertIsDisplayed()
        runOnIdle { assertEquals(emptyList(), requests); plugin = plugin.copy(logo = "failed-image") }
        waitUntil { requests.size == 1 }
        onNodeWithTag("catalog-logo-placeholder-plugin").assertIsDisplayed()
        runOnIdle { plugin = plugin.copy(logo = "invalid-image") }
        waitUntil { requests.size == 2 }
        onNodeWithTag("catalog-logo-placeholder-plugin").assertIsDisplayed()
        onNodeWithTag("catalog-logo-plugin").assertDoesNotExist()
    }

    private fun plugin(logo: String) = PluginCardUi(
        pluginId = "plugin", title = "示例插件", category = "files", summary = "文件工具",
        rating = "0", ratingCount = "0", downloads = "0", version = "1.0.0",
        authorId = "author", status = "approved", logo = logo,
    )
}
