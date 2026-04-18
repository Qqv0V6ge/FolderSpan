package app.filemanager.ui.components.grid

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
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
import kotlin.math.max

// 默认的浮动按钮占位高度（56dp 按钮高度 + 32dp 上下间距）
val GridListFabPadding = 88.dp

enum class GridListErrorType {
    Authority,
    Cancellation,
    Connection,
    General,
}

@Immutable
sealed interface GridListErrorState {
    @Immutable
    data class EmptyData(val message: String? = null) : GridListErrorState

    @Immutable
    data class Failure(
        val type: GridListErrorType,
        val message: String? = null,
    ) : GridListErrorState
}

fun Throwable.toGridListErrorState(): GridListErrorState {
    return when {
        this is EmptyDataException -> GridListErrorState.EmptyData(message)
        this is AuthorityException -> GridListErrorState.Failure(GridListErrorType.Authority, message)
        this is CancellationException -> GridListErrorState.Failure(GridListErrorType.Cancellation, message)
        isConnectionException() -> GridListErrorState.Failure(GridListErrorType.Connection, message)
        else -> GridListErrorState.Failure(GridListErrorType.General, message)
    }
}

@Composable
fun GridList(
    isLoading: Boolean = false,
    errorState: GridListErrorState? = null,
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
        LoadingBase(modifier = Modifier.fillMaxSize())
        return
    }
    if (!isLoading && errorState != null) {
        when (errorState) {
            is GridListErrorState.EmptyData -> {
                ErrorEmptyData(
                    message = errorState.message ?: "找不到数据！",
                    modifier = Modifier.fillMaxSize()
                )
            }

            is GridListErrorState.Failure -> when (errorState.type) {
                GridListErrorType.Authority -> {
                    ErrorBlock(errorState.message, modifier = Modifier.fillMaxSize())
                }

                GridListErrorType.Cancellation -> {
                    ErrorBlock("连接断开", modifier = Modifier.fillMaxSize())
                }

                GridListErrorType.Connection -> {
                    ErrorConnection("连接被拒绝，请重新连接。", modifier = Modifier.fillMaxSize())
                }

                GridListErrorType.General -> {
                    ErrorBase("出现异常：\n${errorState.message}", modifier = Modifier.fillMaxSize())
                }
            }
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
            TextButton({}) {
                Text("Item")
            }
        }
    }
}
