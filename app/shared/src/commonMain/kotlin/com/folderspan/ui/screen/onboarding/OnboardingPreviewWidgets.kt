package com.folderspan.ui.screen.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import strings.AppStrings

@Composable
internal fun OnboardingTargetWidget(
    widgetType: OnboardingWidgetType,
    selectedStepIndex: Int,
    onStepSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (widgetType) {
        OnboardingWidgetType.LinkShare -> LinkSharePageWidgetPreview(selectedStepIndex, onStepSelected, modifier)
        OnboardingWidgetType.DeviceShare -> DeviceSharePageWidgetPreview(selectedStepIndex, onStepSelected, modifier)
        OnboardingWidgetType.RemoteFiles -> RemoteFilesPageWidgetPreview(selectedStepIndex, onStepSelected, modifier)
        OnboardingWidgetType.CloudDrive -> CloudDrivePageWidgetPreview(selectedStepIndex, onStepSelected, modifier)
    }
}

@Composable
internal fun PreviewDestination(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    action: ImageVector = Icons.AutoMirrored.Filled.ArrowForward,
) {
    val colors = MaterialTheme.colorScheme
    ListItem(
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = colors.surfaceContainerLowest),
        leadingContent = { Icon(icon, null, Modifier.size(32.dp), tint = colors.primary) },
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        supportingContent = { Text(subtitle) },
        trailingContent = { PreviewActionIcon(action) },
    )
}

@Composable
internal fun PreviewActionIcon(icon: ImageVector = Icons.AutoMirrored.Filled.ArrowForward) {
    val colors = MaterialTheme.colorScheme
    Icon(
        icon, null,
        Modifier.size(48.dp).background(colors.secondaryContainer, CircleShape).padding(12.dp),
        tint = colors.onSecondaryContainer,
    )
}

@Composable
internal fun PreviewResult(
    title: String,
    detail: String,
    onReplay: () -> Unit,
    declined: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    ListItem(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        colors = ListItemDefaults.colors(containerColor = colors.surfaceContainerLowest),
        leadingContent = {
            Icon(
                if (declined) Icons.Outlined.Cancel else Icons.Outlined.CheckCircle,
                null, Modifier.size(32.dp),
                tint = if (declined) colors.onSurfaceVariant else colors.primary,
            )
        },
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        supportingContent = { Text(detail) },
        trailingContent = { TextButton(onClick = onReplay) { Text(AppStrings.onboarding_replay) } },
    )
}

internal fun onboardingPreviewFile(
    name: String,
    path: String,
    isDirectory: Boolean = false,
    mineType: String = "",
    size: Long = 0L,
    createdDate: Long = 0L,
    updatedDate: Long = createdDate,
    protocol: FileProtocol = FileProtocol.Local,
): FileSimpleInfo =
    FileSimpleInfo(
        name = name,
        description = "",
        isDirectory = isDirectory,
        isHidden = false,
        path = path,
        mineType = mineType,
        size = size,
        createdDate = createdDate,
        updatedDate = updatedDate,
        protocol = protocol,
        protocolId = ""
    )
