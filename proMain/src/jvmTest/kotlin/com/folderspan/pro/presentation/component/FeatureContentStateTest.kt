package com.folderspan.pro.presentation.component

import com.folderspan.pro.test.ChineseLocalizationTest
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class FeatureContentStateTest : ChineseLocalizationTest() {
    @Test
    fun loadingStateUsesHelpfulDefaultCopy() {
        val state = FeatureContentState.Loading()

        assertEquals("正在加载...", state.message)
        assertEquals(null, state.description)
        assertSame(FeatureStateVisual.Default, state.visual)
    }

    @Test
    fun loadingStateCanUseDescription() {
        val state = FeatureContentState.Loading(
            message = "正在读取资料",
            description = "正在同步账号信息，请稍候。",
        )

        assertEquals("正在读取资料", state.message)
        assertEquals("正在同步账号信息，请稍候。", state.description)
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
        assertSame(FeatureStateVisual.Default, state.visual)
    }

    @Test
    fun stateCanUseCustomIconVisual() {
        val visual = FeatureStateVisual.Icon(
            imageVector = Icons.Filled.Info,
            contentDescription = "提示",
        )
        val state = FeatureContentState.Empty(
            title = "还没有插件",
            visual = visual,
        )

        assertSame(visual, state.visual)
    }

    @Test
    fun stateCanUseCustomWidgetVisual() {
        val visual = FeatureStateVisual.Widget {}
        val state = FeatureContentState.Failure(
            title = "加载失败",
            message = "请稍后再试。",
            visual = visual,
        )

        assertSame(visual, state.visual)
    }
}
