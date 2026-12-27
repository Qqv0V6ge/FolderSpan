package com.folderspan.ui.screen.bookmark

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.ui.state.file.displayName
import com.folderspan.ui.theme.FolderSpanTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class BookmarkFilterSheetTest {
    @Test
    fun shortSheetKeepsBothActionsVisibleWhileScrollingTypes() = runSkikoComposeUiTest(
        size = Size(480f, 240f), density = Density(1f),
    ) {
        var resets = 0
        var searches = 0
        setContent {
            FolderSpanTheme(dynamicColor = false) {
                BookmarkFilterSheet(
                    searchDraft = "",
                    onSearchDraftChange = {},
                    selectedType = null,
                    onTypeChange = {},
                    onReset = { resets++ },
                    onSearch = { searches++ },
                    onDismiss = {},
                )
            }
        }
        val reset = onNodeWithText(AppStrings.ui_reset).assertIsDisplayed()
        val search = onNodeWithText(AppStrings.ui_search).assertIsDisplayed()
        val resetBounds = reset.fetchSemanticsNode().boundsInRoot
        val searchBounds = search.fetchSemanticsNode().boundsInRoot
        assertTrue(resetBounds.height >= 40f && searchBounds.height >= 40f)
        onNodeWithText(DrawerBookmarkType.Home.displayName()).performScrollTo().assertIsDisplayed()
        assertEquals(resetBounds, reset.fetchSemanticsNode().boundsInRoot)
        assertEquals(searchBounds, search.fetchSemanticsNode().boundsInRoot)
        reset.performClick()
        search.performClick()
        runOnIdle {
            assertEquals(1, resets)
            assertEquals(1, searches)
        }
    }
}
