package com.folderspan.ui.screen.file.share

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import com.folderspan.ui.screen.device.DeviceSendEditor
import com.folderspan.ui.theme.FolderSpanTheme
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.state.file.FileShareStatus
import strings.AppStrings
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DeviceShareSelectionTest : ChineseLocalizationTest() {
    @Test
    fun disconnectedDeviceShowsBadgeBelowNameAndKeepsQuickSend() = runComposeUiTest {
        val peer = device().copy(connectType = ConnectType.UnConnect)
        setContent {
            MaterialTheme {
                ShareToDeviceListItem(peer, sendStatus = null, sendMessage = null, onCancel = {}, onClick = {})
            }
        }
        val badge = onNodeWithText(AppStrings.ui_not_connected, useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = onNodeWithText(peer.name, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(name.bottom <= badge.top && badge.left in name.left..name.right)
        onNodeWithContentDescription(AppStrings.transfer_send_content).assertIsDisplayed()
    }

    @Test
    fun deviceRowSeparatesQuickSendFromFileSharingAndCancel() = runComposeUiTest {
        val actions = mutableListOf<String>()
        setContent {
            MaterialTheme {
                ShareToDeviceListItem(
                    device = device(), sendStatus = FileShareStatus.WAITING, sendMessage = null,
                    onCancel = { actions.add("cancel") }, onClick = { actions.add("row") },
                    onCompose = { actions.add("compose") }, modifier = Modifier.testTag("device"),
                )
            }
        }
        onNodeWithContentDescription(AppStrings.transfer_send_content).performClick()
        onNodeWithContentDescription(AppStrings.ui_cancel).performClick()
        onNodeWithTag("device").requestFocus().performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals(listOf("compose", "cancel", "row"), actions) }
    }

    @Test
    fun bottomSheetKeepsActionsVisibleWhileDevicesScrollAcrossWindowSizes() {
        val evidence = File("build/reports/device-share-ui").apply { mkdirs() }
        val devices = listOf("客厅电脑", "手机", "工作电脑", "平板", "笔记本").mapIndexed { index, name ->
            SocketDevice("device-$index", name, "/", type = DeviceType.JVM)
        }
        for (size in listOf(
            Size(360f, 800f), Size(720f, 900f), Size(1024f, 768f),
            Size(1366f, 900f), Size(1600f, 900f), Size(640f, 300f),
        )) runSkikoComposeUiTest(size = size) {
            val sent = mutableListOf<String>()
            var exited = false
            setContent {
                FolderSpanTheme(darkTheme = true, dynamicColor = false) {
                    Surface(Modifier.fillMaxSize()) {
                        DeviceSendEditor(
                            initialText = "FolderSpan", title = AppStrings.transfer_send_content,
                            connected = devices.take(2).map { it.id }.toSet(),
                            nearby = devices.drop(2).map { it.id }.toSet(),
                            names = devices.associate { it.id to it.name }, types = devices.associate { it.id to it.type },
                            onDismiss = { exited = true }, onSent = {},
                        ) { id, _ -> sent += id }
                    }
                }
            }
            onNodeWithText(AppStrings.transfer_send_content).assertIsDisplayed()
            onNodeWithText(AppStrings.ui_send).assertIsNotEnabled()
            val list = onAllNodes(hasScrollToIndexAction()).onLast()
            list.performScrollToNode(hasText(devices.first().name))
            onNodeWithText(devices.first().name).performClick().assertIsOn()
            onNodeWithText(devices.first().name).requestFocus().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText(devices.first().name).assertIsOff()
            list.performScrollToNode(hasText(AppStrings.ui_select_all))
            onNodeWithText(AppStrings.ui_select_all).performClick()
            onNodeWithText(AppStrings.ui_deselect_all).assertIsDisplayed()
            list.performScrollToNode(hasText(devices.last().name))
            onNodeWithText(devices.last().name).assertIsDisplayed()
            val send = onNodeWithText(AppStrings.ui_send).assertIsDisplayed()
            val bounds = send.fetchSemanticsNode().boundsInRoot
            val root = onAllNodes(isRoot()).onLast().fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.left >= root.left && bounds.right <= root.right)
            assertTrue(bounds.top >= root.top && bounds.bottom <= root.bottom)
            ImageIO.write(
                onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png",
                File(evidence, "bottom-sheet-${size.width.toInt()}x${size.height.toInt()}.png"),
            )
            send.performClick()
            onNodeWithContentDescription(AppStrings.ui_exit_device_selection).performClick()
            runOnIdle {
                assertEquals(devices.map { it.id }.toSet(), sent.toSet())
                assertTrue(exited)
            }
        }
    }

    private fun device() = SocketDevice("test", "FolderSpan", "/", type = DeviceType.JVM)
}
