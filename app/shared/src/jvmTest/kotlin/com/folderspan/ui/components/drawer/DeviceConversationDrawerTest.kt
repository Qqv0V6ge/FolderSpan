package com.folderspan.ui.components.drawer

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.ui.state.file.FileDropSessionRegistry
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DeviceConversationDrawerTest {
    @Test
    fun addDeviceRejectsInvalidPortsAndOctetsAndKeepsIpv6Brackets() {
        assertEquals("192.168.1.11" to 12040, parseDeviceAddress(" 192.168.1.11 ", 12040))
        assertEquals("[2001:db8::1]" to 1234, parseDeviceAddress("[2001:db8::1]:1234", 12040))
        for (invalid in listOf("192.168.1.256", "10.0.0.2:0", "10.0.0.2:65536", "10.0.0.2:")) {
            assertEquals(null, parseDeviceAddress(invalid, 12040))
        }
    }

    @Test
    fun connectedRowOpensItsConversationAndHeaderOpensTheAssistant() = runComposeUiTest {
        val peer = SocketDevice(
            id = "peer",
            name = "Laptop",
            pathSeparator = "/",
            type = DeviceType.JVM,
            connectType = ConnectType.Connect,
        )
        val actions = mutableListOf<String>()
        val state = mutableStateOf(
            AppDrawerDeviceUiState(
                currentDesk = Local(),
                isExpanded = true,
                socketDeviceCount = 1,
                devicesByTransport = mapOf(peer.transportType to listOf(peer)),
                pendingSocketDevice = null,
                onAddDevice = {},
                onManageDevices = {},
                onToggleExpanded = {},
                onDeviceClick = { actions.add("files-" + it.id) },
                onCancelConnection = { actions.add("disconnect-" + it.id) },
                onOpenMessages = { actions.add("assistant") },
                onQuickSend = { actions.add("send-" + it.id) },
                onOpenConversation = { actions.add("chat-" + it.peerDeviceId + "-" + it.deviceName) },
                onDismissNewDeviceDialog = {},
                onConnectNewDevice = { _, _ -> },
            ),
        )
        setContent {
            MaterialTheme {
                LazyColumn(Modifier.width(360.dp)) { appDrawerDevice(state.value) }
            }
        }
        val send = onNodeWithContentDescription(AppStrings.device_messages).assertIsDisplayed()
        val close = onNodeWithContentDescription(AppStrings.ui_cancel_connection).assertIsDisplayed()
        val sendCenter = send.fetchSemanticsNode().boundsInRoot.center
        val closeCenter = close.fetchSemanticsNode().boundsInRoot.center
        assertTrue(sendCenter.x < closeCenter.x && sendCenter.y == closeCenter.y)
        val nameCenter = onNodeWithText("Laptop", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        runOnIdle {
            try {
                FileDropSessionRegistry.moveExternal(nameCenter.x, nameCenter.y)
                assertEquals(peer.id, FileDropSessionRegistry.captureEndpoint()?.id)
                FileDropSessionRegistry.move(sendCenter.x, sendCenter.y)
                assertEquals(null, FileDropSessionRegistry.captureEndpoint())
                FileDropSessionRegistry.move(closeCenter.x, closeCenter.y)
                assertEquals(null, FileDropSessionRegistry.captureEndpoint())
            } finally {
                FileDropSessionRegistry.end()
            }
        }
        val buttons = listOf(
            AppStrings.ui_add_device, AppStrings.ui_device_management, AppStrings.transfer_assistant,
            AppStrings.download_manager_collapse_group.format(arg0 = AppStrings.notification_category_device),
        ).map { onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.center }
        assertTrue(buttons.zipWithNext().all { (left, right) -> left.x < right.x && left.y == right.y })
        onNodeWithText(AppStrings.device_message_history).assertDoesNotExist()
        send.performClick()
        assertEquals(listOf("chat-peer-Laptop"), actions)
        onNodeWithText("Laptop").performClick()
        close.performClick()
        assertEquals(listOf("chat-peer-Laptop", "files-peer", "disconnect-peer"), actions)
        runOnIdle {
            state.value = state.value.copy(devicesByTransport = mapOf(peer.transportType to listOf(peer.copy(connectType = ConnectType.New))))
        }
        onNodeWithText(AppStrings.ui_new_not_connected).assertIsDisplayed()
        onNodeWithContentDescription(AppStrings.transfer_send_content).assertIsDisplayed().performClick()
        assertEquals("send-peer", actions.last())
        onNodeWithContentDescription(AppStrings.ui_cancel_connection).assertDoesNotExist()
        onNodeWithContentDescription(AppStrings.device_messages).assertDoesNotExist()
        runOnIdle {
            val offline = peer.copy(connectType = ConnectType.UnConnect, transportType = DeviceTransportType.entries.last())
            state.value = state.value.copy(devicesByTransport = mapOf(offline.transportType to listOf(offline)))
        }
        val badge = onNodeWithText(AppStrings.ui_not_connected, useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = onNodeWithText("Laptop", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val quickSend = onNodeWithContentDescription(AppStrings.transfer_send_content)
        assertTrue(name.bottom <= badge.top && badge.left in name.left..name.right)
        assertTrue(badge.right <= quickSend.fetchSemanticsNode().boundsInRoot.left)
        quickSend.requestFocus().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
        assertEquals(2, actions.count { it == "send-peer" })
        onNodeWithContentDescription(AppStrings.device_messages).assertDoesNotExist()
        onNodeWithText(AppStrings.ui_device_arg0.format(arg0 = "1")).assertIsDisplayed()
        runOnIdle { state.value = state.value.copy(isExpanded = false) }
        onNodeWithContentDescription(AppStrings.transfer_assistant).performClick()
        assertEquals("assistant", actions.last())
    }
}
