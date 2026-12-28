package com.folderspan.ui.screen.device

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.StatusEnum
import com.folderspan.data.main.device.DeviceType
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.service.createDatabase
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.message.*
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.components.file.FileSelectorFeatureKeys
import com.folderspan.ui.components.file.fileSelectorEntryTestTag
import com.folderspan.ui.navigation.*
import com.folderspan.ui.screen.file.share.FileShareScreen
import com.folderspan.ui.screen.task.TaskResultScreen
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DeviceRoleState
import com.folderspan.ui.state.device.DeviceSettingsState
import com.folderspan.ui.state.file.FileFilterState
import com.folderspan.ui.state.file.FileRecentState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.*
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import strings.AppStrings
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
class ConversationAttachmentUiTest : ChineseLocalizationTest() {
    @Test
    fun deviceManagerOpensTheDiscoveredPeerAndNotAnOfflineNamesake() =
        withConversationFixture { devices, _, _, navigator ->
            val koin = devices.getKoin()
            val database = koin.get<FolderSpanDatabase>()
            database.deviceQueries.insert("former", "Phone", null, null, DeviceType.Android)
            devices.socketDevices.add(SocketDevice("nearby", "Phone", "/", type = DeviceType.Android))
            koin.loadModules(listOf(module {
                single { DeviceCertificateState(database) }
                single { DeviceSettingsState(database) }
                single { DeviceRoleState(database, get()) }
            }))
            runSkikoComposeUiTest(size = Size(390f, 800f)) {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator) { DeviceScreen().Content() }
                    }
                }
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Phone").fetchSemanticsNodes().size == 2 }
                onNodeWithContentDescription(AppStrings.device_messages).assertIsDisplayed().performClick()
                runOnIdle {
                    val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
                    assertEquals("nearby", assertIs<DeviceMessageScreen>(AppRoutePayloadStore.resolve(route)).peerDeviceId)
                    assertTrue(devices.deviceMessageLiveEndpoints.value.isEmpty())
                }
            }
        }

    @Test
    fun nearbyPeerRequiresAConnectionBeforeShowingTheComposer() = withConversationFixture { devices, _, _, navigator ->
        val peer = SocketDevice("nearby", "Phone", "/", type = DeviceType.Android)
        devices.socketDevices.add(peer)
        runSkikoComposeUiTest(size = Size(390f, 800f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        DeviceMessageScreen("nearby", "Phone").Content()
                    }
                }
            }
            onNode(hasSetTextAction()).assertDoesNotExist()
            onNodeWithContentDescription(AppStrings.transfer_attachment).assertDoesNotExist()
            onNodeWithContentDescription(AppStrings.ui_send).assertDoesNotExist()
            onNodeWithText(AppStrings.transfer_text_once).assertDoesNotExist()
            onNodeWithText(AppStrings.ui_connect).assertIsDisplayed().performClick()
            onNodeWithText(AppStrings.ui_connect_new_devices).assertIsDisplayed()
            onNodeWithText(AppStrings.ui_cancel).performClick()
            runOnIdle { devices.updateSocketDeviceConnectType(peer, ConnectType.Loading) }
            onNodeWithText(AppStrings.ui_connecting).assertIsDisplayed()
            onNode(hasSetTextAction()).assertDoesNotExist()
            onNodeWithText(AppStrings.ui_cancel).performClick()
            onNodeWithText(AppStrings.ui_connect).assertIsDisplayed()
            onNodeWithContentDescription(AppStrings.ui_send).assertDoesNotExist()
        }
    }

    @Test
    fun firstAttachmentAppearsInAnOpenEmptyConversationWithoutAnotherEvent() =
        withConversationFixture { devices, store, _, navigator ->
            runSkikoComposeUiTest(size = Size(390f, 800f)) {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator) {
                            DeviceMessageScreen("peer", "Phone").Content()
                        }
                    }
                }
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText(AppStrings.device_message_no_history).fetchSemanticsNodes().isNotEmpty()
                }
                waitForIdle()
                store.insertAttachment(
                    "peer", DeviceMessageDirection.Incoming,
                    DeviceAttachment("batch", "first", "first.png", 100), 100L, isRead = true,
                )
                devices.refreshDeviceMessageConversations()
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText("first.png").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("first.png").assertIsDisplayed()
            }
        }

    @Test
    fun conversationUsesStoredNameAfterDiscoveryExpires() = withConversationFixture { devices, _, _, navigator ->
        devices.getKoin().get<FolderSpanDatabase>().deviceQueries.insert("peer", "Guest phone", null, null, DeviceType.Android)
        runSkikoComposeUiTest(size = Size(390f, 800f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        DeviceMessageScreen("peer", "peer").Content()
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Guest phone").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription(AppStrings.ui_send).assertDoesNotExist()
            onNodeWithText(AppStrings.ui_connect).assertDoesNotExist()
        }
    }

    @Test
    fun narrowOfflineConversationSearchesOlderAttachmentAndOpensItsTaskByKeyboard() = withConversationFixture {
        devices, store, tasks, navigator ->
        val task = Task(taskType = TaskType.Copy, status = StatusEnum.SUCCESS)
        tasks.tasks.add(task)
        val old = DeviceAttachment(
            "batch", "old", "report-2025.pdf", 128L,
            status = DeviceAttachmentStatus.Saved, taskKey = task.key, bytesTransferred = 128L,
        )
        runBlocking {
            store.insertAttachment("peer", DeviceMessageDirection.Incoming, old, 100L)
            store.insertAttachment("other", DeviceMessageDirection.Incoming, old.copy(name = "report-private.pdf"), 120L)
            repeat(51) { i ->
                store.insertOutgoing("peer", prepareDeviceMessage("newer $i", newDeviceMessageId(), 200L + i), 200L + i)
            }
            devices.refreshDeviceMessageConversations()
        }
        runSkikoComposeUiTest(size = Size(390f, 800f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        DeviceMessageScreen("peer", "Laptop").Content()
                    }
                }
            }
            onNodeWithContentDescription(AppStrings.ui_send).assertDoesNotExist()
            onNodeWithContentDescription(AppStrings.transfer_attachment).assertDoesNotExist()
            onNodeWithText(old.name).assertDoesNotExist()
            onNodeWithContentDescription(AppStrings.transfer_search).requestFocus().performKeyInput { pressKey(Key.Enter) }
            onNode(hasSetTextAction() and isEnabled()).performTextInput("report")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText(old.name).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("report-private.pdf").assertDoesNotExist()
            onNodeWithText(old.name).performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText(AppStrings.ui_task).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(AppStrings.ui_saved, substring = true).assertIsDisplayed()
            onNodeWithContentDescription(AppStrings.transfer_search).performClick()
            onNode(hasSetTextAction() and isEnabled()).assertTextContains("report")
            onNode(hasSetTextAction() and isEnabled()).performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription(AppStrings.transfer_attachment_copy_name).assertDoesNotExist()
            onNodeWithContentDescription(AppStrings.ui_more_actions).assertIsDisplayed().performClick()
            onNodeWithText(AppStrings.transfer_attachment_copy_name).assertIsDisplayed().performClick()
            onNodeWithText(AppStrings.ui_task).requestFocus().performKeyInput { pressKey(Key.Enter) }
            runOnIdle {
                assertIs<TaskResultScreen>(AppRoutePayloadStore.resolve(assertIs<AppRoute.Payload>(navigator.currentRoute)))
            }
        }
    }

    @Test
    fun savedAttachmentGrowsWithoutPushingActionsBelowTheComposer() = withConversationFixture {
        devices, store, _, navigator ->
        val item = DeviceAttachment("batch", "item", "notes.txt", 64L)
        runBlocking {
            repeat(10) { i ->
                val time = 10L + i
                store.persistIncoming("peer", prepareDeviceMessage("line $i", newDeviceMessageId(), time), time, isRead = true)
            }
            store.insertAttachment("peer", DeviceMessageDirection.Incoming, item, 100L)
            devices.refreshDeviceMessageConversations()
        }
        runSkikoComposeUiTest(size = Size(390f, 640f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        DeviceMessageScreen("peer", "Phone").Content()
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText(item.name).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription(AppStrings.transfer_latest).assertDoesNotExist()
            runBlocking {
                val saved = item.copy(status = DeviceAttachmentStatus.Saved, localPath = "notes.txt", sequence = 1)
                assertTrue(store.updateAttachment("peer", DeviceMessageDirection.Incoming, saved))
                devices.refreshDeviceMessageConversations()
            }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText(AppStrings.ui_saved).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            onNodeWithContentDescription(AppStrings.transfer_latest).assertDoesNotExist()
            val open = onNodeWithText(AppStrings.ui_open).assertIsDisplayed()
            assertTrue(open.getUnclippedBoundsInRoot().bottom <= onNode(hasScrollToIndexAction()).getBoundsInRoot().bottom)
        }
    }

    @Test
    fun shrinkingTheWindowKeepsTheLatestMessageInViewAndHistoryActionsAboveTheList() = withConversationFixture {
        devices, store, _, navigator ->
        runBlocking {
            repeat(7) { i ->
                val time = 100L + i
                store.persistIncoming("peer", prepareDeviceMessage("row $i", newDeviceMessageId(), time), time, isRead = true)
            }
        }
        val short = mutableStateOf(false)
        runSkikoComposeUiTest(size = Size(760f, 840f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        Box(if (short.value) Modifier.size(740.dp, 320.dp) else Modifier.size(390.dp, 800.dp)) {
                            DeviceMessageScreen("peer", "Phone").Content()
                        }
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("row 6").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("row 6").assertIsDisplayed()
            runOnIdle { short.value = true }
            waitForIdle()
            onNodeWithText("row 6").assertIsDisplayed()
            onNodeWithContentDescription(AppStrings.transfer_latest).assertDoesNotExist()
            onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            val latest = onNodeWithContentDescription(AppStrings.transfer_latest).assertIsDisplayed()
            assertTrue(latest.getBoundsInRoot().bottom <= onNode(hasScrollToIndexAction()).getBoundsInRoot().top)
            latest.performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("row 6").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("row 6").assertIsDisplayed()
        }
    }

    @Test
    fun arrivalKeepsTheReadingPositionAndLatestButtonMovesToTheNewMessage() = withConversationFixture {
        devices, store, _, navigator ->
        fun append(index: Int) = runBlocking {
            val time = 1_000L + index
            store.persistIncoming("peer", prepareDeviceMessage("message $index", newDeviceMessageId(), time), time, isRead = true)
        }
        repeat(56) { append(it) }
        runSkikoComposeUiTest(size = Size(390f, 640f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        DeviceMessageScreen("peer", "Phone").Content()
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("message 55").fetchSemanticsNodes().isNotEmpty() }
            onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            onNodeWithText(AppStrings.device_message_load_older).performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText(AppStrings.device_message_load_older).fetchSemanticsNodes().isEmpty() }
            onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            onNodeWithText("message 0").assertIsDisplayed()
            append(56)
            runBlocking { devices.refreshDeviceMessageConversations() }
            waitForIdle()
            onNodeWithText("message 0").assertIsDisplayed()
            onNodeWithContentDescription(AppStrings.transfer_latest).performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("message 56").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("message 56").assertIsDisplayed()
        }
    }

    @Test
    fun wideHistoryKeepsTheConversationAndSearchSideBySideAndCanReturnToLatest() = withConversationFixture {
        devices, store, _, navigator ->
        runBlocking {
            val file = DeviceAttachment("batch", "doc", "field-notes.pdf", 100L, status = DeviceAttachmentStatus.Saved)
            store.insertAttachment("peer", DeviceMessageDirection.Incoming, file, 100L)
            store.persistIncoming("peer", prepareDeviceMessage("latest", newDeviceMessageId(), 101L), 101L, isRead = true)
            devices.refreshDeviceMessageConversations()
        }
        runSkikoComposeUiTest(size = Size(1150f, 640f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        DeviceMessageScreen("peer", "Phone").Content()
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText(AppStrings.transfer_recent_files).fetchSemanticsNodes().isNotEmpty() }
            val source = hasText("field-notes.pdf") and hasClickAction() and isSelectable()
            onNode(source).assertIsDisplayed().performClick()
            onNodeWithText(AppStrings.transfer_latest).assertIsDisplayed()
            onNode(source).assertIsSelected()
            onNodeWithContentDescription(AppStrings.transfer_search).performClick()
            onNode(hasSetTextAction()).assertIsFocused().performTextInput("field")
            waitUntil(timeoutMillis = 5000) { onAllNodes(source).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("latest").assertIsDisplayed()
            onNode(source).assertIsSelected()
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
            onNodeWithText(AppStrings.transfer_recent_files).assertIsDisplayed()
            onNodeWithText(AppStrings.transfer_latest).performClick()
            onNode(source).assertIsNotSelected()
        }
    }

    @Test
    fun clearingHistoryRequiresSeparateConfirmationAndCancelLeavesMessagesUntouched() = withConversationFixture {
        devices, store, _, navigator ->
        runBlocking {
            store.persistIncoming("peer", prepareDeviceMessage("preserve", newDeviceMessageId(), 10L), 10L, isRead = true)
        }
        runSkikoComposeUiTest(size = Size(360f, 640f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        DeviceMessageScreen("peer", "Phone").Content()
                    }
                }
            }
            onNodeWithText(AppStrings.device_message_delete_conversation).assertDoesNotExist()
            onNodeWithContentDescription(AppStrings.ui_more_options).performClick()
            onNodeWithText(AppStrings.device_message_delete_conversation).performClick()
            onNodeWithText(AppStrings.device_message_delete_confirm_body).assertIsDisplayed()
            onNodeWithText(AppStrings.ui_cancel).performClick()
            onNodeWithText("preserve").assertIsDisplayed()
            assertEquals("preserve", runBlocking { store.page("peer", 1L).single().body })
        }
    }

    @Test
    fun sameNameDevicesKeepSeparateRowsWithoutDisplayingIds() = withConversationFixture { devices, _, _, navigator ->
        devices.socketDevices.add(SocketDevice("peer-a", "Phone", "/", type = DeviceType.Android))
        devices.socketDevices.add(SocketDevice("peer-b", "Phone", "/", type = DeviceType.Android))
        runSkikoComposeUiTest(size = Size(390f, 800f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) { DeviceMessagesScreen().Content() }
                }
            }
            onAllNodesWithText("Phone").assertCountEquals(2)
            onNodeWithText("peer-a").assertDoesNotExist()
            onNodeWithText("peer-b").assertDoesNotExist()
            onAllNodesWithText("Phone")[1].performClick()
            runOnIdle {
                val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
                assertEquals("peer-b", assertIs<DeviceMessageScreen>(AppRoutePayloadStore.resolve(route)).peerDeviceId)
            }
        }
    }

    @Test
    fun listCombinesUnreadAndOfflineThenOpensMatchingHistoryWithoutPuttingSearchInRouteKey() =
        withConversationFixture { devices, store, _, navigator ->
            devices.getKoin().get<FolderSpanDatabase>().deviceQueries.insert("laptop", "Laptop", null, null, DeviceType.JVM)
            runBlocking {
                store.persistIncoming("phone", prepareDeviceMessage("photo report", newDeviceMessageId(), 10), 10, false)
                store.persistIncoming("laptop", prepareDeviceMessage("other", newDeviceMessageId(), 20), 20, true)
                devices.refreshDeviceMessageConversations()
            }
            runSkikoComposeUiTest(size = Size(418f, 564f)) {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator) { DeviceMessagesScreen().Content() }
                    }
                }
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Laptop").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(AppStrings.ui_notification_filter_unread).performClick()
                onNodeWithText("Laptop").assertDoesNotExist()
                onNodeWithText("phone").assertDoesNotExist()
                onNodeWithText(AppStrings.ui_unknown_device).assertIsDisplayed()
                onNode(hasText(AppStrings.device_message_online) and isSelectable()).performClick()
                onNodeWithText(AppStrings.transfer_reset_search).performClick()
                onNodeWithText("Laptop").assertIsDisplayed()
                onNode(hasSetTextAction()).assertDoesNotExist()
                onNodeWithContentDescription(AppStrings.ui_search_filter).performClick()
                onNode(hasSetTextAction()).performTextInput("other")
                onNodeWithText(AppStrings.ui_reset).performClick()
                onNode(hasSetTextAction()).assertTextContains("").performTextInput(" report ")
                onNodeWithText(AppStrings.ui_application).performClick()
                onNode(hasSetTextAction()).assertDoesNotExist()
                val matches = AppStrings.transfer_match_count.format(arg0 = "1")
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText(matches).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Laptop").assertDoesNotExist()
                onNodeWithText(AppStrings.ui_unknown_device).performClick()
                runOnIdle {
                    val screen = assertIs<DeviceMessageScreen>(AppRoutePayloadStore.resolve(assertIs<AppRoute.Payload>(navigator.currentRoute)))
                    assertEquals("report", screen.initialSearch)
                    assertEquals("DeviceMessageScreen:phone", screen.routeKey)
                }
            }
        }

    @Test
    fun historyTypeWorksWithoutKeywordsAndCombinesWithAppliedFiltersAndClear() =
        withConversationFixture { devices, store, _, navigator ->
            runBlocking {
                store.insertAttachment("peer", DeviceMessageDirection.Incoming, DeviceAttachment("batch", "photo", "old.PNG", 12), 10)
                store.insertAttachment("peer", DeviceMessageDirection.Outgoing, DeviceAttachment("batch", "photo", "sent.jpg", 20), 11)
                repeat(51) { i -> store.insertOutgoing("peer", prepareDeviceMessage("note $i", newDeviceMessageId(), 20L + i), 20L + i) }
                devices.refreshDeviceMessageConversations()
            }
            runSkikoComposeUiTest(size = Size(418f, 564f)) {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator) { DeviceMessageScreen("peer", "Phone").Content() }
                    }
                }
                onNodeWithContentDescription(AppStrings.transfer_search).performClick()
                onNodeWithText(AppStrings.ui_file_filter_image).performClick()
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText("old.PNG").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("sent.jpg").assertIsDisplayed()
                onNodeWithContentDescription(AppStrings.transfer_filter_history).performClick()
                onNode(hasText(AppStrings.transfer_received) and isSelectable()).performScrollTo().performClick()
                onNodeWithText(AppStrings.ui_application).assertIsDisplayed().performClick()
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText("old.PNG").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("sent.jpg").assertDoesNotExist()
                onNode(hasSetTextAction() and isEnabled()).performTextInput("absent")
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText(AppStrings.transfer_reset_search).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(AppStrings.transfer_reset_search).performClick()
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText("note 50").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(AppStrings.transfer_clear_filters).assertDoesNotExist()
            }
        }

    @Test
    fun customHistoryRangeAppliesToLocalFilesAndCanBeReset() =
        withConversationFixture { devices, store, _, navigator ->
            val zone = TimeZone.currentSystemDefault()
            val today = Clock.System.now().toLocalDateTime(zone).date
            val start = today.atStartOfDayIn(zone).toEpochMilliseconds()
            runBlocking {
                val file = DeviceAttachment("batch", "now", "today.txt", 12)
                store.insertAttachment("peer", DeviceMessageDirection.Incoming, file, start)
                store.insertAttachment("peer", DeviceMessageDirection.Incoming,
                    file.copy(itemId = "old", name = "yesterday.txt"), start - 1)
                devices.refreshDeviceMessageConversations()
            }
            runSkikoComposeUiTest(size = Size(390f, 800f)) {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator) { DeviceMessageScreen("peer", "Phone").Content() }
                    }
                }
                onNodeWithContentDescription(AppStrings.transfer_search).performClick()
                onNodeWithContentDescription(AppStrings.transfer_filter_history).performClick()
                onNodeWithText(AppStrings.ui_file_filter_custom).performScrollTo().performClick()
                onNode(hasContentDescription(AppStrings.transfer_range_start) and hasText(today.toString())).performScrollTo().performClick()
                onNodeWithText(AppStrings.ui_cancel).performClick()
                onNode(hasContentDescription(AppStrings.transfer_range_end) and hasText("23:59")).performScrollTo().performClick()
                onNodeWithText(AppStrings.ui_confirm).performClick()
                onNodeWithText(AppStrings.ui_application).performClick()
                val todayResult = hasText("today.txt") and isSelectable()
                val yesterdayResult = hasText("yesterday.txt") and isSelectable()
                waitUntil(timeoutMillis = 5000) { onAllNodes(todayResult).fetchSemanticsNodes().isNotEmpty() }
                onNode(yesterdayResult).assertDoesNotExist()
                onNodeWithContentDescription(AppStrings.transfer_filter_history).performClick()
                val startTime = onNode(hasContentDescription(AppStrings.transfer_range_start) and hasText("00:00"))
                startTime.performScrollTo().assertIsDisplayed()
                onNodeWithText(AppStrings.ui_reset).performClick()
                startTime.assertDoesNotExist()
                onNodeWithText(AppStrings.ui_application).performClick()
                waitUntil(timeoutMillis = 5000) { onAllNodes(yesterdayResult).fetchSemanticsNodes().isNotEmpty() }
            }
        }

    @Test
    fun loadedHistoryRefreshesAllPagesAfterArrivalAndKeepsTheSelectedType() =
        withConversationFixture { devices, store, _, navigator ->
            fun append(i: Int) = runBlocking {
                store.persistIncoming("peer", prepareDeviceMessage("memo $i", newDeviceMessageId(), 20L + i), 20L + i, true)
            }
            repeat(51) { append(it) }
            runBlocking { devices.refreshDeviceMessageConversations() }
            runSkikoComposeUiTest(size = Size(418f, 564f)) {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator) {
                            DeviceMessageScreen("peer", "Phone", initialSearch = "memo").Content()
                        }
                    }
                }
                fun awaitCount(value: String) {
                    val label = AppStrings.transfer_record_count.format(arg0 = value)
                    waitUntil(timeoutMillis = 5000) { onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty() }
                }
                onNodeWithText(AppStrings.transfer_text).performClick()
                awaitCount("50+")
                onAllNodes(hasScrollToIndexAction()).onLast().performScrollToIndex(50)
                onNodeWithText(AppStrings.ui_load_more).performClick()
                awaitCount("51")
                append(51)
                runBlocking { devices.refreshDeviceMessageConversations() }
                awaitCount("52")
                onNodeWithText("memo 0").assertIsDisplayed().performClick()
                onNodeWithContentDescription(AppStrings.transfer_search).performClick()
                onNodeWithText(AppStrings.transfer_text).assertIsSelected()
                onNode(hasSetTextAction() and isEnabled()).assertTextContains("memo")
            }
        }

    @Test
    fun firstRunOffersAnAddressAndPendingRequestsUseTheExistingAuthorizationScreen() =
        withConversationFixture { devices, _, _, navigator ->
            runSkikoComposeUiTest(size = Size(414f, 400f)) {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator) {
                            DeviceMessagesScreen().Content()
                        }
                    }
                }
                onNodeWithText(AppStrings.transfer_setup_ip).assertIsDisplayed().performClick()
                onNodeWithText(AppStrings.ui_add_device).assertIsDisplayed()
                onNodeWithText(AppStrings.ui_cancel).performClick()
                runOnIdle {
                    devices.connectionRequest["peer"] = com.folderspan.data.main.device.DeviceConnectType.WAITING to 1L
                }
                onNodeWithText(AppStrings.transfer_setup_review).performClick()
                runOnIdle {
                    val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
                    assertIs<com.folderspan.ui.screen.main.NotificationScreen>(AppRoutePayloadStore.resolve(route))
                }
            }
        }

    @Test
    fun pickingAFileByKeyboardRequiresReviewAndCancelKeepsTheOriginal() =
        withConversationFixture { devices, _, _, navigator ->
            val root = Files.createTempDirectory("conversation-picker").toFile()
            try {
                val file = root.resolve("report.txt").apply { writeText("fixture") }
                SettingsUtils.putFileSelectorLastPath(FileSelectorFeatureKeys.FILE_SHARE_SELECT_FILES, path = root.path)
                val endpoint = DeviceMessageEndpointIdentity("peer", DeviceMessageTransport.Session, "live")
                runSkikoComposeUiTest(size = Size(960f, 720f)) {
                    setContent {
                        MaterialTheme {
                            CompositionLocalProvider(LocalAppNavigator provides navigator) {
                                ConversationComposer(devices, endpoint, endpoint, "Phone", {}, {}, pasteAvailable = false)
                            }
                        }
                    }
                    onNodeWithContentDescription(AppStrings.ui_paste).assertDoesNotExist()
                    onNodeWithContentDescription(AppStrings.ui_send).assertIsNotEnabled()
                    onNodeWithContentDescription(AppStrings.transfer_attachment).requestFocus().performKeyInput { pressKey(Key.Enter) }
                    onNodeWithText(AppStrings.transfer_attachment).assertDoesNotExist()
                    onNodeWithText(AppStrings.ui_select_file).assertIsDisplayed()
                    val entry = fileSelectorEntryTestTag(file.path)
                    waitUntil(timeoutMillis = 5000) { onAllNodesWithTag(entry).fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithTag(entry).requestFocus().performKeyInput { pressKey(Key.Enter) }
                    onNodeWithText(AppStrings.ui_add).assertIsEnabled().requestFocus().performKeyInput { pressKey(Key.Enter) }
                    onNodeWithText(file.name, useUnmergedTree = true).assertIsDisplayed()
                    onNodeWithContentDescription(AppStrings.ui_send).assertIsEnabled()
                    onNodeWithContentDescription(AppStrings.transfer_attachment).performClick()
                    onNodeWithText(AppStrings.ui_cancel).performClick()
                    onNodeWithText(file.name, useUnmergedTree = true).assertIsDisplayed()
                    onNodeWithContentDescription(AppStrings.ui_remove).performClick()
                    onNodeWithContentDescription(AppStrings.ui_send).assertIsNotEnabled()
                    onNodeWithText(file.name, useUnmergedTree = true).assertDoesNotExist()
                }
                assertEquals("fixture", file.readText())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun wideWindowKeepsTheLegacyShareFallbackExplicit() = withConversationFixture { devices, _, _, navigator ->
        runSkikoComposeUiTest(size = Size(1120f, 720f)) {
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        val endpoint = DeviceMessageEndpointIdentity("legacy", DeviceMessageTransport.Session, "legacy")
                        ConversationComposer(devices, endpoint, null, "Phone", {}, {}, pasteAvailable = false)
                    }
                }
            }
            onNodeWithContentDescription(AppStrings.transfer_attachment).performClick()
            onNodeWithText(AppStrings.transfer_attachment_unsupported).assertIsDisplayed()
            onNodeWithText(AppStrings.ui_send).assertDoesNotExist()
            onNodeWithText(AppStrings.ui_share).requestFocus().performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertTrue(navigator.currentRoute.matchesScreen(FileShareScreen)) }
        }
    }
}

