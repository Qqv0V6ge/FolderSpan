package com.folderspan.ui.screen.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.device.DeviceType
import com.folderspan.notification.RequestNotificationFactory
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import strings.AppStrings

@Composable
internal fun DeviceSharePageWidgetPreview(
    selectedStepIndex: Int,
    onStepSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val onShare = { onStepSelected(2) }
    when {
        shouldShowDeviceSharePreviewCardFileItem(selectedStepIndex) -> ShareExampleFile(onShare, modifier)
        shouldShowDeviceSharePreviewInlineFileMenu(selectedStepIndex) -> LinkSharePreviewInlineFileMenu(onShare, modifier)
        shouldShowDeviceShareToDeviceListItem(selectedStepIndex) -> PreviewDestination(
            icon = Icons.Outlined.PhoneAndroid,
            title = deviceSharePreviewSocketDevice().name,
            subtitle = linkSharePreviewCardFileItem().name,
            onClick = { onStepSelected(3) },
            action = Icons.AutoMirrored.Filled.Send,
            modifier = modifier,
        )
        shouldShowDeviceShareReceiverBanner(selectedStepIndex) ->
            DeviceShareReceiverBannerPreview(onReplay = { onStepSelected(0) }, modifier = modifier)
    }
}

@Composable
private fun DeviceShareReceiverBannerPreview(onReplay: () -> Unit, modifier: Modifier = Modifier) {
    var accepted by remember { mutableStateOf<Boolean?>(null) }
    val recipient = deviceSharePreviewSocketDevice().name
    val decision = accepted
    if (decision != null) {
        PreviewResult(
            title = if (decision) AppStrings.onboarding_share_accepted else AppStrings.onboarding_share_declined,
            detail = recipient + " · " + linkSharePreviewCardFileItem().name,
            declined = !decision,
            onReplay = onReplay,
        )
        return
    }

    Column(
        modifier = modifier.padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            recipient + " · " + AppStrings.ui_example,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(deviceShareReceiverBannerTitle(), style = MaterialTheme.typography.titleMedium)
        Text(
            deviceShareReceiverBannerMessage(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = { accepted = false }) { Text(deviceShareReceiverBannerDismissLabel()) }
            Button(onClick = { accepted = true }) { Text(deviceShareReceiverBannerActionLabel()) }
        }
    }
}

internal fun shouldShowDeviceSharePreviewCardFileItem(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    shouldShowLinkSharePreviewCardFileItem(selectedStepIndex)

internal fun shouldShowDeviceSharePreviewInlineFileMenu(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    shouldShowLinkSharePreviewInlineFileMenu(selectedStepIndex)

internal fun shouldShowDeviceSharePreviewFileItemMenuButton(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    shouldShowLinkSharePreviewFileItemMenuButton(selectedStepIndex)

internal fun shouldExpandDeviceSharePreviewFileItemMenu(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    shouldExpandLinkSharePreviewFileItemMenu(selectedStepIndex)

internal fun resolveDeviceSharePreviewFileItemMenuExpanded(
    requestedExpanded: Boolean,
): Boolean =
    resolveLinkSharePreviewFileItemMenuExpanded(requestedExpanded)

internal fun shouldShowDeviceShareToDeviceListItem(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 2

internal fun shouldShowDeviceShareToDeviceHeader(): Boolean = false

internal fun shouldShowDeviceShareReceiverBanner(
    selectedStepIndex: Int = initialOnboardingStepIndex(),
): Boolean =
    selectedStepIndex == 3

internal fun deviceSharePreviewSocketDevice(): SocketDevice =
    SocketDevice(
        id = "pixel-8",
        name = "Pixel 8",
        pathSeparator = "/",
        host = "192.168.1.24",
        type = DeviceType.Android,
        connectType = ConnectType.New
    )

internal fun deviceShareReceiverBannerTitle(): String =
    deviceShareReceiverNotification().title

internal fun deviceShareReceiverBannerMessage(): String =
    deviceShareReceiverNotification().message

internal fun deviceShareReceiverBannerActionLabel(): String = AppStrings.ui_agree

internal fun deviceShareReceiverBannerDismissLabel(): String = AppStrings.ui_reject

private fun deviceShareReceiverNotification() =
    RequestNotificationFactory.buildDeviceShareNotification(
        deviceId = "laptop",
        deviceName = "ThinkPad"
    ).notification
