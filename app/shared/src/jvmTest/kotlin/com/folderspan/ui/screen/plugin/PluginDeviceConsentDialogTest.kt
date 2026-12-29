package com.folderspan.ui.screen.plugin

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.PluginDirectoryRule
import com.folderspan.plugin.PluginFileScope
import com.folderspan.plugin.PluginLicensing
import com.folderspan.plugin.PluginManifest
import strings.AppStrings
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class PluginDeviceConsentDialogTest {
    private val deviceId = "workstation-27"
    private val directory = "/data/reports"
    private val manifest = PluginManifest(
        1, "org.example.reports", "Reports", "1.0.0", 1, "main.js",
        permissions = setOf("files.read", "files.write"), files = PluginFileScope(setOf("device")),
        licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0",
    )
    private val checkbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)

    @Test
    fun anInstalledDeviceRuleOnlyDisclosesMetadata() = runSkikoComposeUiTest(size = Size(640f, 720f)) {
        val rule = PluginDirectoryRule("device", "/data/**", deviceId)
        setContent { MaterialTheme {
            PluginDirectoryRuleDialog(manifest, listOf(rule), {}, {}, singleRule = true)
        } }
        onNodeWithText(AppStrings.plugin_device_metadata_only).performScrollTo().assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_directory_consent_confirm).assertIsEnabled()
        onNodeWithText(AppStrings.plugin_device_send).assertDoesNotExist()
        onNodeWithText(AppStrings.plugin_device_send_notice).assertDoesNotExist()
    }

    @Test
    fun sendingRequiresAnExactDirectoryAndUsesTheEditedDeviceAndScope() = runSkikoComposeUiTest(size = Size(640f, 720f)) {
        val rule = PluginDirectoryRule("device", "/data/**", "old-device")
        var selected: List<PluginDirectoryRule>? = null
        setContent { MaterialTheme {
            PluginDirectoryRuleDialog(manifest, listOf(rule), { selected = it }, {}, singleRule = true, deviceWrite = true)
        } }
        onNodeWithText(AppStrings.plugin_device_send_notice).performScrollTo().assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_device_read_create).performScrollTo().assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_device_send).assertIsNotEnabled()
        onNodeWithText(AppStrings.plugin_device_exact_required).performScrollTo().assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_directory_consent_confirm).assertDoesNotExist()
        onNode(hasSetTextAction() and hasText("old-device")).performScrollTo().performTextReplacement(deviceId)
        onNode(hasSetTextAction() and hasText(rule.pattern)).performScrollTo().performTextReplacement(directory)
        onNodeWithText(AppStrings.plugin_device_send).assertIsEnabled().performClick()
        runOnIdle { assertEquals(listOf(PluginDirectoryRule("device", directory, deviceId)), selected) }
    }

    @Test
    fun ownerSeesOnlyDeviceAndDirectoryAndMustOptInToCreation() {
        for (allow in listOf(false, true)) runSkikoComposeUiTest(size = Size(400f, 740f)) {
            val answers = mutableListOf<Boolean?>()
            setContent { MaterialTheme {
                PluginDeviceConsentDialog(deviceId, directory, write = true, active = true) { answers += it }
            } }
            onNodeWithText(AppStrings.plugin_device_incoming_title).assertIsDisplayed()
            onNodeWithText(AppStrings.plugin_device_plugin_id).assertDoesNotExist()
            onNodeWithText(AppStrings.plugin_device_plugin_name).assertDoesNotExist()
            onNodeWithText(deviceId).performScrollTo().assertIsDisplayed()
            onNodeWithText(directory).performScrollTo().assertIsDisplayed()
            onNodeWithText(AppStrings.ui_read_only).performScrollTo().assertIsDisplayed()
            onNode(checkbox).performScrollTo().assertIsOff()
            if (allow) {
                onNode(checkbox).performClick().assertIsOn()
                onNodeWithText(AppStrings.plugin_device_read_create).performScrollTo().assertIsDisplayed()
            }
            onNodeWithText(AppStrings.plugin_device_lifetime).performScrollTo().assertIsDisplayed()
            if (!allow) screenshot("device-owner")
            onNodeWithText(AppStrings.ui_allow).performClick()
            runOnIdle { assertEquals(listOf<Boolean?>(allow), answers) }
        }
    }

    @Test
    fun finalConsentShowsTheExactScopeAndCannotElevateIt() {
        for (write in listOf(false, true)) runSkikoComposeUiTest(size = Size(640f, 720f)) {
            val answers = mutableListOf<Boolean?>()
            setContent { MaterialTheme {
                PluginDeviceConsentDialog(deviceId, directory, write, true, manifest.name, manifest.id) { answers += it }
            } }
            onNodeWithText(AppStrings.plugin_device_final_title).assertIsDisplayed()
            for (field in listOf(manifest.name, manifest.id, deviceId, directory, pluginDeviceScope(write))) {
                onNodeWithText(field).performScrollTo().assertIsDisplayed()
            }
            onNodeWithText(AppStrings.plugin_device_lifetime).performScrollTo().assertIsDisplayed()
            onAllNodes(checkbox).assertCountEquals(0)
            if (write) screenshot("device-final")
            onNodeWithText(AppStrings.ui_allow).performClick()
            runOnIdle { assertEquals(listOf<Boolean?>(write), answers) }
        }
    }

    @Test
    fun readOnlyOwnerCannotOfferCreationAndCanDecline() = runSkikoComposeUiTest(size = Size(640f, 360f)) {
        val answers = mutableListOf<Boolean?>()
        setContent { MaterialTheme {
            PluginDeviceConsentDialog(deviceId, directory, write = false, active = true) { answers += it }
        } }
        onAllNodes(checkbox).assertCountEquals(0)
        onNodeWithText(AppStrings.ui_read_only).performScrollTo().assertIsDisplayed()
        onNodeWithText(AppStrings.ui_reject).performClick()
        runOnIdle { assertEquals(listOf<Boolean?>(null), answers) }
    }

    @Test
    fun losingFocusDiscardsConsentAndDoesNotReopenItOnReturn() = runSkikoComposeUiTest(size = Size(640f, 720f)) {
        var active by mutableStateOf(true)
        val answers = mutableListOf<Boolean?>()
        setContent { MaterialTheme {
            PluginDeviceConsentDialog(deviceId, directory, true, active) { answers += it }
        } }
        onNode(checkbox).performScrollTo().performClick().assertIsOn()
        runOnIdle { active = false }
        onNodeWithText(AppStrings.ui_allow).assertDoesNotExist()
        runOnIdle { active = true }
        onNodeWithText(AppStrings.ui_allow).assertDoesNotExist()
        runOnIdle { assertEquals(listOf<Boolean?>(null), answers) }
    }

    private fun SkikoComposeUiTest.screenshot(name: String) {
        waitForIdle()
        val output = Path.of("build/reports/plugin-directory-access")
        Files.createDirectories(output)
        Files.write(output.resolve("$name.png"),
            encodeImage(onAllNodes(isRoot()).onLast().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
    }
}
