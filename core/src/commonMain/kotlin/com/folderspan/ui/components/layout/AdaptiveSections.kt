package com.folderspan.ui.components.layout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass

/** 两组内容共享滚动容器。仅调整测量和放置，缩放时保持输入焦点和组合状态。 */
@Composable
fun AdaptiveSections(
    modifier: Modifier = Modifier,
    separatingPaneGap: Dp = 0.dp,
    firstFraction: Float = 0.5f,
    first: @Composable ColumnScope.() -> Unit,
    second: @Composable ColumnScope.() -> Unit,
) {
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), content = first)
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), content = second)
        },
    ) { children, constraints ->
        val width = constraints.maxWidth
        val widthClass = calculateWindowSizeClass(width.toDp() - separatingPaneGap, constraints.maxHeight.toDp())
        val horizontal = widthClass >= WindowSizeClass.Expanded
        val gap = if (horizontal) maxOf(24.dp, separatingPaneGap).roundToPx() else 24.dp.roundToPx()
        // 明确分配每栏宽度，避免长文案的固有宽度把另一个分区挤到下一行。
        val firstWidth = when {
            !horizontal -> width
            separatingPaneGap > 0.dp -> (width - gap) / 2
            else -> ((width - gap) * firstFraction).toInt()
        }
        val secondX = if (horizontal) firstWidth + gap else 0
        fun sectionConstraints(size: Int) = constraints.copy(minWidth = size, maxWidth = size, minHeight = 0)
        val leading = children[0].measure(sectionConstraints(firstWidth))
        val trailing = children[1].measure(sectionConstraints(width - secondX))
        val secondY = if (horizontal) 0 else leading.height + gap
        val height = maxOf(leading.height, secondY + trailing.height)
        layout(width, constraints.constrainHeight(height)) {
            leading.placeRelative(0, 0)
            trailing.placeRelative(secondX, secondY)
        }
    }
}
