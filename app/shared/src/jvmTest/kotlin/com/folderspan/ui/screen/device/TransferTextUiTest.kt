package com.folderspan.ui.screen.device

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TransferTextUiTest {
    @Test
    fun externalTextRequiresAChoiceBeforeHandlingLinksPathsAndMultilineText() = runComposeUiTest {
        val input = mutableStateOf("https://example.test/a?q=1")
        var sends = 0
        var cancels = 0
        setContent {
            MaterialTheme {
                ExternalTextChoiceDialog(
                    text = input.value,
                    onSend = { sends++ },
                    onOpen = { error("unexpected path or URL inspection") },
                    onDownload = { error("unexpected download") },
                    onCancel = { cancels++ },
                )
            }
        }
        onNodeWithText(AppStrings.transfer_text_download_link).assertExists()
        onNodeWithText(AppStrings.transfer_text_send_original).performClick()
        for (text in listOf("/tmp/a.txt", "first\nsecond")) {
            runOnIdle { input.value = text }
            onNodeWithText(AppStrings.transfer_text_download_link).assertDoesNotExist()
            onNodeWithText(AppStrings.ui_cancel).performClick()
        }
        assertEquals(1, sends)
        assertEquals(2, cancels)
    }

    @Test
    fun disconnectedRecipientDoesNotLoseTheDraftOrSilentlySwitchDevices() = runComposeUiTest {
        val a = "a"
        val b = "b"
        val endpoints = mutableStateOf(setOf(a, b))
        val sent = mutableListOf<Pair<String, String>>()
        val draft = "  line 1\nline 2  "
        setContent {
            MaterialTheme {
                TransferTextEditor(
                    initialText = draft,
                    title = AppStrings.transfer_text_forward,
                    connected = endpoints.value,
                    nearby = emptySet(),
                    names = mapOf("a" to "Phone", "b" to "Laptop"),
                    onDismiss = {},
                    onSent = {},
                    send = { target, body ->
                        sent.add(target to body)
                    },
                )
            }
        }
        onNodeWithText(AppStrings.ui_send).assertIsNotEnabled()
        onNodeWithText("Phone").performScrollTo().performClick()
        onNodeWithText(AppStrings.ui_send).assertIsEnabled()
        runOnIdle { endpoints.value = setOf(b) }
        onNodeWithText(AppStrings.transfer_text_target_lost).assertExists()
        onNodeWithText(AppStrings.ui_send).assertIsNotEnabled()
        onNode(hasSetTextAction()).assertTextContains(draft)
        runOnIdle { endpoints.value = setOf(a, b) }
        onNodeWithText(AppStrings.ui_send).assertIsEnabled()
        assertTrue(sent.isEmpty())
        onNodeWithText("Phone").performScrollTo().performClick()
        onNodeWithText("Laptop").performScrollTo().performClick()
        onNodeWithText(AppStrings.ui_send).performClick()
        waitForIdle()
        assertEquals(listOf(b to draft), sent)
    }

    @Test
    fun batchTextCanMixConnectedAndDiscoveredPeersWithoutResendingSuccesses() = runComposeUiTest {
        val sent = mutableListOf<String>()
        var finished = 0
        setContent {
            MaterialTheme {
                TransferTextEditor(
                    initialText = "  original  ", title = AppStrings.transfer_text_send,
                    connected = setOf("phone"), nearby = setOf("laptop"), names = emptyMap(),
                    onDismiss = {}, onSent = { finished++ },
                ) { id, body ->
                    assertEquals("  original  ", body)
                    sent.add(id)
                    if (id == "laptop" && sent.count { it == id } == 1) error("declined")
                }
            }
        }
        onNodeWithText(AppStrings.transfer_text_once).performScrollTo().assertIsDisplayed()
        onNodeWithText(AppStrings.ui_select_all).performScrollTo().performClick()
        onNodeWithText(AppStrings.ui_send).performClick()
        onNodeWithText(AppStrings.device_message_delivered).assertExists()
        onNodeWithText(AppStrings.transfer_text_declined).assertExists()
        assertEquals(0, finished)
        onNodeWithText(AppStrings.ui_send).performClick()
        waitForIdle()
        assertEquals(1, finished)
        assertEquals(1, sent.count { it == "phone" })
        assertEquals(2, sent.count { it == "laptop" })
    }

    @Test
    fun rightClickOpensOnlyTheMessageMenuAndCanForward() = runComposeUiTest {
        var forwarded = false
        val body = "Select part or copy all"
        setContent {
            MaterialTheme { TransferTextActions(body, onForward = { forwarded = true }, onFeedback = {}) }
        }
        val message = onNodeWithText(body)
        assertEquals(AppStrings.ui_more_actions, message.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        onNodeWithContentDescription(AppStrings.ui_copy).assertDoesNotExist()
        onNodeWithText(AppStrings.device_message_copy).assertDoesNotExist()
        message.performMouseInput { click(button = MouseButton.Secondary) }
        onAllNodes(isPopup()).assertCountEquals(1)
        onNodeWithText(AppStrings.device_message_copy).assertIsDisplayed()
        onNodeWithText(AppStrings.transfer_text_forward).performClick()
        waitForIdle()
        assertTrue(forwarded)
    }

    @Test
    fun aShortMultilineMessageCanExpandEvenBelowTheCharacterLimit() = runComposeUiTest {
        val body = (1..10).joinToString("\n")
        setContent {
            MaterialTheme { TransferTextActions(body, onForward = {}, onFeedback = {}) }
        }
        onNodeWithText(AppStrings.device_message_show_more).assertIsDisplayed().performClick()
        onNodeWithText(AppStrings.device_message_show_less).assertIsDisplayed().performClick()
        onNodeWithText(AppStrings.device_message_show_more).assertIsDisplayed()
    }

    @Test
    fun pasteKeepsTheDraftOutsideTheSelectionAndMovesTheCursor() {
        val text = TextFieldValue("前旧字后", TextRange(3, 1))
        val pasted = text.pasteAtSelection("🙂\n")
        assertEquals("前🙂\n后", pasted.text)
        assertEquals(TextRange(4), pasted.selection)
        assertEquals("前🙂\n链接后", pasted.pasteAtSelection("链接").text)
    }

    @Test
    fun keyboardSendHonoursConnectivityAndPreservesNewlinesAndDraft() = runComposeUiTest {
        val text = mutableStateOf(TextFieldValue())
        val online = mutableStateOf(true)
        val busy = mutableStateOf(false)
        val sent = mutableListOf<String>()
        setContent {
            MaterialTheme {
                DeviceMessageComposer(
                    value = text.value, onValueChange = { text.value = it }, online = online.value,
                    sending = busy.value, onAttach = {}, onSend = { sent.add(text.value.text) },
                    modifier = Modifier.testTag("composer"),
                )
            }
        }
        val input = onNode(hasSetTextAction())
        val composer = onNodeWithTag("composer")
        val emptyHeight = composer.fetchSemanticsNode().size.height
        input.performTextInput("A")
        assertEquals(emptyHeight, composer.fetchSemanticsNode().size.height)
        input.performKeyInput { pressKey(Key.Enter) }
        input.performTextInput("B")
        waitForIdle()
        assertEquals("A\nB", text.value.text)
        assertTrue(sent.isEmpty())
        val draftHeight = composer.fetchSemanticsNode().size.height
        input.performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.Enter); keyUp(Key.CtrlLeft) }
        runOnIdle { busy.value = true }
        onNode(hasSetTextAction()).assertIsFocused().performTextInput("C")
        assertEquals(draftHeight, composer.fetchSemanticsNode().size.height)
        onNode(isFocused()).performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.Enter); keyUp(Key.CtrlLeft) }
        runOnIdle { busy.value = false; online.value = false }
        composer.assertDoesNotExist()
        onNode(hasSetTextAction()).assertDoesNotExist()
        onNodeWithContentDescription(AppStrings.ui_send).assertDoesNotExist()
        assertEquals(listOf("A\nB"), sent)
        runOnIdle { online.value = true }
        onNodeWithText("A\nBC").assertIsDisplayed()
        onNode(hasSetTextAction()).requestFocus().performKeyInput { keyDown(Key.MetaLeft); pressKey(Key.Enter); keyUp(Key.MetaLeft) }
        waitForIdle()
        assertEquals(listOf("A\nB", "A\nBC"), sent)
    }

    @Test
    fun oversizedUtf8DraftShowsAnErrorAndBlocksSendingEvenWithAttachments() = runComposeUiTest {
        val draft = TextFieldValue("é".repeat(DEVICE_MESSAGE_MAX_BODY_BYTES / 2) + "x")
        setContent {
            MaterialTheme {
                DeviceMessageComposer(
                    value = draft, onValueChange = {}, online = true, sending = false,
                    onAttach = {}, onSend = { error("oversized draft sent") }, hasAttachments = true,
                )
            }
        }
        onNodeWithText(AppStrings.device_message_body_too_large).assertIsDisplayed()
        onNodeWithContentDescription(AppStrings.ui_send).assertIsNotEnabled()
    }

    @Test
    fun copyReceivesTheEntireCollapsedMessageAndReportsPermissionFailure() = runComposeUiTest {
        val body = "long text\n".repeat(200)
        var copied = ""
        var feedback = ""
        setContent {
            MaterialTheme {
                TransferTextActions(body, onForward = {}, onFeedback = { feedback = it }) {
                    copied = it
                    throw SecurityException("permission denied")
                }
            }
        }
        onNodeWithText(body).performTouchInput { click() }
        onNodeWithText(AppStrings.device_message_copy).assertIsDisplayed().performClick()
        waitForIdle()
        onNodeWithText(AppStrings.device_message_copy).assertDoesNotExist()
        assertEquals(body, copied)
        assertEquals(AppStrings.ui_copy_failed, feedback)
    }

    @Test
    fun openingAMalformedHttpLinkReportsFailureAndKeepsForwardingAvailable() = runComposeUiTest {
        val body = mutableStateOf("file:///tmp/a")
        var forwarded = false
        var feedback = ""
        setContent {
            MaterialTheme {
                TransferTextActions(
                    body.value,
                    onForward = { forwarded = true },
                    onFeedback = { feedback = it },
                    openLink = { java.net.URI.create(it) },
                )
            }
        }
        onNodeWithContentDescription(AppStrings.transfer_text_open_link).assertDoesNotExist()
        runOnIdle { body.value = "https://example.test/%" }
        onNodeWithContentDescription(AppStrings.ui_copy).assertDoesNotExist()
        onNodeWithText(AppStrings.device_message_copy).assertDoesNotExist()
        onNodeWithContentDescription(AppStrings.transfer_text_open_link).assertIsDisplayed().performClick()
        assertEquals(AppStrings.ui_operation_failed, feedback)
        onNodeWithText(body.value).performClick()
        onNodeWithText(AppStrings.device_message_copy).assertIsDisplayed()
        onNodeWithText(AppStrings.transfer_text_forward).assertIsDisplayed().performClick()
        assertTrue(forwarded)
    }
}
