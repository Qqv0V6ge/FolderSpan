package com.folderspan.pro.presentation.screen.marketplace

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.AndroidComposeUiTestEnvironment
import androidx.test.platform.app.InstrumentationRegistry
import com.folderspan.pro.domain.model.*
import io.github.skeptick.libres.LibresSettings
import kotlin.test.*
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class MarketplacePhonePaymentTest {
    @Test
    fun mockPaymentTouchCancelAccountSwitchAndExpiredLoginWorkInBothLanguages() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val previous = LibresSettings.languageCode
        try {
            for (language in listOf("zhHans", "en")) {
                LibresSettings.languageCode = language
                val monitor = instrumentation.addMonitor(ComponentActivity::class.java.name, null, false)
                var activity: ComponentActivity? = null
                try {
                    val component = "${instrumentation.targetContext.packageName}/${ComponentActivity::class.java.name}"
                    val launch = instrumentation.uiAutomation.executeShellCommand("am start -W -n $component")
                    val result = ParcelFileDescriptor.AutoCloseInputStream(launch).bufferedReader().use { it.readText() }
                    activity = monitor.waitForActivityWithTimeout(45_000) as? ComponentActivity
                    checkNotNull(activity) { "Test activity did not launch: $result" }
                    AndroidComposeUiTestEnvironment { activity }.runTest {
                        val id = "org.example.phone-payment"
                        var state by mutableStateOf(MarketplaceUiState(selectedId = id,
                            detail = MarketplaceDetail(id, "原始插件 Raw plugin", "author", "原始作者 Raw author",
                                isFree = false, priceMinor = 1000, currency = "CNY"),
                            pack = MarketplacePackage(id, 1, "1.0.0", "snapshot", "quote", "author", 1000, "CNY", "hash", 1,
                                "key", listOf("android"), apiVersion = 1, canInstall = true),
                            signedIn = true, accountId = "buyer", mockPaymentAvailable = true))
                        val events = mutableListOf<MarketplaceEvent>()
                        var logins = 0
                        setContent { MaterialTheme { MarketplaceDetailContent(state, events::add, { logins++ }) } }
                        onNodeWithText("原始插件 Raw plugin").assertIsDisplayed()
                        onNodeWithTag("marketplace-get").assertHasClickAction().performTouchInput { click() }
                        onNodeWithText(AppStrings.marketplace_mock_payment).performScrollTo().performTouchInput { click() }
                        onNodeWithText(AppStrings.marketplace_mock_payment_help).performScrollTo().assertIsDisplayed()
                        onNode(hasText(AppStrings.marketplace_confirm_purchase) and hasClickAction()).performTouchInput { click() }
                        runOnIdle {
                            assertEquals(MarketplaceEvent.Purchase("mock"), events.single())
                            state = state.copy(stage = AcquisitionStage.AwaitingPayment,
                                payment = MarketplacePayment("payment", "order", "processing", 1000, "CNY", Long.MAX_VALUE,
                                    MarketplacePaymentAction("simulation", ""), "mock", "app"))
                        }
                        onNodeWithTag("marketplace-detail-list").performScrollToNode(hasText(AppStrings.marketplace_mock_payment_help))
                        onNodeWithText(AppStrings.marketplace_mock_payment_help).assertIsDisplayed()
                        onNodeWithContentDescription(AppStrings.marketplace_payment_qr).assertDoesNotExist()
                        onNodeWithTag("marketplace-detail-list").performScrollToNode(hasText(AppStrings.marketplace_stop_waiting))
                        onNodeWithText(AppStrings.marketplace_stop_waiting).assertHasClickAction().performTouchInput { click() }
                        runOnIdle { assertEquals(MarketplaceEvent.Cancel, events.last()); state = state.copy(stage = AcquisitionStage.Idle, payment = null) }
                        onNodeWithTag("marketplace-detail-list").performScrollToNode(hasTestTag("marketplace-get"))
                        onNodeWithTag("marketplace-get").performTouchInput { click() }
                        onNode(hasText(AppStrings.marketplace_confirm_purchase) and hasClickAction()).assertIsDisplayed()
                        runOnIdle { state = state.copy(accountId = "buyer2") }
                        onNode(hasText(AppStrings.marketplace_confirm_purchase) and hasClickAction()).assertDoesNotExist()
                        runOnIdle { state = state.copy(accountId = null, signedIn = false) }
                        onNodeWithTag("marketplace-get").performTouchInput { click() }
                        runOnIdle { assertEquals(1, logins); state = state.copy(error = "原始错误 raw error") }
                        onNodeWithText("原始错误 raw error").assertIsDisplayed()
                    }
                } finally {
                    activity?.let { host -> instrumentation.runOnMainSync { host.finish() } }
                    instrumentation.removeMonitor(monitor)
                }
            }
        } finally { LibresSettings.languageCode = previous }
    }
}
