package com.folderspan.pro.presentation.component

import strings.AppStrings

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
                message = AppStrings.ui_synchronizing_data,
                description = AppStrings.ui_please_wait_it_ll_ready_soon,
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
                title = AppStrings.ui_no_content_display_yet,
                message = AppStrings.ui_once_sync_complete_it_will_appear_here,
                actionLabel = AppStrings.ui_reload,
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
                title = AppStrings.ui_unable_display_moment,
                message = AppStrings.ui_current_network_unstable_please_try_again_later,
                actionLabel = AppStrings.ui_try_again,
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
                title = AppStrings.ui_no_plugin_yet,
                message = AppStrings.ui_after_installing_plug_it_will_displayed_here,
                visual = FeatureStateVisual.Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = AppStrings.ui_tips,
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
                title = AppStrings.ui_operation_not_completed,
                message = AppStrings.ui_you_can_try_again_later,
                visual = FeatureStateVisual.Widget {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = AppStrings.ui_operation_failed,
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
