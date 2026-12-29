package com.folderspan.ui.screen.device

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import com.folderspan.service.message.DeviceMessageFilter
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.theme.FolderSpanTheme
import io.github.skeptick.libres.LibresSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class TransferAssistantDesignTest : ChineseLocalizationTest() {
    @Test
    fun largeEnglishFiltersDoNotCompeteForTheSameSpace() = runSkikoComposeUiTest(
        size = Size(320f, 640f), density = Density(1f, 1.3f),
    ) {
        LibresSettings.languageCode = "en"
        val filter = mutableStateOf(ConversationFilter())
        setContent {
            FolderSpanTheme(darkTheme = true, dynamicColor = false) {
                Column {
                    ConversationListSearch(filter.value, { filter.value = it }, if (filter.value.unread) 0 else 3)
                }
            }
        }
        val offline = onNodeWithText(AppStrings.device_message_offline).assertIsDisplayed()
        val unread = onNodeWithText(AppStrings.ui_notification_filter_unread).assertIsDisplayed()
        assertTrue(offline.fetchSemanticsNode().boundsInRoot.bottom <= unread.fetchSemanticsNode().boundsInRoot.top)
        offline.performClick()
        onNodeWithText(AppStrings.transfer_clear_filters).assertIsDisplayed()
        unread.performClick()
        onNodeWithText(AppStrings.transfer_clear_filters).assertDoesNotExist()
        runOnIdle { assertEquals(ConversationFilter(online = false, unread = true), filter.value) }
    }

    @Test
    fun bothFiltersKeepResetAndApplyVisibleWhileEditing() {
        for (size in listOf(Size(360f, 800f), Size(640f, 320f), Size(480f, 260f), Size(480f, 240f))) {
            for (history in listOf(false, true)) {
                checkFilter(size, history)
            }
        }
    }

    private fun checkFilter(size: Size, history: Boolean) = runSkikoComposeUiTest(
        size = size, density = Density(1f, if (size.height == 240f) 1.3f else 1f),
    ) {
        val devices = mutableStateOf(ConversationFilter())
        val records = mutableStateOf(DeviceMessageFilter())
        setContent {
            FolderSpanTheme(darkTheme = history, dynamicColor = false) {
                if (history) {
                    Column {
                        HistorySearch("", {}, {}, records.value, { records.value = it }) {}
                    }
                } else ConversationFilterAction(devices.value) { devices.value = it }
            }
        }
        val open = if (history) AppStrings.transfer_filter_history else AppStrings.ui_search_filter
        onNodeWithContentDescription(open).performClick()
        val reset = onNodeWithText(AppStrings.ui_reset).assertIsDisplayed().assertIsNotEnabled()
        val apply = onNodeWithText(AppStrings.ui_application).assertIsDisplayed().assertIsEnabled()
        fun bounds() = listOf(reset, apply).map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        val initial = bounds()
        assertTrue(initial.all { it.top >= 0 && it.bottom <= size.height && it.height >= 40f })
        val sort = onNodeWithText(if (history) AppStrings.transfer_sort_oldest else AppStrings.transfer_sort_name)
        sort.performScrollTo().performClick()
        assertEquals(initial, bounds())
        reset.assertIsEnabled().performClick()
        sort.assertIsNotSelected().performScrollTo().performClick()
        apply.performClick()
        apply.assertDoesNotExist()
        runOnIdle {
            if (history) assertTrue(records.value.oldestFirst)
            else assertEquals(ConversationSort.Name, devices.value.sort)
        }
    }

    @Test
    fun sendStaysVisibleWhenSelectingTheLastDeviceInAShortWindow() = runSkikoComposeUiTest(
        size = Size(480f, 240f), density = Density(1f, 1.3f),
    ) {
        val names = (1..12).associate { it.toString() to "Laptop $it" }
        val sent = mutableListOf<String>()
        setContent {
            FolderSpanTheme(darkTheme = false, dynamicColor = false) {
                DeviceSendEditor(
                    initialText = "draft", title = AppStrings.transfer_send_content,
                    connected = names.keys, nearby = emptySet(), names = names,
                    onDismiss = {}, onSent = {}, send = { id, _ -> sent += id },
                )
            }
        }
        val send = onNodeWithText(AppStrings.ui_send).assertIsDisplayed().assertIsNotEnabled()
        val bounds = send.fetchSemanticsNode().boundsInRoot
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Laptop 12"))
        onNodeWithText("Laptop 12").performClick()
        assertEquals(bounds, send.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        send.assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5000) { sent.isNotEmpty() }
        assertEquals(listOf("12"), sent)
    }
}
