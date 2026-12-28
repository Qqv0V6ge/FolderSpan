package com.folderspan.ui.screen.device

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import com.folderspan.clipboard.DesktopClipboardBinding
import com.folderspan.clipboard.desktopClipboard
import com.folderspan.service.message.*
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.state.file.externalFileStagingRootPath
import kotlinx.coroutines.runBlocking
import strings.AppStrings
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class ConversationDesktopClipboardTest {
    @Test
    fun attachmentNameRightClickOpensOneMenuAndLeavesTheActionRowClickable() =
        withConversationFixture { devices, store, _, navigator ->
            val item = DeviceAttachment(
                "batch", "file", "notes.txt", 64L, DeviceAttachmentStatus.Saved, localPath = "notes.txt",
            )
            val message = runBlocking { store.insertAttachment("peer", DeviceMessageDirection.Outgoing, item, 100L) }
            var forwarded = false
            runSkikoComposeUiTest(size = Size(320f, 480f)) {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator) {
                            ConversationAttachmentCard(devices, message, item, onForward = { forwarded = true }, onFeedback = {})
                        }
                    }
                }
                onNodeWithText(AppStrings.ui_open).assertIsDisplayed()
                onNodeWithText(AppStrings.transfer_text_forward).performTouchInput { click() }
                runOnIdle { assertTrue(forwarded) }
                onNodeWithText(item.name).performMouseInput { click(button = MouseButton.Secondary) }
                onAllNodes(isPopup()).assertCountEquals(1)
                onNodeWithText(AppStrings.transfer_attachment_copy_name).assertIsDisplayed().assertHasClickAction()
            }
        }

    @Test
    fun removingAPastedScreenshotReleasesOnlyItsTemporaryFileAndCopyUsesTheFilename() =
        withConversationFixture { devices, store, _, navigator ->
            val image = object : Transferable {
                override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
                override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
                override fun getTransferData(flavor: DataFlavor) = BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
            }
            val clipboard = object : Clipboard {
                var entry: ClipEntry? = ClipEntry(image)
                override suspend fun getClipEntry() = entry
                override suspend fun setClipEntry(clipEntry: ClipEntry?) { entry = clipEntry }
            }
            val item = DeviceAttachment("batch", "photo", "photo.png", 1024L, DeviceAttachmentStatus.Saving,
                bytesTransferred = 512L)
            val message = runBlocking { store.insertAttachment("peer", DeviceMessageDirection.Incoming, item, 100L) }
            val endpoint = DeviceMessageEndpointIdentity("peer", DeviceMessageTransport.Session, "connection")
            val editing = mutableStateOf(true)
            var feedback = ""
            runSkikoComposeUiTest(size = Size(960f, 720f)) {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator, LocalClipboard provides clipboard) {
                            DesktopClipboardBinding()
                            if (editing.value) {
                                ConversationComposer(devices, endpoint, endpoint, "Phone", {}, {}, pasteAvailable = true)
                            } else {
                                ConversationAttachmentCard(devices, message, item, onForward = {}, onFeedback = { feedback = it })
                            }
                        }
                    }
                }
                runOnIdle { assertSame(clipboard, desktopClipboard) }
                onNodeWithContentDescription(AppStrings.ui_send).assertIsNotEnabled()
                onNodeWithContentDescription(AppStrings.ui_paste).performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithContentDescription(AppStrings.ui_remove).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithContentDescription(AppStrings.ui_send).assertIsEnabled()
                val remove = onNodeWithContentDescription(AppStrings.ui_remove)
                val initialBounds = remove.fetchSemanticsNode().boundsInRoot
                val root = File(externalFileStagingRootPath(""))
                val name = onNodeWithText("clipboard-image-", substring = true, useUnmergedTree = true)
                    .fetchSemanticsNode().config[SemanticsProperties.Text].single().text
                val staged = root.listFiles().orEmpty().map { it.resolve(name) }.single { it.isFile }
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithContentDescription(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(initialBounds, remove.fetchSemanticsNode().boundsInRoot)
                remove.performClick()
                onNodeWithContentDescription(AppStrings.ui_send).assertIsNotEnabled()
                assertFalse(staged.exists())
                runOnIdle { editing.value = false }
                onNodeWithText(AppStrings.device_message_unconfirmed, substring = true).assertIsDisplayed()
                onNodeWithContentDescription(AppStrings.transfer_attachment_copy_name).assertDoesNotExist()
                onNodeWithText(AppStrings.transfer_attachment_copy_name).assertDoesNotExist()
                onNodeWithContentDescription(AppStrings.ui_more_actions).assertIsDisplayed().performTouchInput { click() }
                onNodeWithText(AppStrings.transfer_attachment_copy_name).assertIsDisplayed().performClick()
                waitForIdle()
                onNodeWithText(AppStrings.transfer_attachment_copy_name).assertDoesNotExist()
                assertEquals(AppStrings.ui_copied, feedback)
                assertEquals(item.name, clipboard.entry?.asAwtTransferable?.getTransferData(DataFlavor.stringFlavor))
            }
        }
}
