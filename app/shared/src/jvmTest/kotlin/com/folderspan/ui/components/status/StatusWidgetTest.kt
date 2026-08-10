package com.folderspan.ui.components.status

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class StatusWidgetTest {
    @Test
    fun statusContentIsVisibleAndActionInvokesCallback() = runComposeUiTest {
        var actionCount = 0

        setContent {
            MaterialTheme {
                StatusWidget(
                    title = "无法加载",
                    supportingText = "请稍后重试",
                    actionLabel = "重试",
                    onAction = { actionCount++ },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                    )
                }
            }
        }

        onNodeWithText("无法加载").assertIsDisplayed()
        onNodeWithText("请稍后重试").assertIsDisplayed()
        onNodeWithText("重试").performClick()

        assertEquals(1, actionCount)
    }
}
