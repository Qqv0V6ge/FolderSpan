package com.folderspan.ui.screen

import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.screen.onboarding.OnboardingScreen
import com.folderspan.ui.screen.onboarding.OnboardingTargetWidget
import com.folderspan.ui.screen.onboarding.OnboardingWidgetType
import com.folderspan.ui.screen.onboarding.deviceSharePreviewSocketDevice
import com.folderspan.ui.screen.onboarding.WelcomeAgreementScreen
import com.folderspan.ui.screen.settings.AboutSoftwareSections
import com.folderspan.ui.theme.FolderSpanTheme
import com.folderspan.utils.SettingsUtils
import io.github.skeptick.libres.LibresSettings
import strings.AppStrings
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AdaptivePageLayoutTest : ChineseLocalizationTest() {
    private fun SkikoComposeUiTest.capturePreview(stage: String, size: Size) {
        val dir = System.getenv("FOLDERSPAN_TEST_SCREENSHOTS") ?: return
        val file = File(dir, "$stage-" + size.width.toInt() + "x" + size.height.toInt() + ".png")
        file.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    @Test
    fun exampleFileOpensTheShareMenuAndAdvancesTheDevicePreview() = runSkikoComposeUiTest(size = Size(390f, 800f)) {
        setContent {
            FolderSpanTheme(darkTheme = false, dynamicColor = false) { OnboardingScreen().Content() }
        }
        onNodeWithText(AppStrings.ui_next_step).performClick()
        waitForIdle()
        val preview = onNodeWithTag("onboarding-preview").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val file = onNodeWithText("report.pdf", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val more = onNodeWithContentDescription(AppStrings.ui_more_actions).assertIsDisplayed()
        val menu = more.fetchSemanticsNode().boundsInRoot
        assertTrue(file.right < menu.left && menu.right <= preview.right, "file=$file menu=$menu preview=$preview")
        more.assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        more.performClick()
        onNodeWithText(AppStrings.ui_share).assertIsDisplayed().performClick()
        waitForIdle()
        onNodeWithContentDescription(AppStrings.ui_more_actions).assertDoesNotExist()
        onNode(hasText(deviceSharePreviewSocketDevice().name) and hasText("report.pdf"))
            .assertIsDisplayed().performClick()
        onNodeWithText(AppStrings.ui_reject).assertIsDisplayed().performClick()
        onNodeWithText(AppStrings.onboarding_share_declined).assertIsDisplayed()
        capturePreview("declined", Size(390f, 800f))
        onNodeWithText(AppStrings.onboarding_replay).performClick()
        onNodeWithText("report.pdf").assertIsDisplayed()
    }

    @Test
    fun tutorialActionsStayInsideThePreview() {
        for (size in listOf(
            Size(390f, 800f), Size(680f, 360f), Size(1024f, 768f), Size(1720f, 900f), Size(320f, 640f),
        )) {
            if (size.width == 320f) LibresSettings.languageCode = "en"
            runSkikoComposeUiTest(size = size) {
                setContent {
                    FolderSpanTheme(darkTheme = size.width == 1720f, dynamicColor = false) {
                        OnboardingScreen().Content()
                    }
                }

                fun capture(stage: String) = capturePreview(stage, size)

                fun nextPage() {
                    onNodeWithText(AppStrings.ui_next_step).performClick()
                    waitForIdle()
                }

                fun copyOnlyAction() = onNode(
                    hasAnyAncestor(hasTestTag("onboarding-preview")) and hasClickAction()
                ).assertIsDisplayed().assertIsEnabled().assertTextEquals(AppStrings.ui_copy)

                onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
                onNodeWithText(AppStrings.ui_share).performClick()
                waitForIdle()
                onNodeWithText(AppStrings.ui_service_has_started).assertDoesNotExist()
                onNodeWithText(AppStrings.ui_password_access).assertDoesNotExist()
                onNodeWithText(AppStrings.ui_allow_upload).assertDoesNotExist()
                val name = onNodeWithText("report.pdf · " + AppStrings.ui_example).fetchSemanticsNode().boundsInRoot
                val link = onNodeWithText("http://fs.example:1204/").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val copy = copyOnlyAction().fetchSemanticsNode().boundsInRoot
                assertTrue(name.height <= 28f && link.height <= 24f, "name=$name link=$link")
                assertTrue(link.right <= copy.left || link.bottom <= copy.top, "link=$link copy=$copy")
                capture("quick-link")
                copyOnlyAction().performClick()
                onNodeWithText(AppStrings.onboarding_link_copied).assertIsDisplayed()
                capture("quick-copied")
                onNodeWithText(AppStrings.onboarding_replay).performClick()
                waitForIdle()
                onNodeWithText("report.pdf").assertIsDisplayed()

                nextPage()
                onNodeWithText(AppStrings.ui_device_sharing).assertIsDisplayed()
                capture("device")
                onNodeWithText(AppStrings.ui_file_menu).performScrollTo().performClick()
                waitForIdle()
                capture("share")
                onNodeWithText(AppStrings.ui_share).assertIsDisplayed().performClick()
                waitForIdle()
                capture("send")
                onNodeWithText(deviceSharePreviewSocketDevice().name).assertIsDisplayed().performClick()
                waitForIdle()
                capture("receiver")
                onNodeWithText(AppStrings.ui_agree).performScrollTo().assertIsDisplayed().performClick()
                onNodeWithText(AppStrings.onboarding_share_accepted).assertIsDisplayed()
                capture("accepted")

                for ((page, destination) in listOf(
                    "remote" to deviceSharePreviewSocketDevice().name,
                    "cloud" to AppStrings.ui_my_network_disk,
                )) {
                    nextPage()
                    val row = onNodeWithText(destination)
                    if (size.height < 480f) row.performScrollTo()
                    row.assertIsDisplayed()
                    onNodeWithContentDescription(AppStrings.ui_cancel_connection).assertDoesNotExist()
                    if (page == "remote") {
                        val device = onNodeWithText(destination, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                        val status = onNodeWithText(AppStrings.ui_connected, useUnmergedTree = true)
                            .fetchSemanticsNode().boundsInRoot
                        assertTrue(device.height <= 28f && device.bottom <= status.top, "device=$device status=$status")
                    }
                    capture(page)
                    row.performClick()
                    waitForIdle()
                    onNodeWithContentDescription("Camera", substring = true).assertIsDisplayed()
                    onNodeWithContentDescription("1970", substring = true).assertDoesNotExist()
                    capture("$page-folder")
                    onNodeWithContentDescription(AppStrings.ui_more_actions).assertIsDisplayed().performClick()
                    waitForIdle()
                    onNodeWithContentDescription(AppStrings.ui_more_actions).assertDoesNotExist()
                    val source = if (page == "cloud") "WebDAV" else destination
                    onNodeWithText(source, useUnmergedTree = true).assertIsDisplayed()
                    val folder = onNodeWithText("Camera", useUnmergedTree = true).assertIsDisplayed()
                        .fetchSemanticsNode().boundsInRoot
                    val action = copyOnlyAction().assertTouchHeightIsEqualTo(48.dp)
                    val bounds = action.fetchSemanticsNode().boundsInRoot
                    assertTrue(folder.right < bounds.left && folder.height <= 28f, "folder=$folder copy=$bounds")
                    capture("$page-menu")
                    action.performClick()
                    waitForIdle()
                    val label = onNodeWithText("Downloads").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    val paste = onNodeWithContentDescription(AppStrings.ui_paste).fetchSemanticsNode().boundsInRoot
                    assertTrue(label.height <= 28f && label.right < paste.left, "destination=$label paste=$paste")
                    capture("$page-paste")
                    onNodeWithContentDescription(AppStrings.ui_paste).assertIsDisplayed().performClick()
                    onNodeWithText("Downloads/Camera").assertIsDisplayed()
                    capture("$page-result")
                    onNodeWithText(AppStrings.onboarding_replay).performClick()
                    row.assertIsDisplayed()
                    onNodeWithText(AppStrings.ui_local_directory).performScrollTo().performClick()
                    onNodeWithContentDescription(AppStrings.ui_cancel).assertIsDisplayed().performClick()
                    row.assertIsDisplayed()
                }
            }
        }
    }

    @Test
    fun quickShareExampleRoutesBothMenusToThePreview() = runSkikoComposeUiTest(size = Size(320f, 600f)) {
        val step = mutableStateOf(0)
        var requests = 0
        setContent {
            FolderSpanTheme(darkTheme = false, dynamicColor = false) {
                OnboardingTargetWidget(OnboardingWidgetType.LinkShare, step.value, onStepSelected = {
                    assertEquals(2, it)
                    requests++
                })
            }
        }
        onNodeWithText("report.pdf").assertIsDisplayed()
        onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
        onNodeWithText(AppStrings.ui_share).performClick()
        runOnIdle { assertEquals(1, requests); step.value = 1 }
        onNodeWithText(AppStrings.ui_share).performClick()
        runOnIdle { assertEquals(2, requests) }
    }

    @Test
    fun narrowEnglishConsentLinksFitWithoutClipping() = runSkikoComposeUiTest(size = Size(320f, 600f)) {
        LibresSettings.languageCode = "en"
        setContent {
            FolderSpanTheme(darkTheme = false, dynamicColor = false) {
                WelcomeAgreementScreen({}, {}).Content()
            }
        }
        val terms = onNodeWithText(AppStrings.ui_user_agreement).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val privacy = onNodeWithText(AppStrings.ui_privacy_policy).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(terms.right <= privacy.left && privacy.right <= 320f)
        onNodeWithText(AppStrings.welcome_agree_unlock).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun welcomeActionsStayAccessibleAndAboutUsesBothSidesOfWideWindows() {
        SettingsUtils.init(createInMemorySettings())
        for (size in listOf(
            Size(390f, 800f), Size(680f, 360f), Size(1024f, 768f), Size(1366f, 900f), Size(1720f, 900f),
        )) runSkikoComposeUiTest(size = size) {
            val page = mutableStateOf("welcome")
            var localStarts = 0
            setContent {
                FolderSpanTheme(darkTheme = size.width == 1366f, dynamicColor = false) {
                    Surface {
                        when (page.value) {
                            "welcome" -> WelcomeAgreementScreen({}, { localStarts++ }).Content()
                            "guide" -> OnboardingScreen().Content()
                            else -> AboutSoftwareSections("2.1.0", {}, false, {}, onOpenDocument = {})
                        }
                    }
                }
            }
            fun capture() = capturePreview(page.value, size)
            onNodeWithText(AppStrings.welcome_agree_unlock).assertIsNotEnabled()
            capture()
            val local = onNodeWithText(AppStrings.welcome_local_continue)
            if (size.height < 480f) local.performScrollTo()
            local.assertIsDisplayed().performClick()
            runOnIdle { assertEquals(1, localStarts); page.value = "guide" }
            onNodeWithText(AppStrings.ui_next_step).assertIsDisplayed()
            val preview = onNodeWithTag("onboarding-preview").fetchSemanticsNode().boundsInRoot
            val steps = onNodeWithText(AppStrings.ui_operation_steps).fetchSemanticsNode().boundsInRoot
            if (size.width >= 840f) {
                assertTrue(preview.right <= steps.left)
            } else if (size.height >= 600f) {
                assertTrue(preview.bottom <= steps.top)
            }
            capture()
            runOnIdle { page.value = "about" }
            val version = onNodeWithTag("about-software-version").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val agreement = onNodeWithTag("about-software-user-agreement").fetchSemanticsNode().boundsInRoot
            if (size.width >= 1024f) {
                assertTrue(version.center.x < size.width / 2 && agreement.left >= size.width / 2)
                assertTrue(agreement.right >= size.width - 32)
            } else {
                assertTrue(agreement.top >= version.bottom)
            }
            capture()
            onNodeWithTag("about-software-github").performScrollTo().assertIsDisplayed()
        }
    }
}
