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
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.SocketDevice
import com.folderspan.ui.state.file.PreparedExternalFileBatch
import com.folderspan.ui.state.main.TextShareStatus
import com.folderspan.notification.RequestNotificationFactory
import com.folderspan.ui.screen.main.TextShareNotificationLayout
import com.folderspan.ui.screen.main.NotificationDetailScreen
import com.folderspan.ui.screen.main.finishTextShare
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.main.TextShareAction
import com.folderspan.ui.state.main.TextShareCompletion
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.MutableAppNavigator
import com.folderspan.utils.SettingsUtils
import com.folderspan.test.createInMemorySettings
import kotlinx.coroutines.runBlocking
import kotlin.test.assertIs
import com.folderspan.ui.screen.main.shareDeadlineHint
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TransferTextUiTest {
    @Test
    fun textNotificationShowsFullBodyAndRequiresExplicitApproval() = runComposeUiTest {
        val status = mutableStateOf(TextShareStatus.Waiting)
        val choices = mutableListOf<TextShareAction>()
        val notice = RequestNotificationFactory.buildCustomNotification(
            RequestNotificationFactory.KIND_TEXT_SHARE, "Laptop", "See you…",
        ).notification
        val body = "See you at the library.\nhttps://example.test/"
        setContent {
            MaterialTheme {
                TextShareNotificationLayout(
                    notice, status.value, body, deviceName = "Laptop", onChoice = { choices += it },
                )
            }
        }
        onNode(isDialog()).assertDoesNotExist()
        onNodeWithText(AppStrings.ui_copy).assertDoesNotExist()
        runOnIdle { status.value = TextShareStatus.Ready }
        onNodeWithText(body).assertIsDisplayed()
        assertTrue(choices.isEmpty())
        onNodeWithText(shareDeadlineHint(notice.timestamp)).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_view).performClick()
        onNodeWithText(AppStrings.ui_reject).performClick()
        onNodeWithText(AppStrings.ui_copy).performClick()
        onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
        onNodeWithText(AppStrings.ui_auto_save).performClick()
        onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
        onNodeWithText(AppStrings.ui_always_refuse).performClick()
        assertEquals(listOf(TextShareAction.View, TextShareAction.Reject, TextShareAction.Copy,
            TextShareAction.AutoSave, TextShareAction.AlwaysReject), choices)
        runOnIdle { status.value = TextShareStatus.Expired }
        onNodeWithText(AppStrings.transfer_text_expired).assertIsDisplayed()
        onNodeWithText(body).assertDoesNotExist()
        onNodeWithText(AppStrings.ui_copy).assertDoesNotExist()
        onNodeWithText(AppStrings.ui_reject).assertDoesNotExist()
    }

    @Test
    fun acceptedCopyAndViewCloseOnlyTheirOwnNotification() = runBlocking {
        SettingsUtils.init(createInMemorySettings())
        SettingsUtils.setWelcomeAgreementAccepted(true)
        val navigator = MutableAppNavigator(AppRoute.Home)
        val main = MainState().apply { updateNavigator(navigator) }
        val notice = RequestNotificationFactory.buildCustomNotification(
            RequestNotificationFactory.KIND_TEXT_SHARE, "Laptop", "See you…", requestId = "text-share:one",
        ).notification
        fun result(action: TextShareAction, id: String = "text-share:one") =
            TextShareCompletion(id, "peer", "Laptop", action, if (action == TextShareAction.Copy) "full\nbody" else null)
        navigator.push(NotificationDetailScreen(notice))
        var copied = ""
        val copiedHint = finishTextShare(result(TextShareAction.Copy), main) { copied = it; true }
        assertEquals(AppStrings.ui_copied, copiedHint)
        assertEquals("full\nbody", copied)
        assertEquals(AppRoute.Home, navigator.currentRoute)
        navigator.push(NotificationDetailScreen(notice))
        val failed = finishTextShare(result(TextShareAction.Copy, "other"), main) { false }
        assertEquals(AppStrings.transfer_text_copy_failed, failed)
        assertTrue(navigator.canPop)
        finishTextShare(result(TextShareAction.View), main) { error("View must not copy") }
        val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
        assertEquals("peer", assertIs<DeviceMessageScreen>(AppRoutePayloadStore.resolve(route)).peerDeviceId)
        navigator.pop()
        assertEquals(AppRoute.Home, navigator.currentRoute)
    }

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
                DeviceSendEditor(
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
    fun localServiceFailureKeepsConnectedTargetsAvailableAndNeverShowsDeviceIds() = runComposeUiTest {
        val available = mutableStateOf(true)
        val sent = mutableListOf<String>()
        setContent {
            MaterialTheme {
                DeviceSendEditor(
                    initialText = "share", title = AppStrings.transfer_send_content,
                    connected = setOf("connected-id"), nearby = setOf("nearby-id"),
                    names = mapOf("connected-id" to "Phone"),
                    onDismiss = {}, onSent = {}, oneTimeAvailable = available.value,
                ) { id, _ -> sent.add(id) }
            }
        }
        onNodeWithText(AppStrings.ui_unknown_device).performScrollTo().performClick()
        onNodeWithText("nearby-id").assertDoesNotExist()
        onNodeWithText("connected-id").assertDoesNotExist()
        runOnIdle { available.value = false }
        onNodeWithText(AppStrings.transfer_text_service_unavailable).performScrollTo().assertIsDisplayed()
        onNodeWithText(AppStrings.ui_send).assertIsNotEnabled()
        onNodeWithText(AppStrings.ui_unknown_device).performScrollTo().performClick()
        onNodeWithText(AppStrings.ui_unknown_device).assertIsNotEnabled()
        onNodeWithText("Phone").performScrollTo().performClick()
        onNodeWithText("connected-id").assertDoesNotExist()
        onNodeWithText(AppStrings.ui_send).performClick()
        waitForIdle()
        assertEquals(listOf("connected-id"), sent)
    }

    @Test
    fun batchTextCanMixConnectedAndDiscoveredPeersWithoutResendingSuccesses() = runComposeUiTest {
        val sent = mutableListOf<String>()
        var finished = 0
        setContent {
            MaterialTheme {
                DeviceSendEditor(
                    initialText = "  original  ", title = AppStrings.transfer_send_content,
                    connected = setOf("phone"), nearby = setOf("laptop"), names = emptyMap(),
                    onDismiss = {}, onSent = { finished++ },
                ) { id, body ->
                    assertEquals("  original  ", body)
                    sent.add(id)
                    if (id == "laptop" && sent.count { it == id } == 1) error("declined")
                }
            }
        }
        onNodeWithText(AppStrings.transfer_quick_once).performScrollTo().assertIsDisplayed()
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
    fun quickSendPastesAtCursorAndClearsOnlyTheDraftBeforeSharingBothKindsOfContent() = runComposeUiTest {
        val target = SocketDevice("target", "Laptop", "/", type = DeviceType.JVM)
        val attachment = FileSimpleInfo(
            name = "report.txt", path = "/tmp/report.txt", isDirectory = false, isHidden = false,
            mineType = "text/plain", size = 12L, createdDate = 1L, updatedDate = 1L, protocol = FileProtocol.Local,
        )
        val original = listOf(attachment)
        val sent = mutableListOf<String>()
        var filePaste = false
        setContent {
            MaterialTheme {
                DeviceSendEditor(
                    initialText = "ac", title = AppStrings.transfer_send_content,
                    target = target, initialFiles = original,
                    connected = emptySet(), nearby = setOf(target.id),
                    names = mapOf(target.id to target.name), fileTargets = setOf(target.id),
                    pasteFiles = { PreparedExternalFileBatch(if (filePaste) listOf(attachment) else emptyList()) },
                    pasteText = { "b" }, onDismiss = {}, onSent = { sent.add("done") },
                    shareFiles = { ids, files, _, _ ->
                        assertEquals(setOf(target.id), ids)
                        assertEquals(original, files)
                        sent.add("files")
                        ids
                    },
                ) { id, text -> sent.add("$id-$text") }
            }
        }
        onNodeWithText(target.name).assertIsOn()
        onNodeWithText(AppStrings.transfer_send_to.format(arg0 = target.name)).assertIsDisplayed()
        onNodeWithText(target.id).assertDoesNotExist()
        onNode(hasSetTextAction()).performTextInputSelection(TextRange(1))
        onNodeWithText(AppStrings.ui_paste).performClick()
        onNode(hasSetTextAction()).assertTextContains("abc")
        onNodeWithText(AppStrings.ui_clear).performClick()
        onNode(hasSetTextAction()).assertTextContains("")
        onNodeWithText("report.txt").assertDoesNotExist()
        onNodeWithText(AppStrings.ui_send).assertIsNotEnabled()
        assertEquals(1, original.size)
        filePaste = true
        onNodeWithText(AppStrings.ui_paste).performClick()
        onNodeWithText("report.txt").assertExists()
        onNodeWithText(AppStrings.ui_send).assertIsEnabled()
        onNode(hasSetTextAction()).performTextInput("note")
        onNodeWithText(AppStrings.ui_send).performClick()
        waitForIdle()
        assertEquals(listOf("target-note", "files", "done"), sent)
    }

    @Test
    fun mixedRetryDoesNotRepeatDeliveredTextOrOfferFilesToADecliningPeer() = runComposeUiTest {
        val file = FileSimpleInfo(
            name = "note.txt", path = "/tmp/note.txt", isDirectory = false, isHidden = false,
            mineType = "text/plain", size = 1L, createdDate = 1L, updatedDate = 1L, protocol = FileProtocol.Local,
        )
        val texts = mutableListOf<String>()
        val batches = mutableListOf<Set<String>>()
        var finished = false
        setContent {
            MaterialTheme {
                DeviceSendEditor(
                    initialText = "note", initialFiles = listOf(file), title = AppStrings.transfer_send_content,
                    names = mapOf("a" to "A", "b" to "B"), connected = setOf("a"), nearby = setOf("b"),
                    fileTargets = setOf("a", "b"), onDismiss = {}, onSent = { finished = true },
                    shareFiles = { ids, _, _, _ ->
                        batches.add(ids)
                        if (batches.size == 1) emptySet() else ids
                    },
                ) { id, _ ->
                    texts.add(id)
                    if (id == "b" && texts.count { it == "b" } == 1) error("declined")
                }
            }
        }
        onNodeWithText(AppStrings.ui_select_all).performScrollTo().performClick()
        onNodeWithText(AppStrings.ui_send).performClick()
        waitForIdle()
        assertEquals(listOf(setOf("a")), batches)
        assertTrue(!finished)
        onNodeWithText(AppStrings.ui_send).performClick()
        waitForIdle()
        assertEquals(1, texts.count { it == "a" })
        assertEquals(2, texts.count { it == "b" })
        assertEquals(setOf("a", "b"), batches.last())
        assertTrue(finished)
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
