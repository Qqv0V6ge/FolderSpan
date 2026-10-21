package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.test.ChineseLocalizationTest
import com.folderspan.ui.components.pagestate.PageStateTestTags
import com.folderspan.ui.theme.FolderSpanTheme
import io.github.skeptick.libres.LibresSettings
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class MarketplaceDetailComposeTest : ChineseLocalizationTest() {
    @Test fun reportFormRequiresReasonAndEmitsSelectedTargetDetails() {
        for (width in listOf(360, 1366)) runSkikoComposeUiTest(size = Size(width.toFloat(), 900f), testTimeout = 60.seconds) {
            val events = mutableListOf<MarketplaceEvent>()
            setContent {
                FolderSpanTheme {
                    MarketplaceReportDialog(MarketplaceReportState("org.example.plugin", 7, listOf(ReportCategory("illegal", "违法内容")), loading = false, categoriesLoaded = true), "插件", "1.0.0", events::add)
                }
            }
            onNodeWithTag("marketplace-report-submit").assertIsNotEnabled()
            onNodeWithTag("marketplace-report-reason").performTextInput("可疑行为")
            onNodeWithTag("marketplace-report-category").performClick()
            onNodeWithText("违法内容").performClick()
            onNodeWithTag("marketplace-report-submit").assertIsEnabled().performClick()
            runOnIdle { assertEquals(MarketplaceEvent.SubmitReport("可疑行为", "illegal", "", ""), events.single()) }
        }
    }

    @Test fun authorEntryHasTouchAndKeyboardActionsOnPhoneAndDesktop() {
        for (language in listOf("zhHans", "en")) for (width in listOf(360, 1366)) {
            LibresSettings.languageCode = language
            runSkikoComposeUiTest(size = Size(width.toFloat(), 900f), testTimeout = 60.seconds) {
                val harness = DetailHarness()
                renderDetail(harness)
                onNodeWithTag("marketplace-author").assertHasClickAction().assertIsDisplayed().performClick()
                runOnIdle { assertEquals(MarketplaceEvent.AuthorChanged("author", "FolderSpan Labs"), harness.events.single()) }
                onNodeWithTag("marketplace-author").performSemanticsAction(SemanticsActions.RequestFocus)
                onNodeWithTag("marketplace-author").performKeyInput { keyDown(androidx.compose.ui.input.key.Key.Enter); keyUp(androidx.compose.ui.input.key.Key.Enter) }
                runOnIdle { assertEquals(2, harness.events.size) }
            }
        }
    }

    @Test
    fun detailAdaptsAcrossWidthClassesAndShortWindows() {
        for ((width, height) in listOf(360 to 800, 640 to 360, 720 to 900, 1024 to 768, 1366 to 900, 1600 to 900, 693 to 598)) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f), testTimeout = 60.seconds) {
                renderDetail(DetailHarness(), dark = width == 693)
                onNodeWithTag("marketplace-get").assertIsDisplayed()
                val actionNode = onNodeWithTag("marketplace-get").fetchSemanticsNode()
                val action = actionNode.boundsInRoot
                assertTrue(action.left >= 0 && action.right <= width, "Action must fit the $width dp viewport: $action")
                assertTrue(actionNode.touchBoundsInRoot.height >= 48f, "Touch target must be at least 48 dp: ${actionNode.touchBoundsInRoot}")
                capture("detail-${width}x$height")
                onNodeWithTag("marketplace-detail-list").performScrollToNode(hasTestTag("marketplace-screenshots"))
                val preview = onNodeWithTag("marketplace-screenshot-0").fetchSemanticsNode().boundsInRoot
                assertTrue(preview.width >= minOf(width / 2f, 320f) && preview.height >= 170, "The main preview must remain readable")
                onNodeWithTag("marketplace-screenshots").performScrollToIndex(1)
                onNodeWithTag("marketplace-screenshot-1").assertIsDisplayed()
                capture("detail-carousel-${width}x$height")
                onNodeWithTag("marketplace-detail-list").performScrollToNode(hasText("WebAssembly"))
                onNodeWithText("WebAssembly").assertIsDisplayed()
                onNodeWithTag("marketplace-detail-list").performScrollToNode(hasText(AppStrings.marketplace_reviews))
                onNodeWithText(AppStrings.marketplace_reviews).assertIsDisplayed()
            }
        }
    }

    @Test
    fun screenshotCarouselHasOneMainImageAndClickableNavigationOnPhoneAndDesktop() {
        for ((width, height) in listOf(453 to 800, 1688 to 900)) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f), testTimeout = 60.seconds) {
                val colors = listOf(Color(0xe8cbd4), Color(0xc3dced), Color(0xe9deb9))
                val titles = listOf("Rename preview", "Naming rules", "Rename results")
                val harness = DetailHarness().apply {
                    state = state.copy(images = colors.mapIndexed { index, color -> previewImage(titles[index], color) })
                }
                renderDetail(harness)
                onNodeWithTag("marketplace-detail-list").performScrollToNode(hasTestTag("marketplace-screenshots"))
                onNodeWithTag("marketplace-screenshot-position").assertTextEquals("1 / 3")
                onNodeWithTag("marketplace-screenshot-previous").assertIsNotEnabled()
                onNodeWithTag("marketplace-screenshot-next").assertIsEnabled().performClick()
                onNodeWithTag("marketplace-screenshot-position").assertTextEquals("2 / 3")
                capture("detail-carousel-focused-${width}x$height")
                val rendered = onNodeWithTag("marketplace-screenshots").captureToImage().toAwtImage()
                val visiblePixels = IntArray(colors.size)
                for (y in 0 until rendered.height) for (x in 0 until rendered.width) {
                    val color = colors.indexOfFirst { it.rgb == rendered.getRGB(x, y) }
                    if (color >= 0) visiblePixels[color]++
                }
                assertTrue(visiblePixels[1] > 0 && visiblePixels[1] > visiblePixels[0] * 2 && visiblePixels[1] > visiblePixels[2] * 2,
                    "The rendered main image must dominate its neighboring previews at $width dp: ${visiblePixels.toList()}")
                onNodeWithTag("marketplace-screenshot-next").performClick()
                onNodeWithTag("marketplace-screenshot-position").assertTextEquals("3 / 3")
                onNodeWithTag("marketplace-screenshot-next").assertIsNotEnabled()
                onNodeWithTag("marketplace-screenshot-previous").performClick()
                onNodeWithTag("marketplace-screenshot-position").assertTextEquals("2 / 3")
            }
        }
    }

    @Test
    fun screenshotCarouselSupportsMouseDraggingOnPhoneAndDesktopWidths() {
        for (width in listOf(453, 1688)) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), 900f), density = Density(1f), testTimeout = 60.seconds) {
                renderDetail(DetailHarness())
                onNodeWithTag("marketplace-detail-list").performScrollToNode(hasTestTag("marketplace-screenshots"))
                onNodeWithTag("marketplace-screenshots").performMouseInput {
                    moveTo(Offset(width * 0.85f, centerY))
                    press()
                    animateMoveTo(Offset(width * 0.15f, centerY), durationMillis = 600)
                    release()
                }
                onNodeWithTag("marketplace-screenshot-position").assertTextEquals("2 / 3")
                onNodeWithTag("marketplace-screenshots").performMouseInput {
                    press()
                    animateMoveTo(Offset(width * 0.85f, centerY), durationMillis = 600)
                    release()
                }
                onNodeWithTag("marketplace-screenshot-position").assertTextEquals("1 / 3")
            }
        }
    }

    @Test
    fun screenshotCarouselSupportsMouseWheelAndLetsThePageScrollAtItsEnd() = runSkikoComposeUiTest(
        size = Size(1688f, 900f), density = Density(1f), testTimeout = 60.seconds,
    ) {
        renderDetail(DetailHarness())
        onNodeWithTag("marketplace-detail-list").performScrollToNode(hasTestTag("marketplace-screenshots"))
        onNodeWithTag("marketplace-screenshots").performMouseInput { moveTo(center); scroll(1f) }
        onNodeWithTag("marketplace-screenshot-position").assertTextEquals("2 / 3")
        onNodeWithTag("marketplace-screenshots").performMouseInput { scroll(-1f) }
        onNodeWithTag("marketplace-screenshot-position").assertTextEquals("1 / 3")
        repeat(2) {
            onNodeWithTag("marketplace-screenshots").performMouseInput { scroll(1f) }
            onNodeWithTag("marketplace-screenshot-position").assertTextEquals("${it + 2} / 3")
        }
        val before = onNodeWithTag("marketplace-screenshots").fetchSemanticsNode().boundsInRoot.top
        onNodeWithTag("marketplace-screenshots").performMouseInput { scroll(4f) }
        val after = onNodeWithTag("marketplace-screenshots").fetchSemanticsNode().boundsInRoot.top
        assertTrue(after < before, "The page must continue scrolling when the carousel reaches its end")
    }

    @Test
    fun screenshotCarouselSwipesAndHandlesSingleAndEmptyImageLists() = runSkikoComposeUiTest(size = Size(360f, 800f), testTimeout = 60.seconds) {
        val harness = DetailHarness()
        renderDetail(harness)
        onNodeWithTag("marketplace-detail-list").performScrollToNode(hasTestTag("marketplace-screenshots"))
        onNodeWithTag("marketplace-screenshots").performTouchInput { swipeLeft() }
        onNodeWithTag("marketplace-screenshot-position").assert(hasText("2 / 3") or hasText("3 / 3"))
        runOnIdle { harness.state = harness.state.copy(images = harness.state.images.takeLast(1)) }
        onNodeWithTag("marketplace-screenshot-0").assertIsDisplayed()
        onNodeWithTag("marketplace-screenshot-1").assertDoesNotExist()
        onNodeWithTag("marketplace-screenshot-next").assertDoesNotExist()
        onNodeWithTag("marketplace-screenshot-previous").assertDoesNotExist()
        runOnIdle { harness.state = harness.state.copy(images = emptyList()) }
        onNodeWithTag("marketplace-screenshots").assertDoesNotExist()
        onNodeWithText(AppStrings.marketplace_screenshot).assertDoesNotExist()
    }

    @Test
    fun englishLargeTextAndLongNamesKeepActionsReachable() {
        LibresSettings.languageCode = "en"
        runSkikoComposeUiTest(size = Size(360f, 800f), density = Density(1f, fontScale = 1.3f), testTimeout = 60.seconds) {
            val harness = DetailHarness().apply {
                state = state.copy(detail = state.detail!!.copy(name = "Batch Rename and Organize Your Files", authorName = "A developer with a long name"))
            }
            renderDetail(harness)
            onNodeWithTag("marketplace-detail-list").performScrollToNode(hasTestTag("marketplace-get"))
            onNodeWithTag("marketplace-get").assertIsDisplayed().performClick()
            runOnIdle { assertEquals(1, harness.logins) }
            capture("detail-360-large-text-english")
        }
    }

    @Test
    fun paidPurchaseRequiresLoginThenExplicitPriceAndChannelConfirmation() = runSkikoComposeUiTest(size = Size(720f, 900f), testTimeout = 60.seconds) {
        val harness = DetailHarness()
        renderDetail(harness)
        onNodeWithTag("marketplace-get").performClick()
        runOnIdle {
            assertEquals(1, harness.logins)
            assertTrue(harness.events.isEmpty())
            harness.state = harness.state.copy(signedIn = true, accountId = "test-account")
        }
        onNodeWithTag("marketplace-get").performClick()
        onNodeWithText(AppStrings.marketplace_alipay).performClick()
        onNode(hasText(AppStrings.marketplace_confirm_purchase) and hasClickAction()).performClick()
        runOnIdle { assertEquals<MarketplaceEvent>(MarketplaceEvent.Purchase("alipay"), harness.events.single()) }
    }

    @Test
    fun installUpdatesCompatibilityAndBusyStatePreserveTheirGates() = runSkikoComposeUiTest(size = Size(720f, 900f), testTimeout = 60.seconds) {
        val harness = DetailHarness().apply { state = state.copy(pack = state.pack!!.copy(priceMinor = 0)) }
        renderDetail(harness)
        onNodeWithTag("marketplace-get").performClick()
        runOnIdle {
            assertEquals(MarketplaceEvent.Install, harness.events.last())
            harness.state = harness.state.copy(installed = mapOf(harness.state.pack!!.pluginId to "1.0.0"))
        }
        onNodeWithText(AppStrings.marketplace_update).assertIsDisplayed()
        onNodeWithTag("marketplace-get").assertIsEnabled()
        runOnIdle { harness.state = harness.state.copy(installed = mapOf(harness.state.pack!!.pluginId to "1.2.0")) }
        onNodeWithTag("marketplace-get").assertIsNotEnabled()
        runOnIdle { harness.state = harness.state.copy(installed = emptyMap(), pack = harness.state.pack!!.copy(canInstall = false)) }
        onNodeWithTag("marketplace-get").assertIsNotEnabled()
        onNodeWithText(AppStrings.marketplace_incompatible).assertIsDisplayed()
        runOnIdle { harness.state = harness.state.copy(pack = harness.state.pack!!.copy(canInstall = true), stage = AcquisitionStage.Downloading, progress = 0.4f) }
        onNodeWithTag("marketplace-get").assertIsNotEnabled()
        onNodeWithText(AppStrings.marketplace_downloading).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_cancel).performClick()
        runOnIdle { assertEquals(MarketplaceEvent.Cancel, harness.events.last()) }
    }

    @Test
    fun reviewsWrapOnNarrowWindowsAndSubmitSelectedScore() = runSkikoComposeUiTest(size = Size(360f, 800f), density = Density(1f), testTimeout = 60.seconds) {
        val harness = DetailHarness().apply { state = state.copy(signedIn = true, accountId = "test-account") }
        renderDetail(harness)
        onNodeWithTag("marketplace-detail-list").performScrollToNode(hasTestTag("marketplace-review-comment"))
        onNodeWithText("4 ★").performClick()
        onNodeWithTag("marketplace-review-comment").performTextInput("很好用")
        onNodeWithTag("marketplace-detail-list").performScrollToNode(hasText(AppStrings.marketplace_submit_review))
        onNodeWithText(AppStrings.marketplace_submit_review).performClick()
        runOnIdle { assertEquals(MarketplaceEvent.Rate(4, "很好用"), harness.events.last()) }
        capture("detail-360-reviews")
    }

    @Test
    fun initialStatesAreExclusiveAndRefreshFailureKeepsDetail() = runSkikoComposeUiTest(size = Size(720f, 900f), testTimeout = 60.seconds) {
        val harness = DetailHarness()
        val content = harness.state
        harness.state = content.copy(detail = null, loading = true)
        renderDetail(harness)
        onNodeWithTag(PageStateTestTags.Loading).assertIsDisplayed()
        onNodeWithTag("marketplace-get").assertDoesNotExist()
        runOnIdle { harness.state = content.copy(detail = null, error = "加载未完成") }
        onNodeWithTag(PageStateTestTags.Error).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_try_again).performClick()
        runOnIdle {
            assertEquals(MarketplaceEvent.RefreshDetail, harness.events.last())
            harness.state = content.copy(error = "刷新未完成")
        }
        onNodeWithTag(PageStateTestTags.RefreshError).assertDoesNotExist()
        onNode(hasText("刷新未完成") and hasAnyAncestor(hasTestTag("marketplace-detail-snackbar"))).assertIsDisplayed()
        onNodeWithTag("marketplace-get").assertIsDisplayed()
        onNode(hasText(AppStrings.ui_try_again) and hasAnyAncestor(hasTestTag("marketplace-detail-snackbar"))).performClick()
        runOnIdle { assertEquals(2, harness.events.count { it == MarketplaceEvent.RefreshDetail }) }
    }

    @Test
    fun paymentFailureAndOperationNoticeUseSnackbarWithoutMovingTheDetail() = runSkikoComposeUiTest(
        size = Size(720f, 900f), testTimeout = 60.seconds,
    ) {
        val harness = DetailHarness()
        renderDetail(harness)
        val initial = onNodeWithTag("marketplace-get").fetchSemanticsNode().boundsInRoot
        runOnIdle { harness.state = harness.state.copy(error = "支付渠道未启用") }
        onNode(hasText("支付渠道未启用") and hasAnyAncestor(hasTestTag("marketplace-detail-snackbar"))).assertIsDisplayed()
        onNodeWithTag(PageStateTestTags.RefreshError).assertDoesNotExist()
        assertEquals(initial, onNodeWithTag("marketplace-get").fetchSemanticsNode().boundsInRoot)
        capture("detail-payment-failure-snackbar")
        runOnIdle { harness.state = harness.state.copy(error = null, notice = AppStrings.marketplace_review_pending) }
        onNode(hasText(AppStrings.marketplace_review_pending) and hasAnyAncestor(hasTestTag("marketplace-detail-snackbar"))).assertIsDisplayed()
        assertEquals(initial, onNodeWithTag("marketplace-get").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun debugSimulationConfirmationAndWaitingFitPhoneDesktopAndShortWindows() {
        for (language in listOf("zhHans", "en")) {
            LibresSettings.languageCode = language
            for ((width, height) in listOf(360 to 800, 1024 to 768, 640 to 360)) {
                runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f), testTimeout = 60.seconds) {
                    val harness = DetailHarness().apply { state = state.copy(signedIn = true, accountId = "test", mockPaymentAvailable = true) }
                    renderDetail(harness)
                    onNodeWithTag("marketplace-get").performClick()
                    onNodeWithText(AppStrings.marketplace_mock_payment).performScrollTo().performClick()
                    onNodeWithText(AppStrings.marketplace_mock_payment_help).performScrollTo().assertIsDisplayed()
                    onNode(hasText(AppStrings.marketplace_confirm_purchase) and hasClickAction()).performClick()
                    runOnIdle {
                        assertEquals(MarketplaceEvent.Purchase("mock"), harness.events.single())
                        harness.state = harness.state.copy(stage = AcquisitionStage.AwaitingPayment,
                            payment = MarketplacePayment("payment-1", "order-1", "processing", 1000, "CNY", Long.MAX_VALUE,
                                MarketplacePaymentAction("simulation", ""), "mock", "app"))
                    }
                    onNodeWithTag("marketplace-detail-list").performScrollToNode(hasText(AppStrings.marketplace_mock_payment_help))
                    onNodeWithText(AppStrings.marketplace_mock_payment_help).assertIsDisplayed()
                    onNodeWithContentDescription(AppStrings.marketplace_payment_qr).assertDoesNotExist()
                    onNodeWithTag("marketplace-detail-list").performScrollToNode(hasText(AppStrings.marketplace_stop_waiting))
                    onNodeWithText(AppStrings.marketplace_stop_waiting).assertIsDisplayed().performClick()
                    runOnIdle { assertEquals(MarketplaceEvent.Cancel, harness.events.last()) }
                    capture("payment-mock-$language-${width}x$height")
                }
            }
        }
    }
    @Test fun releaseOffersRealChannelsAndQrOnlyForNonemptyQrAction() = runSkikoComposeUiTest(size = Size(720f, 900f), testTimeout = 60.seconds) {
        val harness = DetailHarness().apply { state = state.copy(signedIn = true, accountId = "test", mockPaymentAvailable = false) }
        renderDetail(harness)
        onNodeWithTag("marketplace-get").performClick()
        onNodeWithText(AppStrings.marketplace_mock_payment).assertDoesNotExist()
        onNodeWithText(AppStrings.marketplace_wechat).assertIsDisplayed()
        onNodeWithText(AppStrings.marketplace_alipay).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_cancel).performClick()
        runOnIdle {
            harness.state = harness.state.copy(stage = AcquisitionStage.AwaitingPayment,
                payment = MarketplacePayment("payment-1", "order-1", "processing", 1000, "CNY", Long.MAX_VALUE,
                    MarketplacePaymentAction("qr_code", "pay://test"), "wechat", "qr"))
        }
        onNodeWithTag("marketplace-detail-list").performScrollToNode(hasText(AppStrings.marketplace_scan_help))
        waitUntil(timeoutMillis = 10000) { onAllNodesWithContentDescription(AppStrings.marketplace_payment_qr).fetchSemanticsNodes().size == 1 }
        onNodeWithContentDescription(AppStrings.marketplace_payment_qr).assertExists()
        runOnIdle { harness.state = harness.state.copy(payment = harness.state.payment!!.copy(action = MarketplacePaymentAction("qr_code", ""))) }
        onNodeWithContentDescription(AppStrings.marketplace_payment_qr).assertDoesNotExist()
    }
    private fun ComposeUiTest.renderDetail(harness: DetailHarness, dark: Boolean = false) {
        setContent {
            FolderSpanTheme(darkTheme = dark, dynamicColor = false) {
                Surface(Modifier.fillMaxSize().testTag("detail-page")) {
                    MarketplaceDetailContent(harness.state, { harness.events += it }, { harness.logins++ }, Modifier.fillMaxSize())
                }
            }
        }
    }

    private fun ComposeUiTest.capture(name: String) {
        val output = File("build/reports/marketplace-design/$name.png")
        output.parentFile.mkdirs()
        assertTrue(ImageIO.write(onNodeWithTag("detail-page").captureToImage().toAwtImage(), "png", output))
    }
}

