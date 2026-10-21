package com.folderspan.pro.presentation.screen.account

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.toAwtImage
import com.folderspan.pro.domain.model.*
import com.folderspan.utils.WindowSizeClass
import com.folderspan.ui.components.pagestate.PageStateTestTags
import io.github.skeptick.libres.LibresSettings
import java.io.File
import javax.imageio.ImageIO
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class AccountManagementComposeTest {
    @Test fun aPaidOrderDoesNotClaimThatFulfillmentHasCompleted() = runComposeUiTest {
        val order = AccountOrder("order-1", "Archive", "CNY", 1234, "paid", "2026-10-20", "2026-10-20")
        setContent { MaterialTheme { AccountManagementPage(AccountManagementUiState(section = AccountManagementSection.Orders,
            loading = false, selected = order.orderNo, data = AccountManagementData(orders = listOf(order), total = 1)), false) } }
        onAllNodesWithText(AppStrings.ui_account_management_paid).onFirst().assertExists()
        onNodeWithText(AppStrings.ui_account_management_completed).assertDoesNotExist()
    }

    @Test fun loadingFailureAndEmptyPagesRemainDistinctAndCanBeRetried() = runComposeUiTest {
        var state by mutableStateOf(AccountManagementUiState(section = AccountManagementSection.Orders))
        var retries = 0
        setContent { MaterialTheme { AccountManagementPage(state, false, onRefresh = { retries++ }) } }
        onNodeWithTag(PageStateTestTags.Loading).assertExists()
        runOnIdle { state = state.copy(loading = false, error = "temporarily unavailable") }
        onNodeWithTag(PageStateTestTags.Error).assertExists()
        onNodeWithTag(PageStateTestTags.Empty).assertDoesNotExist()
        onAllNodesWithText(AppStrings.ui_try_again).onLast().performClick()
        runOnIdle { assertEquals(1, retries); state = state.copy(error = null) }
        onNodeWithTag(PageStateTestTags.Empty).assertExists()
        onNodeWithTag(PageStateTestTags.Error).assertDoesNotExist()
    }

    @Test fun unpublishingRequiresASecondConfirmationAndKnownWritableSnapshot() = runComposeUiTest {
        val publication = AccountPublication("org.example.archive", "Archive", "1.0.0", "approved", "22222222-2222-4222-8222-222222222222", true, true)
        var state by mutableStateOf(AccountManagementUiState(loading = false, selected = publication.pluginId, data = AccountManagementData(publications = listOf(publication), total = 1)))
        var writable by mutableStateOf(false)
        var unpublishes = 0
        setContent { MaterialTheme { AccountManagementPage(state, writable, onUnpublish = { unpublishes++ }) } }
        onNodeWithText(AppStrings.ui_account_management_unpublish).performScrollTo().assertIsNotEnabled()
        runOnIdle { writable = true }
        onNodeWithText(AppStrings.ui_account_management_unpublish).assertIsEnabled().performClick()
        runOnIdle { assertEquals(0, unpublishes) }
        onAllNodesWithText(AppStrings.ui_account_management_unpublish).onLast().performClick()
        runOnIdle { assertEquals(1, unpublishes); state = state.copy(data = state.data.copy(publications = listOf(publication.copy(publishedSnapshotId = null)))) }
        onNodeWithText(AppStrings.ui_account_management_unpublish).assertIsNotEnabled()
    }

    @Test fun unknownAccountingAmountsAreNotRenderedAsZeroAndPaginationUsesServerTotal() = runComposeUiTest {
        val earning = AccountEarning("earning-1", "order-1", "sale", "", 1234, null, null, "pending_accounting", "", "", "CNY", "2026-10-20")
        val summary = AccountEarningsSummary("CNY", 1234, 0, 1, 0, 0, "unconfigured")
        var nextPage = 0
        setContent { MaterialTheme { AccountManagementPage(AccountManagementUiState(section = AccountManagementSection.Earnings,
            loading = false, selected = earning.earningId, data = AccountManagementData(earnings = listOf(earning), summary = summary, total = 21)), true, onPage = { nextPage = it }) } }
        onNodeWithText(AppStrings.ui_account_management_cycle_unknown).assertExists()
        onNodeWithText(AppStrings.ui_account_management_fees + "\n" + AppStrings.ui_account_management_unaccounted).assertExists()
        onNodeWithText(AppStrings.ui_account_management_net + "\n" + AppStrings.ui_account_management_unaccounted).assertExists()
        onNodeWithText(AppStrings.ui_next_page).performClick()
        runOnIdle { assertEquals(2, nextPage) }
        onNodeWithText(AppStrings.ui_previous_page).assertIsNotEnabled()
    }

    @Test fun managementPagesRenderAtAllWindowWidthsInBothLanguages() {
        val previous = LibresSettings.languageCode
        try {
            for (language in listOf("en", "zhHans")) for ((width, height) in listOf(360 to 800, 640 to 360, 720 to 900, 1024 to 768, 1366 to 900, 1600 to 900)) {
                LibresSettings.languageCode = language
                runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f)) {
                    var state by mutableStateOf(AccountManagementUiState(section = AccountManagementSection.Orders, loading = false,
                        data = AccountManagementData(orders = listOf(AccountOrder("order-1", "Archive", "CNY", 1234, "pending", "2026-10-20", "2026-10-20")), total = 1)))
                    setContent { MaterialTheme(colorScheme = if (width == 640) darkColorScheme() else lightColorScheme()) { AccountManagementPage(state, false, onSelect = { state = state.copy(selected = it) }) } }
                    onNodeWithText("Archive").performClick()
                    onNodeWithText(AppStrings.ui_account_management_order_help).performScrollTo().assertIsDisplayed()
                    val output = File("/tmp/account-management-ui/$language-${width}x$height.png")
                    output.parentFile.mkdirs()
                    assertTrue(ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", output))
                }
            }
        } finally { LibresSettings.languageCode = previous }
    }

    @Test fun layoutUsesWindowCapabilities() {
        assertFalse(accountManagementTwoPanes(WindowSizeClass.Compact))
        WindowSizeClass.entries.filter { it != WindowSizeClass.Compact }.forEach { assertTrue(accountManagementTwoPanes(it)) }
    }
}
