package app.filemanager.pro.presentation.component

import kotlin.test.Test
import kotlin.test.assertEquals

class FeatureContentStateTest {
    @Test
    fun loadingStateUsesHelpfulDefaultCopy() {
        val state = FeatureContentState.Loading()

        assertEquals("正在加载...", state.message)
    }

    @Test
    fun failureStateUsesRetryActionByDefault() {
        val state = FeatureContentState.Failure(
            title = "加载失败",
            message = "当前网络不可用，请稍后再试。",
        )

        assertEquals("加载失败", state.title)
        assertEquals("当前网络不可用，请稍后再试。", state.message)
        assertEquals("重试", state.actionLabel)
    }

    @Test
    fun emptyStateActionIsOptional() {
        val state = FeatureContentState.Empty(
            title = "还没有内容",
            message = "完成同步后会显示在这里。",
        )

        assertEquals("还没有内容", state.title)
        assertEquals("完成同步后会显示在这里。", state.message)
        assertEquals(null, state.actionLabel)
    }
}
