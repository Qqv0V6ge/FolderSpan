package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.plugin.*
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.ui.components.pagestate.PageStateTestTags
import io.github.skeptick.libres.LibresSettings
import kotlinx.serialization.json.Json
import kotlin.test.*
import strings.AppStrings
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class PluginAuthorizationFeedbackTest {
    @Test
    fun switchingAccountsHidesTheOldPageAndLateRefundFactsIncludingAnAToBToARoundTrip() = runDesktopComposeUiTest(width = 600, height = 700) {
        var generation by mutableStateOf(1L)
        var runtime by mutableStateOf(PluginRunState("running", generation = 8, authorizationGeneration = 1))
        val tree = validatePluginUiTree(Json.parseToJsonElement("""{"type":"Text","text":"Account A private page"}"""), emptySet())
        setContent { MaterialTheme {
            val visible = runtime.forAuthorizationGeneration(generation)
            PluginPageContent("Licensed plugin", pluginPageViewState(true, null, null, visible, false, true), tree,
                emptyMap(), remember { SnackbarHostState() }, {}, {}, {},
                authorizationFailure = visible.authorizationFailure, onAuthorizationRecovery = {})
        } }
        onNodeWithText("Account A private page").assertIsDisplayed()
        runOnIdle { generation = 2 }
        onNodeWithText("Account A private page").assertDoesNotExist()
        onNodeWithText(AppStrings.plugin_license_account_title).assertIsDisplayed()
        runOnIdle { runtime = PluginRunState("blocked", "Account A private refund", 8, PluginLicenseFailure.REFUNDED, 1) }
        for (next in listOf(2L, 3L)) {
            runOnIdle { generation = next }
            onNodeWithText(AppStrings.plugin_license_account_title).assertIsDisplayed()
            onNodeWithText(AppStrings.plugin_license_sign_in).assertHasClickAction()
            onNodeWithText(AppStrings.plugin_license_refunded_title).assertDoesNotExist()
            onNodeWithText(AppStrings.plugin_license_orders).assertDoesNotExist()
            onNodeWithText("Account A private refund").assertDoesNotExist()
            onNodeWithText("Account A private page").assertDoesNotExist()
        }
    }

    private fun screenshot(name: String, image: ImageBitmap) {
        val output = Path.of("build/reports/paid-plugin-authorization")
        Files.createDirectories(output)
        Files.write(output.resolve(name), encodeImage(image, ImageFormat.Png).getOrThrow().bytes)
    }

    @Test
    fun closingTheForegroundNoticeKeepsTheBlockedPageAndRepeatedFailuresDoNotReopenIt() = runDesktopComposeUiTest(width = 600, height = 700) {
        val id = "org.test.licensed"
        val blocked = PluginRunState("blocked", generation = 8,
            authorizationFailure = PluginLicenseFailure.REFUNDED, authorizationGeneration = 3)
        var states by mutableStateOf(mapOf(id to blocked))
        var foreground by mutableStateOf(false)
        var manage = 0
        setContent { MaterialTheme {
            Box(Modifier.testTag("persistent-reason")) { PluginAuthorizationFeedback(PluginLicenseFailure.REFUNDED) }
            PluginAuthorizationNoticeHost(states, mapOf(id to "Licensed plugin"), foreground, { manage++ })
        } }
        onNodeWithTag("plugin-authorization-dialog").assertDoesNotExist()
        runOnIdle { foreground = true }
        onNodeWithTag("plugin-authorization-dialog").assertIsDisplayed()
        screenshot("foreground-stop-dialog.png", onNodeWithTag("plugin-authorization-dialog").captureToImage())
        onNodeWithText(AppStrings.ui_close).performClick()
        onNodeWithTag("plugin-authorization-dialog").assertDoesNotExist()
        onNodeWithTag("persistent-reason").assertIsDisplayed()
        runOnIdle { states = mapOf(id to blocked.copy(message = "Repeated denial")) }
        onNodeWithTag("plugin-authorization-dialog").assertDoesNotExist()
        runOnIdle { states = mapOf(id to blocked.copy(generation = 9)) }
        onNodeWithTag("plugin-authorization-dialog").assertDoesNotExist()
        assertEquals(blocked.authorizationFailure, states[id]?.authorizationFailure)
        assertEquals(0, manage)
        runOnIdle { foreground = false; states = mapOf(id to blocked.copy(generation = 9, authorizationFailure = PluginLicenseFailure.REVOKED)) }
        onNodeWithTag("plugin-authorization-dialog").assertDoesNotExist()
        runOnIdle { foreground = true }
        onNodeWithTag("plugin-authorization-dialog").assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_license_manage).performClick()
        assertEquals(1, manage)
        onNodeWithTag("plugin-authorization-dialog").assertDoesNotExist()
        assertEquals(PluginLicenseFailure.REVOKED, states[id]?.authorizationFailure)
        runOnIdle { states = mapOf(id to PluginRunState("running", generation = 10)) }
        onNodeWithTag("plugin-authorization-dialog").assertDoesNotExist()
        runOnIdle { states = mapOf(id to blocked.copy(generation = 10)) }
        onNodeWithTag("plugin-authorization-dialog").assertIsDisplayed()
        onNodeWithText(AppStrings.ui_close).performClick()
    }

    @Test
    fun everyReasonHasPersistentLocalizedTextAndAnHonestRecoveryAction() {
        val previous = LibresSettings.languageCode
        try {
            for (language in listOf("en", "zhHans")) {
                LibresSettings.languageCode = language
                runDesktopComposeUiTest(width = 600, height = 700) {
                    var reason by mutableStateOf(PluginLicenseFailure.ACCOUNT_REQUIRED)
                    var recovery: PluginAuthorizationRecovery? = null
                    setContent { MaterialTheme { PluginAuthorizationFeedback(reason, onRecover = { recovery = it }) } }
                    for (next in PluginLicenseFailure.entries) {
                        runOnIdle { reason = next; recovery = null }
                        val message = pluginAuthorizationMessage(next)
                        onNodeWithText(message.title).assertIsDisplayed()
                        onNodeWithText(message.body).assertIsDisplayed()
                        onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive)).assertExists()
                        if (message.actionLabel != null) {
                            onNodeWithText(message.actionLabel).assertHasClickAction().performClick()
                            runOnIdle { assertEquals(message.recovery, recovery) }
                            onNodeWithText(message.body).assertIsDisplayed()
                            if (next == PluginLicenseFailure.PURCHASE_REQUIRED) {
                                onNodeWithText(AppStrings.plugin_license_sign_in).performClick()
                                runOnIdle { assertEquals(PluginAuthorizationRecovery.SignIn, recovery) }
                                onNodeWithText(message.body).assertIsDisplayed()
                            }
                            if (next == PluginLicenseFailure.ACCOUNT_REQUIRED || next == PluginLicenseFailure.DEVICE_PROOF_INVALID) {
                                onNodeWithText(AppStrings.plugin_license_retry).performClick()
                                runOnIdle { assertEquals(PluginAuthorizationRecovery.Retry, recovery) }
                                onNodeWithText(message.body).assertIsDisplayed()
                            }
                        } else onAllNodes(hasClickAction()).assertCountEquals(0)
                        if (next in listOf(PluginLicenseFailure.REFUNDED, PluginLicenseFailure.AUTHORIZATION_UNREACHABLE)) {
                            screenshot("$language-${next.code}.png", onRoot().captureToImage())
                        }
                    }
                }
            }
        } finally { LibresSettings.languageCode = previous }
    }

    @Test
    fun aRejectedPluginPageNeverDisplaysItsOldTreeAndRetryDoesNotClearTheError() = runDesktopComposeUiTest(width = 360, height = 640) {
        var reason by mutableStateOf(PluginLicenseFailure.AUTHORIZATION_UNREACHABLE)
        var retries = 0
        var events = 0
        val oldTree = validatePluginUiTree(Json.parseToJsonElement("""{"type":"Text","text":"Old paid content"}"""), emptySet())
        setContent { MaterialTheme {
            PluginPageContent("Plugin", pluginPageViewState(true, null, null,
                PluginRunState("blocked", authorizationFailure = reason), false, true), oldTree, emptyMap(),
                remember { SnackbarHostState() }, {}, {}, { events++ },
                authorizationFailure = reason, onAuthorizationRecovery = {
                    assertEquals(PluginAuthorizationRecovery.Retry, it)
                    retries++
                })
        } }
        onNodeWithTag(PageStateTestTags.Error).assertIsDisplayed()
        onNodeWithText("Plugin").assertIsDisplayed()
        onNodeWithText("Old paid content").assertDoesNotExist()
        onNodeWithText(AppStrings.plugin_license_retry).performScrollTo().performClick()
        assertEquals(1, retries)
        onNodeWithText(pluginAuthorizationMessage(reason).body).assertExists()
        assertEquals(0, events)
        runOnIdle { reason = PluginLicenseFailure.REFUNDED }
        onNodeWithText(pluginAuthorizationMessage(reason).title).assertExists()
        onNodeWithText(AppStrings.plugin_license_orders).assertHasClickAction()
        onNodeWithText("Old paid content").assertDoesNotExist()
    }

    @Test
    fun managementListAndDetailsShowTheSameReasonAndKeepItAfterAnAction() = runDesktopComposeUiTest(width = 360, height = 640) {
        val plugin = InstalledPlugin(PluginManifest(1, "org.test.licensed", "Licensed plugin", "1.0.0", 1, "main.js",
            licensing = PluginLicensing("account-online"), buildSdkVersion = "0.1.0"))
        val reason = PluginLicenseFailure.REFUNDED
        val message = pluginAuthorizationMessage(reason)
        var selected by mutableStateOf<String?>(null)
        var recoveries = 0
        setContent { MaterialTheme {
            PluginManageContent(listOf(plugin), selected, emptyList(), null, false, remember { SnackbarHostState() },
                { selected = it }, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {},
                authorizationFailures = mapOf(plugin.manifest.id to reason),
                onAuthorizationRecovery = { id, recovery ->
                    assertEquals(plugin.manifest.id, id)
                    assertEquals(PluginAuthorizationRecovery.Orders, recovery)
                    recoveries++
                })
        } }
        onNodeWithText(message.title).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_view_details).performClick()
        onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("plugin-authorization-feedback"))
        onNodeWithText(message.body).assertIsDisplayed()
        onNode(hasText("Licensed plugin") and hasAnyAncestor(hasTestTag("plugin-authorization-feedback"))).assertIsDisplayed()
        onNodeWithText(message.actionLabel!!).performClick()
        assertEquals(1, recoveries)
        onNodeWithTag("plugin-authorization-feedback").assertIsDisplayed()
    }

    @Test
    fun malformedInstallationKeepsItsSpecificReasonAndAWorkingFileSelectionAction() = runDesktopComposeUiTest(width = 360, height = 640) {
        val reason = "The plugin manifest is invalid."
        var picks = 0
        setContent { MaterialTheme {
            PluginManageContent(emptyList(), null, emptyList(), null, false, remember { SnackbarHostState() },
                {}, {}, { picks++ }, { _, _ -> }, { _, _, _ -> }, {}, {}, installationFailure = reason)
        } }
        onNodeWithText(AppStrings.plugin_license_install_failed).assertIsDisplayed()
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive)).assertExists()
        onNodeWithText(reason).assertIsDisplayed()
        onNode(hasText(AppStrings.plugin_install) and hasAnyAncestor(hasTestTag("plugin-installation-failure"))).performScrollTo().performClick()
        assertEquals(1, picks)
        onNodeWithText(reason).assertIsDisplayed()
    }
}
