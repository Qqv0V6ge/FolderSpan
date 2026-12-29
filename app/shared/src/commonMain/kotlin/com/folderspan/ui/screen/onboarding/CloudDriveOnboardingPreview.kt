package com.folderspan.ui.screen.onboarding

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import strings.AppStrings
import com.folderspan.data.file.FileProtocol

@Composable
internal fun CloudDrivePageWidgetPreview(
    selectedStepIndex: Int,
    onStepSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (shouldShowCloudDrivePreviewNetworkSelector(selectedStepIndex)) {
        PreviewDestination(
            icon = Icons.Outlined.CloudQueue,
            title = AppStrings.ui_my_network_disk,
            subtitle = "WebDAV · drive.example.com",
            onClick = { onStepSelected(1) },
            modifier = modifier,
        )
    } else {
        RemoteFilesPageWidgetPreview(
            selectedStepIndex, onStepSelected, modifier,
            folder = remoteFilesPreviewRemoteFolder(FileProtocol.Network),
        )
    }
}

internal fun shouldShowCloudDrivePreviewNetworkSelector(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 0

internal fun shouldShowCloudDrivePreviewRemoteFolder(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    !shouldShowCloudDrivePreviewNetworkSelector(selectedStepIndex) &&
        shouldShowRemoteFilesPreviewRemoteFolder(selectedStepIndex)

internal fun shouldShowCloudDrivePreviewRemoteFolderMenuButton(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    shouldShowRemoteFilesPreviewRemoteFolderMenuButton(selectedStepIndex)

internal fun shouldShowCloudDrivePreviewCopyMenu(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    !shouldShowCloudDrivePreviewNetworkSelector(selectedStepIndex) &&
        shouldShowRemoteFilesPreviewCopyMenu(selectedStepIndex)

internal fun shouldShowCloudDrivePreviewLocalFolder(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    !shouldShowCloudDrivePreviewNetworkSelector(selectedStepIndex) &&
        shouldShowRemoteFilesPreviewLocalFolder(selectedStepIndex)
