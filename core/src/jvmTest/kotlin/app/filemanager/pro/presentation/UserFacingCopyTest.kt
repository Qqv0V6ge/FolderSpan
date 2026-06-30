package app.filemanager.pro.presentation

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class UserFacingCopyTest {
    @Test
    fun marketplaceDoesNotShowInternalIdsOrRepeatPageTitle() {
        val source = proSource("presentation/screen/marketplace/MarketplacePage.kt")

        assertFalse(source.contains("\"pluginId:"), "插件卡片不应展示内部插件编号。")
        assertFalse(source.contains("\"authorId:"), "插件卡片不应展示内部作者编号。")
        assertEquals(1, quotedLiteralCount(source, "插件市场"), "页面内容不应重复显示和标题相同的文案。")
    }

    @Test
    fun networkFallbackMessagesAreReadableForRegularUsers() {
        val source = proSource("data/remote/api/BaseApiService.kt")

        assertFalse(source.contains("Request failed"), "网络失败文案不应使用英文技术描述。")
        assertFalse(source.contains("Unknown error"), "未知失败文案不应使用英文技术描述。")
    }

    private fun proSource(relativePath: String): String =
        Files.readString(Path.of("src/pro/kotlin/app/filemanager/pro").resolve(relativePath))

    private fun quotedLiteralCount(source: String, text: String): Int =
        Regex("\"${Regex.escape(text)}\"").findAll(source).count()
}
