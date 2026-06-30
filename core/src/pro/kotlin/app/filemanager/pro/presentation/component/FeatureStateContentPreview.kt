package app.filemanager.pro.presentation.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

@Preview(name = "Feature State Loading")
@Composable
private fun FeatureStateLoadingPreview() {
    FeatureStatePreviewFrame {
        FeatureStateContent(
            state = FeatureContentState.Loading(
                message = "正在同步资料",
                description = "请稍候，马上就好。",
            ),
        ) {}
    }
}

@Preview(name = "Feature State Empty")
@Composable
private fun FeatureStateEmptyPreview() {
    FeatureStatePreviewFrame {
        FeatureStateContent(
            state = FeatureContentState.Empty(
                title = "暂无可展示内容",
                message = "完成同步后会显示在这里。",
                actionLabel = "重新加载",
            ),
            onActionClick = {},
        ) {}
    }
}

@Preview(name = "Feature State Failure")
@Composable
private fun FeatureStateFailurePreview() {
    FeatureStatePreviewFrame {
        FeatureStateContent(
            state = FeatureContentState.Failure(
                title = "暂时无法显示",
                message = "当前网络不稳定，请稍后重试。",
                actionLabel = "重试",
            ),
            onActionClick = {},
        ) {}
    }
}

@Preview(name = "Feature State Custom Icon")
@Composable
private fun FeatureStateCustomIconPreview() {
    FeatureStatePreviewFrame {
        FeatureStateContent(
            state = FeatureContentState.Empty(
                title = "还没有插件",
                message = "安装插件后会显示在这里。",
                visual = FeatureStateVisual.Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = "提示",
                ),
            ),
        ) {}
    }
}

@Preview(name = "Feature State Custom Widget")
@Composable
private fun FeatureStateCustomWidgetPreview() {
    FeatureStatePreviewFrame {
        FeatureStateContent(
            state = FeatureContentState.Failure(
                title = "操作没有完成",
                message = "你可以稍后再试一次。",
                visual = FeatureStateVisual.Widget {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = "操作失败",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(30.dp),
                    )
                },
            ),
            onActionClick = {},
        ) {}
    }
}

@Composable
private fun FeatureStatePreviewFrame(content: @Composable () -> Unit) {
    MaterialTheme {
        Box(
            modifier = Modifier.size(width = 360.dp, height = 220.dp),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}
