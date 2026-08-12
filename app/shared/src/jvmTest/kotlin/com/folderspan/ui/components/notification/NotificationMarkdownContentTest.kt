package com.folderspan.ui.components.notification

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.pro.domain.model.NotificationAction
import com.folderspan.pro.domain.model.NotificationActionKind
import com.folderspan.pro.domain.model.NotificationActionStyle
import com.folderspan.ui.screen.main.AccountNotificationActionRow
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NotificationMarkdownContentTest {
    @Test
    fun supportedLinksExposeLinkRolesAndUnsupportedTargetsRemainPlainLabels() = runComposeUiTest {
        val activated = mutableListOf<String>()
        setContent {
            MaterialTheme {
                NotificationMarkdownContent(
                    content = "Open [Docs](https://example.test), " +
                        "[Email](mailto:support@example.test), and [Settings](route:settings).",
                    onAction = { action -> activated += action.label },
                )
            }
        }

        val links = onAllNodes(isLink(), useUnmergedTree = true)
        links.assertCountEquals(2)
        links[0].assertIsDisplayed().performClick()
        links[1].assertIsDisplayed().performClick()
        onNodeWithText("Open Docs, Email, and Settings.", useUnmergedTree = true).assertIsDisplayed()

        assertEquals(listOf("Docs", "Settings"), activated)
    }

    @Test
    fun keyboardActivationDispatchesOnlyTheFocusedLink() = runComposeUiTest {
        val activated = mutableListOf<String>()
        setContent {
            MaterialTheme {
                NotificationMarkdownContent(
                    content = "[First](https://example.test/first) [Second](route:settings)",
                    onAction = { action -> activated += action.label },
                )
            }
        }

        onAllNodes(isLink(), useUnmergedTree = true)[1]
            .requestFocus()
            .performKeyInput { pressKey(Key.Enter) }

        assertEquals(listOf("Second"), activated)
    }

    @Test
    fun inlineLinksAndStructuredActionsDispatchTheirOwnTargets() = runComposeUiTest {
        val activated = mutableListOf<String>()
        val buttonAction = NotificationAction(
            label = "Action button",
            style = NotificationActionStyle.Primary,
            kind = NotificationActionKind.Url,
            url = "https://example.test/button",
        )
        setContent {
            MaterialTheme {
                Column {
                    NotificationMarkdownContent(
                        content = "[Inline link](https://example.test/inline)",
                        onAction = { action -> activated += action.label },
                    )
                    AccountNotificationActionRow(
                        actions = listOf(buttonAction),
                        onAction = { action -> activated += action.label },
                    )
                }
            }
        }

        onAllNodes(isLink(), useUnmergedTree = true)[0].performClick()
        onNodeWithText("Action button").performClick()

        assertEquals(listOf("Inline link", "Action button"), activated)
    }

    private fun isLink(): SemanticsMatcher =
        SemanticsMatcher.keyIsDefined(SemanticsProperties.LinkTestMarker)
}
