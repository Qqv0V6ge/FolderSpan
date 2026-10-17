package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import com.folderspan.pro.domain.model.MarketplaceFacet
import com.folderspan.pro.domain.model.MarketplaceFacets
import com.folderspan.pro.domain.model.PluginCardUi
import com.folderspan.pro.test.ChineseLocalizationTest
import com.folderspan.ui.components.pagestate.PageAppendState
import com.folderspan.ui.components.pagestate.PageErrorState
import com.folderspan.ui.components.pagestate.PageErrorType
import com.folderspan.ui.components.pagestate.PageRefreshState
import com.folderspan.ui.components.pagestate.PageStateTestTags
import com.folderspan.ui.components.pagestate.PageViewState
import com.folderspan.ui.theme.FolderSpanTheme
import io.github.skeptick.libres.LibresSettings
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class MarketplaceCatalogComposeTest : ChineseLocalizationTest() {
    @Test
    fun appBarShowsOneTitleAndReturnsFromDetailBeforeLeavingMarketplace() = runSkikoComposeUiTest(size = Size(360f, 800f), testTimeout = 60.seconds) {
        var state by mutableStateOf(MarketplaceUiState())
        var backs = 0
        val events = mutableListOf<MarketplaceEvent>()
        setContent {
            FolderSpanTheme(dynamicColor = false) {
                MarketplacePage(
                    state = state,
                    onNavigateBack = { backs++ },
                    onEvent = {
                        events += it
                        if (it == MarketplaceEvent.Close) state = state.copy(selectedId = null)
                    },
                )
            }
        }
        onAllNodesWithText(AppStrings.ui_plug_market).assertCountEquals(1)
        onNodeWithContentDescription(AppStrings.ui_return).assertIsDisplayed().performClick()
        onNodeWithContentDescription(AppStrings.marketplace_account).assertDoesNotExist()
        runOnIdle {
            assertEquals(1, backs)
            state = state.copy(selectedId = "plugin", signedIn = true)
        }
        onAllNodesWithText(AppStrings.ui_plug_market).assertCountEquals(1)
        onNodeWithContentDescription(AppStrings.marketplace_account).assertDoesNotExist()
        onNodeWithContentDescription(AppStrings.ui_return).performClick()
        runOnIdle {
            assertEquals(MarketplaceEvent.Close, events.single())
            assertEquals(1, backs)
        }
        onNodeWithContentDescription(AppStrings.ui_return).performClick()
        runOnIdle { assertEquals(2, backs) }
    }

    @Test
    fun selectedDesignAdaptsToWindowSizesAndKeepsEveryPluginReachable() {
        val sizes = listOf(360 to 800, 640 to 360, 720 to 800, 812 to 648, 1024 to 768, 1366 to 900, 1600 to 900)
        for ((width, height) in sizes) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f), testTimeout = 60.seconds) {
                renderCatalog(CatalogHarness())
                onNodeWithTag("catalog-search").assertIsDisplayed()
                onNodeWithTag("catalog-filters").assertIsDisplayed()
                onNodeWithTag("catalog-item-rename").assertIsDisplayed()
                val first = onNodeWithTag("catalog-item-rename").fetchSemanticsNode().boundsInRoot
                if (width == 812) {
                    val second = onNodeWithTag("catalog-item-compress").fetchSemanticsNode().boundsInRoot
                    assertTrue(abs(first.top - second.top) < 1f, "812 dp should have two items in its first row")
                    assertTrue(second.left >= first.right, "The two columns must not overlap")
                }
                if (width == 360) {
                    val second = onNodeWithTag("catalog-item-compress").fetchSemanticsNode().boundsInRoot
                    assertTrue(second.top >= first.bottom, "Compact windows must use one column")
                    assertTrue(abs(first.left - second.left) < 1f)
                }
                assertTrue(first.left >= 0 && first.right <= width, "Catalog item must fit the viewport")
                capturePage("catalog-${width}x${height}-light")
                onNodeWithTag("catalog-list").performScrollToNode(hasTestTag("catalog-item-text"))
                onNodeWithTag("catalog-item-text").assertIsDisplayed()
            }
        }
    }

    @Test
    fun darkAndEnglishCatalogsUseTheRealThemeAndLocalizedControls() {
        for ((dark, english) in listOf(true to false, false to true)) {
            LibresSettings.languageCode = if (english) "en" else "zhHans"
            runSkikoComposeUiTest(size = Size(812f, 648f), density = Density(1f), testTimeout = 60.seconds) {
                renderCatalog(CatalogHarness(english = english), dark = dark)
                onNodeWithText(AppStrings.ui_plug_market).assertIsDisplayed()
                onNodeWithText(if (english) "Batch Rename" else "批量重命名").assertIsDisplayed()
                capturePage("catalog-812x648-${if (dark) "dark" else "english"}")
            }
        }
    }

    @Test
    fun narrowAndShortWindowsKeepLocalizedLargeTextFiltersReachable() {
        val configurations = listOf(
            Triple(360 to 800, false, 1f) to false,
            Triple(360 to 800, true, 1.3f) to false,
            Triple(640 to 360, false, 1f) to false,
            Triple(360 to 800, false, 1f) to true,
            Triple(812 to 648, false, 1f) to false,
        )
        for ((configuration, dark) in configurations) {
            val (size, english, fontScale) = configuration
            val (width, height) = size
            LibresSettings.languageCode = if (english) "en" else "zhHans"
            runSkikoComposeUiTest(
                size = Size(width.toFloat(), height.toFloat()),
                density = Density(1f, fontScale = fontScale),
                testTimeout = 60.seconds,
            ) {
                val harness = CatalogHarness(english = english)
                renderCatalog(harness, dark = dark)
                val suffix = "${width}x${height}-${if (english) "english" else "chinese"}-font${(fontScale * 100).toInt()}-${if (dark) "dark" else "light"}"
                onNodeWithTag("catalog-search").assertIsDisplayed()
                onNodeWithTag("catalog-filters").assertIsDisplayed()
                capturePage("catalog-$suffix")
                onNodeWithTag("catalog-filters").performClick()
                captureSheet("filters-$suffix")
                val contentBounds = onNodeWithTag("catalog-filter-content").fetchSemanticsNode().boundsInRoot
                val boundsContext = "content=$contentBounds, window=${width}x$height, fontScale=$fontScale, dark=$dark"
                assertTrue(contentBounds.left >= 0 && contentBounds.right <= width, "Filter sheet content must fit window width: $boundsContext")
                assertTrue(contentBounds.top >= 0, "Filter sheet content must fit window height: $boundsContext")
                assertTrue(abs(contentBounds.bottom - height) < 1f, "Filter sheet must meet the window's bottom edge: $boundsContext")
                val closeBounds = onNodeWithTag("catalog-close-filters").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                onNodeWithTag("catalog-price-min").performScrollTo().assertIsDisplayed().performTextInput("1.25")
                onNodeWithTag("catalog-price-apply").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
                runOnIdle { assertEquals(MarketplaceEvent.PriceRangeChanged(125, null), harness.events.last()) }
                val closeAfterScroll = onNodeWithTag("catalog-close-filters").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(abs(closeBounds.top - closeAfterScroll.top) < 1f,
                    "Close must remain fixed while filters scroll: before=$closeBounds, after=$closeAfterScroll, $boundsContext")
                onNodeWithTag("catalog-close-filters").performClick()
                onNodeWithTag("catalog-filter-sheet").assertDoesNotExist()
            }
        }
    }

    @Test
    fun searchSortPlatformAndNavigationDispatchExistingEvents() = runSkikoComposeUiTest(size = Size(812f, 648f), testTimeout = 60.seconds) {
        val harness = CatalogHarness()
        renderCatalog(harness)
        onNodeWithTag("catalog-search").performTextInput("校验")
        runOnIdle { assertEquals(MarketplaceEvent.QueryChanged("校验"), harness.events.last()) }
        onNodeWithTag("catalog-sort-downloads").performClick()
        runOnIdle { assertEquals(MarketplaceEvent.SortChanged("downloads", "desc"), harness.events.last()) }
        onNodeWithTag("catalog-sort-price").performClick()
        runOnIdle { assertEquals(MarketplaceEvent.SortChanged("price", "asc"), harness.events.last()) }
        onNodeWithTag("catalog-sort-price").performClick()
        runOnIdle { assertEquals(MarketplaceEvent.SortChanged("price", "desc"), harness.events.last()) }
        onNodeWithTag("catalog-sort-updatedAt").performClick()
        runOnIdle { assertEquals(MarketplaceEvent.SortChanged("updatedAt", "desc"), harness.events.last()) }
        onNodeWithTag("catalog-platform").performClick()
        onNodeWithText("Android").performClick()
        runOnIdle { assertEquals(MarketplaceEvent.PlatformChanged("android"), harness.events.last()) }
        onNodeWithTag("catalog-platform").assertTextContains("Android")
        onNodeWithTag("catalog-item-rename").performClick()
        runOnIdle { assertEquals(MarketplaceEvent.Open("rename"), harness.events.last()) }
        onNodeWithContentDescription(AppStrings.marketplace_account).assertDoesNotExist()
    }

    @Test
    fun searchKeepsFocusAndQueryWhenResultsBecomeEmptyOrLoading() = runSkikoComposeUiTest(size = Size(812f, 648f), testTimeout = 60.seconds) {
        val harness = CatalogHarness()
        renderCatalog(harness)
        onNodeWithTag("catalog-search").requestFocus().assertIsFocused().performTextInput("校验")
        for (nextState in listOf(
            PageViewState.Empty(AppStrings.ui_there_no_plugins_yet),
            PageViewState.Content,
            PageViewState.Loading,
            PageViewState.Content,
        )) {
            runOnIdle { harness.pageState = nextState }
            onNodeWithTag("catalog-search").assertIsFocused().assertTextContains("校验")
            runOnIdle { assertEquals("校验", harness.state.query) }
        }
    }

    @Test
    fun keyboardCanReachFiltersAndSheetSupportsAccessibleDismissal() = runSkikoComposeUiTest(size = Size(812f, 648f), testTimeout = 60.seconds) {
        renderCatalog(CatalogHarness())
        onNodeWithTag("catalog-search").requestFocus().performKeyInput { pressKey(Key.Tab) }
        onNodeWithTag("catalog-filters").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        onNodeWithTag("catalog-price-min").assertExists()
        onNode(
            SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss) and hasAnyAncestor(hasTestTag("catalog-filter-sheet")),
            useUnmergedTree = true,
        ).performSemanticsAction(SemanticsActions.Dismiss)
        onNodeWithTag("catalog-filter-sheet").assertDoesNotExist()
        onNodeWithTag("catalog-filters").performClick()
        onNodeWithTag("catalog-close-filters").performClick()
        onNodeWithTag("catalog-price-min").assertDoesNotExist()
    }

    @Test
    fun priceDraftRejectsInvalidValuesAndOnlyAppliesExactMinorUnits() = runSkikoComposeUiTest(size = Size(812f, 648f), testTimeout = 60.seconds) {
        val harness = CatalogHarness()
        renderCatalog(harness)
        onNodeWithTag("catalog-filters").performClick()
        onNodeWithTag("catalog-price-min").performScrollTo().performTextInput("1.234")
        onNodeWithTag("catalog-price-apply").performScrollTo().assertIsNotEnabled()
        onNodeWithText(AppStrings.marketplace_price_invalid).assertIsDisplayed()
        runOnIdle { assertTrue(harness.events.none { it is MarketplaceEvent.PriceRangeChanged }) }
        onNodeWithTag("catalog-price-min").performScrollTo().performTextReplacement("12.00")
        onNodeWithTag("catalog-price-max").performScrollTo().performTextInput("1.25")
        onNodeWithTag("catalog-price-apply").performScrollTo().assertIsNotEnabled()
        onNodeWithText(AppStrings.marketplace_price_range_invalid).assertIsDisplayed()
        runOnIdle { assertTrue(harness.events.none { it is MarketplaceEvent.PriceRangeChanged }) }
        onNodeWithTag("catalog-price-min").performScrollTo().performTextReplacement("1.25")
        onNodeWithTag("catalog-price-max").performScrollTo().performTextReplacement("12.00")
        onNodeWithTag("catalog-price-apply").performScrollTo().performClick()
        runOnIdle { assertEquals(MarketplaceEvent.PriceRangeChanged(125, 1200), harness.events.last()) }
        captureSheet("filters-812x648-light")
        onNodeWithTag("catalog-close-filters").performClick()
        onNodeWithTag("catalog-filters").performClick()
        onNodeWithTag("catalog-price-min").assertTextContains("1.25")
        onNodeWithTag("catalog-price-max").assertTextContains("12.00")
        onNodeWithTag("catalog-clear-filters").performScrollTo().performClick()
        runOnIdle {
            assertEquals(null, harness.state.minPriceMinor)
            assertEquals(null, harness.state.maxPriceMinor)
        }
    }

    @Test
    fun advancedFiltersKeepSelectionsAcrossClosingAndClearTogether() = runSkikoComposeUiTest(size = Size(812f, 648f), testTimeout = 60.seconds) {
        val harness = CatalogHarness()
        renderCatalog(harness)
        onNodeWithTag("catalog-filters").performClick()
        onNode(hasClickAction() and hasAnyAncestor(hasTestTag("catalog-category"))).performClick()
        onNodeWithText("效率工具").performClick()
        runOnIdle { assertEquals(MarketplaceEvent.CategoryChanged("tools"), harness.events.last()) }
        onNode(hasClickAction() and hasAnyAncestor(hasTestTag("catalog-tag"))).performClick()
        onNodeWithText("离线可用").performClick()
        runOnIdle { assertEquals(MarketplaceEvent.TagChanged("offline"), harness.events.last()) }
        onNodeWithTag("catalog-free").performClick()
        runOnIdle { assertEquals(MarketplaceEvent.FreeChanged(true), harness.events.last()) }
        onNodeWithTag("catalog-paid").performClick()
        onNodeWithTag("catalog-paid").assertIsSelected()
        onNodeWithTag("catalog-free").assertIsNotSelected()
        onNodeWithTag("catalog-close-filters").performClick()
        onNodeWithTag("catalog-filters").performClick()
        onNodeWithText(AppStrings.marketplace_category + ": 效率工具").assertIsDisplayed()
        onNodeWithText(AppStrings.marketplace_tag + ": 离线可用").assertIsDisplayed()
        onNodeWithTag("catalog-paid").assertIsSelected()
        onNodeWithTag("catalog-clear-filters").performScrollTo().performClick()
        runOnIdle {
            assertEquals("", harness.state.category)
            assertEquals("", harness.state.tag)
            assertEquals(false, harness.state.onlyFree)
            assertEquals(false, harness.state.onlyPaid)
        }
    }

    @Test
    fun facetFailureOnlyAppearsInsideFiltersAndRetriesWithoutReloadingCatalog() = runSkikoComposeUiTest(size = Size(812f, 648f), testTimeout = 60.seconds) {
        val harness = CatalogHarness().apply { state = state.copy(facetsError = "网络连接失败，请稍后重试。") }
        renderCatalog(harness)
        onNodeWithTag("catalog-item-rename").assertIsDisplayed()
        onNodeWithText(AppStrings.marketplace_facets_unavailable, substring = true).assertDoesNotExist()
        onNodeWithTag("catalog-filters").performClick()
        onNode(hasText(AppStrings.marketplace_facets_unavailable, substring = true) and hasAnyAncestor(hasTestTag("catalog-facets-snackbar"))).assertIsDisplayed()
        onNodeWithTag("catalog-facets-error").assertDoesNotExist()
        captureSheet("filters-facets-error")
        onNode(hasText(AppStrings.ui_try_again) and hasAnyAncestor(hasTestTag("catalog-filter-sheet"))).performClick()
        runOnIdle {
            assertEquals(MarketplaceEvent.ReloadFacets, harness.events.last())
            assertEquals(0, harness.refreshCount)
            assertEquals(0, harness.retryCount)
        }
        onNodeWithTag("catalog-close-filters").performClick()
        onNodeWithTag("catalog-item-rename").assertIsDisplayed()
        onNodeWithText(AppStrings.marketplace_facets_unavailable, substring = true).assertDoesNotExist()
    }

    @Test
    fun firstLoadErrorsAndEmptyStatesAreExclusiveAndRetryIsAvailable() = runSkikoComposeUiTest(size = Size(812f, 648f), testTimeout = 60.seconds) {
        val harness = CatalogHarness().apply {
            pageState = PageViewState.Error(PageErrorState(PageErrorType.Connection))
        }
        renderCatalog(harness)
        onNodeWithTag(PageStateTestTags.Error).assertIsDisplayed()
        onNodeWithTag(PageStateTestTags.Empty).assertDoesNotExist()
        onNodeWithTag("catalog-item-rename").assertDoesNotExist()
        capturePage("catalog-812x648-error")
        onNodeWithText(AppStrings.ui_try_again).performClick()
        runOnIdle {
            assertEquals(1, harness.retryCount)
            harness.pageState = PageViewState.Empty(AppStrings.ui_there_no_plugins_yet)
        }
        onNodeWithTag(PageStateTestTags.Empty).assertIsDisplayed()
        onNodeWithTag(PageStateTestTags.Error).assertDoesNotExist()
        onNodeWithText(AppStrings.ui_there_no_plugins_yet).assertIsDisplayed()
        capturePage("catalog-812x648-empty")
    }

    @Test
    fun refreshAndAppendFailuresKeepCardsAndRetryIndependently() = runSkikoComposeUiTest(size = Size(812f, 648f), testTimeout = 60.seconds) {
        val harness = CatalogHarness().apply { refreshState = PageRefreshState.Error("刷新未完成") }
        renderCatalog(harness)
        onNodeWithTag("catalog-item-rename").assertIsDisplayed()
        onNodeWithTag(PageStateTestTags.RefreshError).assertDoesNotExist()
        onNode(hasText("刷新未完成") and hasAnyAncestor(hasTestTag("marketplace-catalog-snackbar"))).assertIsDisplayed()
        onNode(hasText(AppStrings.ui_try_again) and hasAnyAncestor(hasTestTag("marketplace-catalog-snackbar"))).performClick()
        runOnIdle {
            assertEquals(1, harness.refreshCount)
            assertEquals(0, harness.retryCount)
            harness.refreshState = PageRefreshState.Idle
            harness.appendState = PageAppendState.Error("更多插件暂时无法加载")
        }
        onNode(hasText("更多插件暂时无法加载") and hasAnyAncestor(hasTestTag("marketplace-catalog-snackbar"))).assertIsDisplayed()
        onNode(hasText(AppStrings.ui_try_again) and hasAnyAncestor(hasTestTag("marketplace-catalog-snackbar"))).performClick()
        runOnIdle { assertEquals(1, harness.retryCount) }
    }

    private fun ComposeUiTest.renderCatalog(harness: CatalogHarness, dark: Boolean = false) {
        setContent {
            FolderSpanTheme(darkTheme = dark, dynamicColor = false) {
                Scaffold(
                    modifier = Modifier.fillMaxSize().testTag("marketplace-page"),
                    topBar = { MarketplaceTopBar(onBack = {}) },
                ) { padding ->
                    MarketplaceCatalogContent(
                        state = harness.state,
                        itemCount = harness.items.size,
                        itemAt = { harness.items[it] },
                        itemKey = { harness.items[it].pluginId },
                        pageState = harness.pageState,
                        refreshState = harness.refreshState,
                        appendState = harness.appendState,
                        onEvent = harness::dispatch,
                        onRefresh = { harness.refreshCount++ },
                        onRetry = { harness.retryCount++ },
                        modifier = Modifier.padding(padding).fillMaxSize(),
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.capturePage(name: String) = capture(name, onNodeWithTag("marketplace-page"))

    private fun ComposeUiTest.captureSheet(name: String) =
        capture(name, onNode(isRoot() and hasAnyDescendant(hasTestTag("catalog-filter-sheet"))))

    private fun capture(name: String, node: SemanticsNodeInteraction) {
        val output = File("build/reports/marketplace-design/$name.png")
        output.parentFile.mkdirs()
        assertTrue(ImageIO.write(node.captureToImage().toAwtImage(), "png", output))
    }
}

private class CatalogHarness(english: Boolean = false) {
    var state by mutableStateOf(
        MarketplaceUiState(facets = MarketplaceFacets(
            categories = listOf(MarketplaceFacet("tools", "效率工具"), MarketplaceFacet("media", "图片与媒体")),
            tags = listOf(MarketplaceFacet("offline", "离线可用"), MarketplaceFacet("batch", "批量处理")),
        )),
    )
    var pageState: PageViewState by mutableStateOf(PageViewState.Content)
    var refreshState: PageRefreshState by mutableStateOf(PageRefreshState.Idle)
    var appendState: PageAppendState by mutableStateOf(PageAppendState.Idle)
    val events = mutableListOf<MarketplaceEvent>()
    var refreshCount = 0
    var retryCount = 0
    val items = catalogFixture(english)

    fun dispatch(event: MarketplaceEvent) {
        events += event
        state = when (event) {
            is MarketplaceEvent.QueryChanged -> state.copy(query = event.value)
            is MarketplaceEvent.PlatformChanged -> state.copy(platform = event.value)
            is MarketplaceEvent.CategoryChanged -> state.copy(category = event.value)
            is MarketplaceEvent.TagChanged -> state.copy(tag = event.value)
            is MarketplaceEvent.PriceRangeChanged -> state.copy(minPriceMinor = event.min, maxPriceMinor = event.max)
            is MarketplaceEvent.FreeChanged -> state.copy(onlyFree = event.value, onlyPaid = false)
            is MarketplaceEvent.PaidChanged -> state.copy(onlyPaid = event.value, onlyFree = false)
            is MarketplaceEvent.SortChanged -> state.copy(orderBy = event.field, sort = event.direction)
            else -> state
        }
    }
}

private fun catalogFixture(english: Boolean): List<PluginCardUi> {
    val names = if (english) listOf("Batch Rename", "Image Compressor", "Markdown Preview", "File Checksum", "Album Organizer", "Text Tools")
    else listOf("批量重命名", "图片压缩", "Markdown 预览", "文件校验", "相册整理", "文本工具")
    val descriptions = if (english) listOf("Organize file names with rules", "Smaller images, clear details", "Make documents easier to read", "Quickly verify file integrity", "Organize photos by date", "Everyday text processing")
    else listOf("按规则整理文件名", "更小体积，保留清晰", "让文档更易阅读", "快速检查文件完整性", "按日期归档照片", "常用文本处理")
    val ids = listOf("rename", "compress", "markdown", "checksum", "album", "text")
    val prices = listOf(0L, 1200L, 0L, 0L, 600L, 0L)
    val categories = listOf("file", "media", "markdown", "file", "media", "text")
    return ids.mapIndexed { index, id ->
        PluginCardUi(
            pluginId = id, title = names[index], summary = descriptions[index],
            priceMinor = prices[index], isFree = prices[index] == 0L,
            category = categories[index],
            rating = "4.8", ratingCount = "128", downloads = "1,024", version = "1.0.0",
            authorId = "fixture-author", status = "published",
        )
    }
}