internal fun withConversationFixture(
    block: (DeviceState, SqlDelightDeviceMessageStore, TaskState, MutableAppNavigator) -> Unit,
) {
    SettingsUtils.init(createInMemorySettings())
    SettingsUtils.setWelcomeAgreementAccepted(true)
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    FolderSpanDatabase.Schema.create(driver)
    DatabaseReady.markReady()
    val database = createDatabase(driver)
    val navigator = MutableAppNavigator(AppRoute.Home)
    val tasks = TaskState(runtimeStore = object : TaskRuntimePersistenceStore by TempTaskRuntimePersistenceStore() {
        override fun loadTaskSnapshots(): List<Task> = emptyList()
    })
    stopKoin()
    val app = startKoin {
        modules(module {
            single<SqlDriver> { driver }
            single { database }
            single { tasks }
            single { DeviceState() }
            single { MainState() }
            single { NetworkState(database) }
            single { NotificationState() }
            single { FileRecentState() }
            single { FileFilterState(createInMemorySettings()) }
            single { FileState().also { it.mainScope.cancel() } }
        })
    }
    val devices = app.koin.get<DeviceState>()
    try {
        block(devices, SqlDelightDeviceMessageStore(database, driver), tasks, navigator)
    } finally {
        AppRoutePayloadStore.release(navigator.routes)
        runBlocking { devices.stop(); tasks.stop() }
        stopKoin()
        driver.close()
    }
}
