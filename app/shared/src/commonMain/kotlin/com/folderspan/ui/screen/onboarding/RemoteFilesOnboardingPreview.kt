package com.folderspan.ui.screen.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskMenuPermission
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.ui.components.drawer.DeviceDrawerListItem
import com.folderspan.ui.components.file.FileCard
import com.folderspan.ui.components.file.FileMenu
import com.folderspan.ui.screen.main.HomeBottomBarPreviewState
import com.folderspan.ui.screen.main.HomeScreen
import strings.AppStrings

@Composable
internal fun RemoteFilesPageWidgetPreview(
    selectedStepIndex: Int,
    onStepSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    folder: FileSimpleInfo = remoteFilesPreviewRemoteFolder(),
) {
    when {
        shouldShowRemoteFilesPreviewDeviceSelector(selectedStepIndex) -> {
            val device = remoteFilesPreviewSocketDevice()
            DeviceDrawerListItem(
                device = device,
                selected = false,
                onClick = { onStepSelected(1) },
                labelContent = {
                    Column {
                        Text(device.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            AppStrings.ui_connected,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                badgeContent = { PreviewActionIcon() },
                modifier = modifier.padding(vertical = 8.dp),
            )
        }
        shouldShowRemoteFilesPreviewRemoteFolder(selectedStepIndex) ->
            RemoteFilesPreviewFolderCard(folder, onOpenMenu = { onStepSelected(2) }, modifier = modifier)
        shouldShowRemoteFilesPreviewCopyMenu(selectedStepIndex) ->
            FolderCopyPreview(folder, onCopy = { onStepSelected(3) }, modifier = modifier)
        shouldShowRemoteFilesPreviewLocalFolder(selectedStepIndex) ->
            RemoteFilesLocalPastePreview(folder, onReplay = { onStepSelected(0) }, modifier = modifier)
    }
}

@Composable
private fun FolderCopyPreview(folder: FileSimpleInfo, onCopy: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    ListItem(
        modifier = modifier,
        colors = ListItemDefaults.colors(containerColor = colors.surfaceContainerLowest),
        leadingContent = { Icon(Icons.Filled.Folder, null, Modifier.size(32.dp), tint = colors.primary) },
        headlineContent = { Text(folder.name, style = MaterialTheme.typography.titleMedium) },
        supportingContent = {
            Text(if (folder.protocol == FileProtocol.Network) "WebDAV" else remoteFilesPreviewSocketDevice().name)
        },
        trailingContent = {
            Button(onClick = onCopy) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(AppStrings.ui_copy)
            }
        },
    )
}

@Composable
private fun RemoteFilesPreviewFolderCard(folder: FileSimpleInfo, onOpenMenu: () -> Unit, modifier: Modifier) {
    FileCard(
        file = folder,
        isSelected = false,
        modifier = modifier,
        onToggleSelect = onOpenMenu,
        onClick = onOpenMenu,
        trailingContent = {
            Box(Modifier.background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)) {
                FileMenu(
                    permission = remoteFilesPreviewDeviceMenuPermission(),
                    expanded = false,
                    onExpandedChange = { if (it) onOpenMenu() },
                )
            }
        },
    )
}

@Composable
private fun RemoteFilesLocalPastePreview(folder: FileSimpleInfo, onReplay: () -> Unit, modifier: Modifier) {
    var pasted by remember { mutableStateOf(false) }
    val source = folder.name
    val destination = remoteFilesPreviewLocalFolder().name
    if (pasted) {
        PreviewResult(
            title = AppStrings.onboarding_folder_pasted,
            detail = "$destination/$source",
            onReplay = onReplay,
        )
        return
    }
    Column(modifier) {
        HomeScreen.HomeBottomBarContainer(
            snackbarHostState = remember { SnackbarHostState() },
            previewState = remoteFilesPreviewHomeBottomBarPreviewState(folder),
            previewSelection = {
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(destination, style = MaterialTheme.typography.titleMedium)
                    Text(AppStrings.ui_example + " · " + source, style = MaterialTheme.typography.bodyMedium)
                }
            },
            onPreviewPaste = { pasted = true },
            onPreviewCancel = onReplay,
        )
    }
}

internal fun remoteFilesPreviewHomeBottomBarPreviewState(
    folder: FileSimpleInfo = remoteFilesPreviewRemoteFolder(),
): HomeBottomBarPreviewState =
    HomeBottomBarPreviewState(
        selectedFiles = listOf(folder),
        isPasteCopyFile = true,
        canPasteIntoCurrent = true,
    )

internal fun shouldShowRemoteFilesPreviewDeviceSelector(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 0

internal fun shouldShowRemoteFilesPreviewRemoteFolder(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 1

internal fun shouldShowRemoteFilesPreviewRemoteFolderMenuButton(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 1

internal fun shouldShowRemoteFilesPreviewCopyMenu(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 2

internal fun shouldShowRemoteFilesPreviewLocalFolder(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 3

internal fun shouldShowRemoteFilesPreviewHomePasteBar(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 3

internal fun shouldShowRemoteFilesPreviewLocalPath(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    false

internal fun shouldShowRemoteFilesPreviewLocalPasteFolderCard(): Boolean = false

internal fun shouldShowRemoteFilesPreviewTransferProgress(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    false

internal fun remoteFilesPreviewRemoteFolder(protocol: FileProtocol = FileProtocol.Device): FileSimpleInfo =
    onboardingPreviewFile(
        name = "Camera",
        path = "/DCIM/Camera",
        isDirectory = true,
        createdDate = -1L,
        size = 128L,
        protocol = protocol
    )

internal fun remoteFilesPreviewLocalFolder(): FileSimpleInfo =
    onboardingPreviewFile(
        name = "Downloads",
        path = "/Downloads",
        isDirectory = true,
        createdDate = -1L,
        size = 12L,
        protocol = FileProtocol.Local
    )

internal fun remoteFilesPreviewSocketDevice(): SocketDevice =
    deviceSharePreviewSocketDevice().withCopy(connectType = ConnectType.Connect)

internal fun remoteFilesPreviewDeviceMenuPermission(): DiskMenuPermission = DiskMenuPermission(copy = true)

internal fun shouldUseRealRemoteFilesPreviewDeviceDrawerListItem(): Boolean = true

internal fun shouldUseRemoteFilesPreviewDeviceAccessBlock(): Boolean = false

internal fun shouldUseRealRemoteFilesPreviewFileCard(): Boolean = true

internal fun shouldUseRealRemoteFilesPreviewFileCardMenu(): Boolean = true

internal fun shouldUseActualRemoteFilesPreviewHomeBottomBar(): Boolean = true

internal fun shouldUseRealRemoteFilesPreviewHomeBottomBarContent(): Boolean = false

internal fun shouldSeedRemoteFilesPreviewHomeBottomBarState(): Boolean = true

internal fun shouldUseRealRemoteFilesPreviewPathSwitch(): Boolean = false

internal fun shouldUseRemoteFilesPreviewBlockingPopupMenu(): Boolean = false
