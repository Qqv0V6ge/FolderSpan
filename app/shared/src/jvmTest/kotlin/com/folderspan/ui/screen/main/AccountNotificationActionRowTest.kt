package com.folderspan.ui.screen.main

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.pro.domain.model.NotificationAction
import com.folderspan.pro.domain.model.NotificationActionKind
import com.folderspan.pro.domain.model.NotificationActionStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class AccountNotificationActionRowTest {
    @Test
    fun rendersThreeServerLabelsAndKeepsUnsupportedActionDisabled() = runComposeUiTest {
        var clickedLabel: String? = null
        val actions = listOf(
            urlAction(" 查看 ", NotificationActionStyle.Primary, "https://example.test/primary"),
            urlAction("Unsupported", NotificationActionStyle.Secondary, "folderspan://settings"),
            urlAction("Third", NotificationActionStyle.Secondary, "http://example.test/third"),
            urlAction("Hidden", NotificationActionStyle.Secondary, "https://example.test/hidden"),
        )

        setContent {
            MaterialTheme {
                AccountNotificationActionRow(
                    actions = actions,
                    onAction = { action -> clickedLabel = action.label },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        onNodeWithText(" 查看 ").assertIsDisplayed().assertIsEnabled().performClick()
        onNodeWithText("Unsupported").assertIsDisplayed().assertIsNotEnabled()
        onNodeWithText(AppStrings.ui_notification_destination_unsupported).assertIsDisplayed()
        onNodeWithText("Third").assertIsDisplayed()
        onNodeWithText("Hidden").assertDoesNotExist()
        assertEquals(" 查看 ", clickedLabel)
    }

    private fun urlAction(
        label: String,
        style: NotificationActionStyle,
        url: String,
    ) = NotificationAction(
        label = label,
        style = style,
        kind = NotificationActionKind.Url,
        url = url,
    )
}
