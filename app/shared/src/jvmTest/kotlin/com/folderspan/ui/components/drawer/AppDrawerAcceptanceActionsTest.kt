package com.folderspan.ui.components.drawer

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.Local
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class AppDrawerAcceptanceActionsTest {
    @Test
    fun bookmarkAndDeviceActionsExposeButtonsAndDeliverTheirCallbacks() = runComposeUiTest {
        val folded = AtomicInteger()
        val added = AtomicInteger()
        val bookmarks = AppDrawerBookmarkUiState("/", Local(), true, false, false, emptyList(), {}, {}, {}, {}, { folded.incrementAndGet() })
        val devices = AppDrawerDeviceUiState(Local(), false, 0, emptyMap(), null,
            { added.incrementAndGet() }, {}, {}, {}, {}, {}, { _, _ -> })
        setContent {
            MaterialTheme {
                LazyColumn(Modifier.width(320.dp)) {
                    appDrawerBookmark(bookmarks)
                    appDrawerDevice(devices)
                }
            }
        }
        val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        val expand = AppStrings.download_manager_expand_group.format(arg0 = AppStrings.notification_category_device)
        val bookmarksToggle = onNodeWithContentDescription(AppStrings.ui_collapse_bookmarks)
        assertEquals(bookmarksToggle.fetchSemanticsNode().boundsInRoot.center.x,
            onNodeWithContentDescription(expand).fetchSemanticsNode().boundsInRoot.center.x)
        bookmarksToggle.assert(button).performClick()
        onNodeWithContentDescription(AppStrings.ui_add_device).assert(button).performClick()
        assertEquals(1, folded.get())
        assertEquals(1, added.get())
    }
}
