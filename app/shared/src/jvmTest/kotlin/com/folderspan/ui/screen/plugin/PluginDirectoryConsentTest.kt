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
import com.folderspan.plugin.PluginEndpointInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.mcp.file.FileEndpointPermissions
import strings.AppStrings
import com.folderspan.plugin.PluginFileScope
import com.folderspan.plugin.PluginManifest
import com.folderspan.plugin.PluginLicensing
import io.github.skeptick.libres.LibresSettings
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class PluginDirectoryConsentTest {
    @Test
    fun aSharePromptPermitsOneVirtualItemAndDoesNotOfferWriteAccess() = runSkikoComposeUiTest(size = Size(640f, 640f)) {
        val manifest = PluginManifest(1, "org.example.viewer", "Viewer", "1.0.0", 1, "main.js",
            permissions = setOf("files.read", "files.write"), files = PluginFileScope(setOf("share")),
            licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0")
        val initial = PluginDirectoryRule("share", "/note.txt", "share-1")
        var approved: List<PluginDirectoryRule>? = null
        setContent { MaterialTheme {
            PluginDirectoryRuleDialog(manifest, listOf(initial), { approved = it }, {}, singleRule = true, deviceWrite = true)
        } }
        onNodeWithText(AppStrings.plugin_share_read_scope).performScrollTo().assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_network_create_scope).assertDoesNotExist()
        onNodeWithText(AppStrings.plugin_directory_consent_confirm).assertIsEnabled().performClick()
        runOnIdle { assertEquals(listOf(initial), approved) }
    }

    @Test
    fun choosingAHostSourceReturnsItsExactIdWithoutChangingTheDirectoryScope() = runSkikoComposeUiTest(size = Size(640f, 640f)) {
        val manifest = PluginManifest(1, "org.example.source-picker", "Sources", "1.0.0", 1, "main.js",
            permissions = setOf("files.read"), files = PluginFileScope(setOf("network", "share")),
            licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0")
        val initial = PluginDirectoryRule("network", "/acceptance/**", "")
        val choices = listOf(
            PluginEndpointInfo(FileEndpointRef(FileProtocol.Network, "network:acceptance"), "Acceptance SFTP", "/", FileEndpointPermissions.None.copy(read = true)),
            PluginEndpointInfo(FileEndpointRef(FileProtocol.Share, "other-share"), "Other share", "/", FileEndpointPermissions.None.copy(read = true)),
        )
        var approved: List<PluginDirectoryRule>? = null
        setContent { MaterialTheme {
            PluginDirectoryRuleDialog(manifest, listOf(initial), { approved = it }, {},
                singleRule = true, availableSources = choices)
        } }
        onNodeWithText(AppStrings.plugin_directory_consent_confirm).assertIsNotEnabled()
        onNodeWithText(AppStrings.plugin_choose_endpoint_source).performScrollTo().performClick()
        onNodeWithText("Other share · other-share").assertDoesNotExist()
        onNodeWithText("Acceptance SFTP · network:acceptance").performClick()
        onNodeWithText(AppStrings.plugin_directory_consent_confirm).assertIsEnabled().performClick()
        runOnIdle { assertEquals(listOf(initial.copy(id = "network:acceptance")), approved) }
    }

    @Test
    fun purposeIsVisibleAndEditedIdentityAndPathAreReturnedWithoutDuplicatePermissions() = withLanguage("zhHans") {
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

    @Test
    fun directoryConsentLocalizesItsCopyButKeepsThePluginReasonUnchanged() {
        for (chinese in listOf(false, true)) withLanguage(if (chinese) "zhHans" else "en") {
            runSkikoComposeUiTest(size = Size(640f, 720f)) {
                val manifest = PluginManifest(1, "org.example.reports", "Reports", "1.0.0", 1, "main.js",
                    permissions = setOf("files.read"), files = PluginFileScope(setOf("local")),
                    licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0")
                val pluginReason = "Read \${report} / 读取报表"
                val pathLabel = if (chinese) "绝对目录或通配规则" else "Absolute directory path or wildcard pattern"
                val confirm = if (chinese) "确认授权" else "Grant access"
                setContent { MaterialTheme {
                    PluginDirectoryRuleDialog(manifest, listOf(PluginDirectoryRule("local", "reports")), {}, {},
                        reason = pluginReason, singleRule = true)
                } }
                onNodeWithText(if (chinese) "目录访问授权 · Reports" else "Directory access · Reports").assertIsDisplayed()
                onNodeWithText(if (chinese) "申请原因：$pluginReason" else "Reason for requesting access: $pluginReason").assertIsDisplayed()
                onNodeWithText(if (chinese) "取消" else "Cancel").assertIsDisplayed()
                onNodeWithText(if (chinese) "目录路径必须为绝对路径" else "Enter an absolute directory path.")
                    .performScrollTo().assertIsDisplayed()
                onNodeWithText(confirm).assertIsNotEnabled()
                onNode(hasSetTextAction() and hasText("reports")).performScrollTo().performTextClearance()
                onNode(hasSetTextAction() and hasText(pathLabel)).performTextInput("/data/reports")
                onNodeWithText(confirm).assertIsEnabled()
            }
        }
    }

    private inline fun withLanguage(language: String, test: () -> Unit) {
        val previousLanguage = LibresSettings.languageCode
        try {
            LibresSettings.languageCode = language
            test()
        } finally {
            LibresSettings.languageCode = previousLanguage
        }
    }
}
