package com.folderspan.ui.components.notification

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.pro.domain.model.AccountNotification
import com.folderspan.pro.domain.model.UserNotificationStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class AccountNotificationBannerTest {
    @Test
    fun bannerKeepsTitleLiteralAndShowsOnlyThePlainTextBodyPreview() = runComposeUiTest {
        var openCount = 0
        var dismissCount = 0
        setContent {
            MaterialTheme {
                AccountNotificationBanner(
                    notification = notification(
                        title = "[Literal title](https://example.test/title)",
                        content = "Open [Docs](https://example.test/docs) and [Settings](route:settings).",
                    ),
                    onOpen = { openCount += 1 },
                    onDismiss = { dismissCount += 1 },
                )
            }
        }

        onNodeWithText("[Literal title](https://example.test/title)").assertIsDisplayed()
        onNodeWithText("Open Docs and Settings.").assertIsDisplayed()
        onNodeWithText("https://example.test/docs", substring = true).assertDoesNotExist()

        onNode(
            hasClickAction() and hasAnyDescendant(hasText("Open Docs and Settings.")),
            useUnmergedTree = true,
        ).performClick()
        onNodeWithContentDescription(AppStrings.ui_notification_dismiss).performClick()

        assertEquals(1, openCount)
        assertEquals(1, dismissCount)
    }

    private fun notification(title: String, content: String) = AccountNotification(
        id = "notice-1",
        userUuid = "user-1",
        title = title,
        content = content,
        locale = null,
        type = "general",
        status = UserNotificationStatus.Unread,
        actions = emptyList(),
        readAtEpochMillis = null,
        createdAtEpochMillis = 0L,
    )
}
