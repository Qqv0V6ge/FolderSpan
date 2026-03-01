package app.filemanager.ui.components.grid

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.isConnectionException
import app.filemanager.ui.components.error.ErrorBase
import app.filemanager.ui.components.error.ErrorBlock
import app.filemanager.ui.components.error.ErrorConnection
import app.filemanager.ui.components.error.ErrorEmptyData
import app.filemanager.ui.components.loading.LoadingBase
import app.filemanager.utils.calculateGridColumnCount
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.ui.tooling.preview.Preview
import kotlin.math.max

// 默认的浮动按钮占位高度（56dp 按钮高度 + 32dp 上下间距）
val GridListFabPadding = 88.dp

@Composable
fun GridList(
    isLoading: Boolean = false,
    exception: Throwable? = null,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    floatingActionButtonPadding: Dp = 0.dp,
    verticalSpacing: Dp = 0.dp,
    horizontalSpacing: Dp = 0.dp,
    adaptiveMinCellSize: Dp? = null,
    fixedColumnCount: Int? = null,
    minColumnCount: Int = 1,
    content: LazyGridScope.() -> Unit
) {
    if (isLoading) {
        LoadingBase()
        return
    }
    if (!isLoading && exception != null) {
        when {
            exception is EmptyDataException -> ErrorEmptyData()
            exception is AuthorityException -> ErrorBlock(exception.message)
            exception is CancellationException -> ErrorBlock("连接断开")
            exception.isConnectionException() -> ErrorConnection("连接被拒绝，请重新连接。")
            else -> ErrorBase("出现异常：\n${exception.message}")
        }
        return
    }

    BoxWithConstraints(modifier) {
        val resolvedMinColumnCount = minColumnCount.coerceAtLeast(1)
        val columns = adaptiveMinCellSize?.let { size ->
            GridCells.Adaptive(size)
        } ?: run {
            val columnCount = fixedColumnCount?.coerceAtLeast(1)
                ?: max(calculateGridColumnCount(maxWidth, maxHeight), resolvedMinColumnCount)
            GridCells.Fixed(columnCount)
        }
        LazyVerticalGrid(
            columns = columns,
            state = state,
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing)
        ) {
            content()
            if (floatingActionButtonPadding > 0.dp) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(Modifier.height(floatingActionButtonPadding))
                }
            }
        }
    }
}

@Preview
@Composable
private fun GridListPreview() {
    GridList {
        items(3) {
            TextButton({}){
                Text("Item")
            }
        }
    }
}
