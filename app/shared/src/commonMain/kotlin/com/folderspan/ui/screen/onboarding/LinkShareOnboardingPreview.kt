package com.folderspan.ui.screen.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskMenuPermission
import com.folderspan.extensions.formatFileSize
import com.folderspan.ui.components.drawer.AppDrawerHeader
import com.folderspan.ui.components.file.FileMenu
import com.folderspan.ui.components.file.FileMenuItems
import com.folderspan.ui.screen.file.share.LinkShareDeviceStatusListItem
import com.folderspan.ui.state.file.FileShareLikeCategory.WAITING
import kotlin.time.Clock
import strings.AppStrings

@Composable
internal fun ShareExampleFile(
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val file = remember { linkSharePreviewCardFileItem() }
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    ListItem(
        modifier = modifier,
        colors = ListItemDefaults.colors(containerColor = colors.surfaceContainerLowest),
        leadingContent = {
            Icon(Icons.Outlined.PictureAsPdf, null, Modifier.size(32.dp), tint = colors.primary)
        },
        headlineContent = {
            Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = { Text(file.size.formatFileSize()) },
        trailingContent = {
            Box(Modifier.background(colors.secondaryContainer, CircleShape)) {
                FileMenu(
                    permission = linkSharePreviewFileItemMenuPermission(),
                    expanded = expanded,
                    onExpandedChange = { expanded = it },
                    onShare = onShare,
                )
            }
        },
    )
}

@Composable
internal fun LinkSharePageWidgetPreview(
    selectedStepIndex: Int,
    onStepSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val onShare = { onStepSelected(2) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (shouldShowLinkSharePreviewCardFileItem(selectedStepIndex)) {
            ShareExampleFile(onShare, Modifier.fillMaxWidth())
        }
        if (shouldShowLinkSharePreviewInlineFileMenu(selectedStepIndex)) {
            LinkSharePreviewInlineFileMenu(onShare)
        }
        if (shouldShowLinkSharePreviewCard(selectedStepIndex)) {
            ShareLinkExample(onReplay = { onStepSelected(0) })
        }
        if (shouldShowLinkSharePreviewStatusTabs()) {
            LinkShareStatusTabs(modifier = Modifier.fillMaxWidth())
        }
        if (shouldShowLinkSharePreviewDeviceList()) {
            LinkShareDeviceListPreview()
        }
    }
}

@Composable
private fun ShareLinkExample(onReplay: () -> Unit) {
    var copied by remember { mutableStateOf(false) }
    val fileName = linkSharePreviewCardFileItem().name
    if (copied) {
        PreviewResult(title = AppStrings.onboarding_link_copied, detail = fileName, onReplay = onReplay)
        return
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Default.QrCode2, null, Modifier.size(80.dp), tint = MaterialTheme.colorScheme.primary)
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.align(Alignment.CenterVertically).padding(end = 8.dp)) {
                Text(fileName + " · " + AppStrings.ui_example, style = MaterialTheme.typography.titleMedium)
                Text(
                    "http://fs.example:1204/",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(onClick = { copied = true }, modifier = Modifier.align(Alignment.CenterVertically)) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(AppStrings.ui_copy)
            }
        }
    }
}

@Composable
internal fun LinkSharePreviewInlineFileMenu(onShare: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        FileMenuItems(
            permission = linkSharePreviewFileItemMenuPermission(),
            onShare = onShare,
        )
    }
}

@Composable
private fun LinkShareDeviceListPreview(modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        AppDrawerHeader(
            title = linkSharePreviewDeviceListHeaderTitle(),
            actions = {}
        )
        LinkShareDeviceStatusListItem(
            category = WAITING,
            deviceName = linkSharePreviewDeviceName(),
            uploadStatus = null,
            onShowDeviceLog = {},
            onApprove = {},
            onRejectOrRemove = {},
            onClick = {}
        )
    }
}

@Composable
private fun LinkShareStatusTabs(modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        val options = linkSharePreviewStatusOptions()
        options.forEachIndexed { index, label ->
            SegmentedButton(
                selected = index == selectedLinkSharePreviewStatusIndex(),
                onClick = {},
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
            ) {
                Text(label)
            }
        }
    }
}

internal fun shouldShowLinkSharePreviewCard(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    isOnboardingPreviewNodeUnlocked(
        nodeIndex = 2,
        selectedStepIndex = selectedStepIndex
    )

internal fun shouldShowLinkSharePreviewCardFileItem(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 0

internal fun shouldShowLinkSharePreviewInlineFileMenu(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 1

internal fun shouldShowLinkSharePreviewFileItemOutsideCard(): Boolean = true

internal fun shouldShowLinkSharePreviewFileItemInsideCard(): Boolean = false

internal fun shouldSelectLinkSharePreviewFileItem(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    false

internal fun shouldUseLinkSharePreviewFileItemMenu(): Boolean = true

internal fun shouldShowLinkSharePreviewFileItemMenuButton(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    shouldShowLinkSharePreviewCardFileItem(selectedStepIndex)

internal fun shouldExpandLinkSharePreviewFileItemMenu(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    false

internal fun resolveLinkSharePreviewFileItemMenuExpanded(
    requestedExpanded: Boolean,
): Boolean =
    requestedExpanded

internal fun shouldUseRealLinkSharePreviewFileItemDropdownMenu(): Boolean = true

internal fun shouldUseNavigatorBackedLinkSharePreviewFileItemMenu(): Boolean = false

internal fun linkSharePreviewFileItemMenuPermission(): DiskMenuPermission =
    DiskMenuPermission(
        share = true
    )

internal fun linkSharePreviewCardFileItem(
    timestamp: Long = Clock.System.now().toEpochMilliseconds(),
): FileSimpleInfo =
    onboardingPreviewFile(
        name = "report.pdf",
        path = "/Documents/report.pdf",
        isDirectory = false,
        mineType = "application/pdf",
        size = 2_457_600L,
        createdDate = timestamp,
        updatedDate = timestamp,
    )

internal fun shouldUseRealLinkShareDeviceWidget(): Boolean = false

internal fun shouldUseRealShareToDeviceListWidget(): Boolean = false

internal fun shouldShowLinkSharePreviewStatusTabs(): Boolean = false

internal fun linkSharePreviewStatusOptions(): List<String> =
    listOf(AppStrings.ui_wait_1, AppStrings.ui_allow_0, AppStrings.ui_reject_0)

internal fun selectedLinkSharePreviewStatusIndex(): Int = 0

internal fun shouldShowLinkSharePreviewDeviceList(): Boolean = false

internal fun linkSharePreviewDeviceListHeaderTitle(): String = AppStrings.ui_share_link

internal fun linkSharePreviewDeviceName(): String = "Pixel 8"
