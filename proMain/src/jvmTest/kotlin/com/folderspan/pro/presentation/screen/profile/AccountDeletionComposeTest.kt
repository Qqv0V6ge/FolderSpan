package com.folderspan.pro.presentation.screen.profile

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import io.github.skeptick.libres.LibresSettings
import java.io.File
import javax.imageio.ImageIO
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.domain.usecase.AccountDeletionUiState
import com.folderspan.pro.domain.usecase.AccountIdentity
import com.folderspan.utils.WindowSizeClass
import strings.AppStrings
import kotlin.test.*
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalTestApi::class)
class AccountDeletionComposeTest {
    @Test fun changingDisplayTimeZoneKeepsTheOriginalUtcDeadline() {
        val deadline = "2026-11-04T00:00:00Z"
        assertEquals("2026-11-04 00:00", localDeletionTime(deadline, TimeZone.UTC))
        assertEquals("2026-11-04 08:00", localDeletionTime(deadline, TimeZone.of("Asia/Shanghai")))
        assertEquals(AppStrings.ui_account_deletion_unavailable, localDeletionTime("invalid", TimeZone.UTC))
    }

    @Test fun unknownBlockersAreSafeAndConditionsMustPassBeforeSubmission() = runComposeUiTest {
        var state by mutableStateOf(activeState().copy(eligibility = eligibility(false)))
        var applies = 0
        setContent { MaterialTheme { AccountDeletionPage(state, onApply = { _, _ -> applies++ }) } }
        onNodeWithText(AppStrings.ui_account_deletion_unknown_blocker).assertExists()
        onNode(hasSetTextAction()).performScrollTo().performTextInput("secret")
        onNodeWithText(AppStrings.ui_account_deletion_confirmation).performScrollTo().performClick()
        onNodeWithText(AppStrings.ui_account_deletion_apply).performScrollTo().assertIsNotEnabled()
        runOnIdle { state = activeState() }
        onNodeWithText(AppStrings.ui_account_deletion_apply).assertIsEnabled().performClick()
        runOnIdle { assertEquals(0, applies) }
        onAllNodesWithText(AppStrings.ui_account_deletion_apply).onLast().performClick()
        runOnIdle { assertEquals(1, applies) }
        runOnIdle { assertEquals("", onNode(hasSetTextAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text) }
    }

    @Test fun withdrawalRequiresExplicitConfirmationAndDoesNotReportCompletionEarly() = runComposeUiTest {
        val state = AccountDeletionUiState(current = parseAccountDeletionState(AccountDeletionTest.fixture("withdrawing")), currentConfirmed = true)
        var withdrawals = 0
        setContent { MaterialTheme { AccountDeletionPage(state, onWithdraw = { withdrawals++ }) } }
        onNodeWithText(AppStrings.ui_account_deletion_withdrawing).assertExists()
        onNodeWithText(AppStrings.ui_account_deletion_withdraw).performScrollTo().performClick()
        runOnIdle { assertEquals(0, withdrawals) }
        onAllNodesWithText(AppStrings.ui_account_deletion_withdraw).onLast().performClick()
        runOnIdle { assertEquals(1, withdrawals) }
        onNodeWithText(AppStrings.ui_account_deletion_withdrawing).assertExists()
    }

    @Test fun allFiveWindowClassesHaveAnExplicitLayout() {
        assertFalse(accountDeletionTwoPanes(WindowSizeClass.Compact))
        WindowSizeClass.entries.filter { it != WindowSizeClass.Compact }.forEach { assertTrue(accountDeletionTwoPanes(it)) }
    }

    @Test fun bilingualPagesRenderAcrossAllWidthsAndShortWindows() {
        val previous = LibresSettings.languageCode
        try {
            for (language in listOf("en", "zhHans")) for ((width, height) in listOf(360 to 800, 640 to 360, 720 to 900, 1024 to 768, 1366 to 900, 1600 to 900)) {
                LibresSettings.languageCode = language
                runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f)) {
                    setContent { MaterialTheme(colorScheme = if (width == 640) darkColorScheme() else lightColorScheme()) { AccountDeletionPage(activeState().copy(eligibility = eligibility(false))) } }
                    onNode(hasSetTextAction()).performScrollTo().assertIsDisplayed()
                    onNodeWithText(AppStrings.ui_account_deletion_apply).performScrollTo().assertIsNotEnabled()
                    val output = File("/tmp/account-deletion-ui/$language-${width}x$height.png")
                    output.parentFile.mkdirs()
                    assertTrue(ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", output))
                }
            }
        } finally { LibresSettings.languageCode = previous }
    }

    @Test fun changingLanguageKeepsServerIntentAndDoesNotSubmit() = runComposeUiTest {
        val previous = LibresSettings.languageCode
        var renders by mutableStateOf(0)
        var requests = 0
        val state = activeState().copy(current = parseAccountDeletionState(AccountDeletionTest.fixture("active")))
        try {
            LibresSettings.languageCode = "en"
            setContent { key(renders) { MaterialTheme { AccountDeletionPage(state, onApply = { _, _ -> requests++ }, onRefresh = { requests++ }) } } }
            onNode(hasSetTextAction()).performScrollTo().performTextInput("secret")
            runOnIdle { LibresSettings.languageCode = "zhHans"; renders++ }
            onNodeWithText(AppStrings.ui_account_deletion_apply).assertExists()
            runOnIdle {
                assertEquals(0, requests)
                assertEquals("", onNode(hasSetTextAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text)
            }
            onNodeWithText(AccountDeletionTest.ID, substring = true).assertExists()
        } finally { LibresSettings.languageCode = previous }
    }

    private fun activeState() = AccountDeletionUiState(identity = AccountIdentity("origin", "A", 1),
        current = parseAccountDeletionState(AccountDeletionTest.fixture("active", 0)), currentConfirmed = true, eligibility = eligibility(true))
    private fun eligibility(allowed: Boolean) = AccountDeletionEligibility(allowed, ACCOUNT_DELETION_CONTRACT, "a".repeat(64),
        if (allowed) emptyList() else listOf(AccountDeletionBlocker("future.rule", "future.key", "untrusted server text")))
}
