package com.folderspan.pro.presentation.screen.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.ui.components.pagestate.PageStateTestTags
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class UserProfileStateWidgetTest {
    @Test
    fun loadingStateShowsCoreWidgetCopy() = runComposeUiTest {
        setContent {
            MaterialTheme {
                UserProfileLoadingState(
                    title = "正在读取资料",
                )
            }
        }

        onNodeWithText("正在读取资料").assertIsDisplayed()
    }

    @Test
    fun fallbackStateShowsCoreErrorWidgetAndSecondaryAction() = runComposeUiTest {
        var primaryCount = 0
        var secondaryCount = 0

        setContent {
            MaterialTheme {
                UserProfileFallbackState(
                    title = "暂时无法读取",
                    description = "请稍后重试。",
                    primaryLabel = "重新加载",
                    onPrimary = { primaryCount++ },
                    secondaryLabel = "退出登录",
                    onSecondary = { secondaryCount++ },
                )
            }
        }

        onNodeWithText("暂时无法读取").assertIsDisplayed()
        onNodeWithText("请稍后重试。").assertIsDisplayed()
        onNodeWithText("重新加载").performClick()
        onNodeWithText("退出登录").performClick()

        assertEquals(1, primaryCount)
        assertEquals(1, secondaryCount)
    }

    @Test
    fun editorLoadingUsesPageStateLayoutAndLoadingBase() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Box(Modifier.size(400.dp)) {
                    EditorPageContent(
                        maxContentWidth = 400.dp,
                        isLoading = true,
                        hasContent = false,
                        loadingTitle = "正在加载资料",
                        fallbackTitle = "暂时无法读取",
                        fallbackDescription = "请稍后重试。",
                        onRetry = {},
                        onLogout = {},
                    ) {
                        Text("secret-content")
                    }
                }
            }
        }

        onNodeWithTag(PageStateTestTags.Loading).assertIsDisplayed()
        onNodeWithText("正在加载资料").assertIsDisplayed()
        onNodeWithText("secret-content").assertDoesNotExist()
    }

    @Test
    fun editorErrorUsesPageStateLayoutAndErrorBase() = runComposeUiTest {
        var retryCount = 0
        setContent {
            MaterialTheme {
                Box(Modifier.size(400.dp)) {
                    EditorPageContent(
                        maxContentWidth = 400.dp,
                        isLoading = false,
                        hasContent = false,
                        loadingTitle = "正在加载资料",
                        fallbackTitle = "暂时无法读取",
                        fallbackDescription = "请稍后重试。",
                        onRetry = { retryCount++ },
                        onLogout = {},
                    ) {
                        Text("secret-content")
                    }
                }
            }
        }

        onNodeWithTag(PageStateTestTags.Error).assertIsDisplayed()
        onNodeWithText("暂时无法读取").assertIsDisplayed()
        onNodeWithText("请稍后重试。").assertIsDisplayed()
        onNodeWithText(AppStrings.ui_reload).performClick()
        onNodeWithText("secret-content").assertDoesNotExist()
        assertEquals(1, retryCount)
    }
}
