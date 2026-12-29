package com.folderspan.ui.components.layout

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 列表始终在同一个组合位置，调整窗口大小不重建列表的滚动状态。 */
@Composable
internal fun ListDetailPanes(
    split: Boolean,
    availableWidth: Dp,
    minimumListWidth: Dp,
    modifier: Modifier = Modifier,
    separatingPaneGap: Dp = 0.dp,
    list: @Composable (Modifier) -> Unit,
    detail: @Composable (Modifier) -> Unit,
) {
    Row(modifier.fillMaxSize()) {
        val listWidth = if (separatingPaneGap > 0.dp) {
            (availableWidth - separatingPaneGap) / 2
        } else {
            maxOf(minimumListWidth, availableWidth * 0.4f)
        }
        list(if (split) Modifier.width(listWidth).fillMaxHeight() else Modifier.fillMaxSize())
        if (split) {
            if (separatingPaneGap > 0.dp) Spacer(Modifier.width(separatingPaneGap)) else VerticalDivider()
            detail(Modifier.weight(1f).fillMaxHeight())
        }
    }
}