private class DetailHarness {
    var state by mutableStateOf(MarketplaceUiState(
        selectedId = "org.example.rename",
        detail = MarketplaceDetail("org.example.rename", "批量重命名", "author", "FolderSpan Labs",
            description = "按规则批量整理文件名称，让文件井井有条。支持添加前后缀、序号与文本替换，可在执行前预览结果。",
            shortDescription = "从杂乱到有序，轻松整理每个文件名。", isFree = false, priceMinor = 1000, currency = "CNY",
            allVersionRating = 4.8, allVersionRatingCount = 128),
        pack = MarketplacePackage("org.example.rename", 1, "1.2.0", "snapshot", "quote", "author", 1000, "CNY", "hash", 1024, "key",
            listOf("android", "linux", "ios", "wasm", "windows", "js", "mac"), minHostVersion = "1.0.0", permissions = listOf("files.read"), apiVersion = 1, canInstall = true),
        versions = listOf(MarketplaceVersion(1, "1.2.0", "新增文本替换与序号规则，优化重命名预览。"), MarketplaceVersion(2, "1.1.0")),
        images = listOf(previewImage("Rename preview"), previewImage("Naming rules"), previewImage("Rename results")),
    ))
    val events = mutableListOf<MarketplaceEvent>()
    var logins = 0
}

private fun previewImage(title: String, accent: Color = Color(0xe7eddd)): ByteArray {
    val image = BufferedImage(640, 400, BufferedImage.TYPE_INT_RGB)
    image.createGraphics().apply {
        color = Color(0xf6f8f1); fillRect(0, 0, 640, 400)
        color = accent; fillRect(0, 0, 180, 400)
        color = Color(0x26351e); font = Font("SansSerif", Font.BOLD, 24); drawString(title, 208, 48)
        font = Font("SansSerif", Font.PLAIN, 17)
        listOf("Files", "Documents", "Pictures", "Downloads").forEachIndexed { index, text -> drawString(text, 24, 48 + index * 56) }
        repeat(4) { index ->
            color = accent; fillRoundRect(208, 80 + index * 60, 400, 44, 8, 8)
            color = Color(0x26351e); drawString("Document_0${index + 1}.pdf", 228, 109 + index * 60)
        }
        dispose()
    }
    return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
}
