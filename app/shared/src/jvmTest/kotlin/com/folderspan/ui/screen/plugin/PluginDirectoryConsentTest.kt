package com.folderspan.ui.screen.plugin

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.geometry.Size
import kotlin.time.Duration.Companion.seconds
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.PluginDirectoryRule
import com.folderspan.plugin.PluginFileScope
import com.folderspan.plugin.PluginManifest
import com.folderspan.plugin.PluginLicensing
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class PluginDirectoryConsentTest {
    @Test
    fun purposeIsVisibleAndEditedIdentityAndPathAreReturnedWithoutDuplicatePermissions() {
        for ((width, height) in listOf(360 to 640, 640 to 360)) for (dark in listOf(false, true)) runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), testTimeout = 60.seconds) {
            val manifest = PluginManifest(1, "org.example.reports", "报表插件", "1.0.0", 1, "main.js",
                permissions = setOf("files.read", "files.write"), files = PluginFileScope(setOf("local", "device")), licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0")
            val initial = PluginDirectoryRule("device", "/data/projects/*/exports", "device-001")
            var approved: List<PluginDirectoryRule>? = null
            setContent { MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                PluginDirectoryRuleDialog(manifest, listOf(initial), { approved = it }, {},
                    reason = "读取导出的报表以生成汇总", singleRule = true)
            } }
            onNodeWithText("申请原因：读取导出的报表以生成汇总").assertIsDisplayed()
            onNode(hasSetTextAction() and hasText("device-001")).performScrollTo().performTextClearance()
            onNode(hasSetTextAction() and hasText("具体来源 ID（必填）")).performTextInput("device-002")
            onNode(hasSetTextAction() and hasText(initial.pattern)).performScrollTo().performTextClearance()
            onNode(hasSetTextAction() and hasText("绝对目录或通配规则")).performTextInput("/data/selected/exports")
            onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).assertCountEquals(0)
            onNodeWithText("org.example.reports · 1.0.0").assertIsDisplayed()
            val output = Path.of("build/reports/plugin-directory-access")
            Files.createDirectories(output)
            Files.write(output.resolve("consent-${width}x${height}-${if (dark) "dark" else "light"}.png"),
                encodeImage(onAllNodes(isRoot()).onLast().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
            onNodeWithText("确认授权").assertIsEnabled().performClick()
            runOnIdle { assertEquals(listOf(initial.copy(id = "device-002", pattern = "/data/selected/exports")), approved) }
        }
    }
}
