package app.filemanager.ui.screen.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.device.DeviceJoinDeviceRole
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkEntry
import app.filemanager.data.main.network.NetworkProtocol

@Composable
internal fun OnboardingTargetWidget(
    widgetType: OnboardingWidgetType,
    selectedStepIndex: Int,
    modifier: Modifier = Modifier,
) {
    when (widgetType) {
        OnboardingWidgetType.LinkShare -> LinkSharePageWidgetPreview(selectedStepIndex, modifier)
        OnboardingWidgetType.DeviceShare -> DeviceSharePageWidgetPreview(selectedStepIndex, modifier)
        OnboardingWidgetType.RemoteFiles -> RemoteFilesPageWidgetPreview(selectedStepIndex, modifier)
        OnboardingWidgetType.CloudDrive -> CloudDrivePageWidgetPreview(selectedStepIndex, modifier)
    }
}

@Composable
internal fun TransferProgressLine(
    title: String,
    supportingText: String,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

internal fun onboardingPreviewFile(
    name: String,
    path: String,
    isDirectory: Boolean = false,
    mineType: String = "",
    size: Long = 0L,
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
        createdDate = 0,
        updatedDate = 0,
        protocol = protocol,
        protocolId = ""
    )

internal fun onboardingPreviewDeviceAccess(
    category: DeviceCategory,
    connectionType: DeviceConnectType,
): DeviceJoinDeviceRole =
    DeviceJoinDeviceRole(
        id = "pixel-8",
        name = "Pixel 8",
        type = DeviceType.Android,
        connectionType = connectionType,
        firstConnection = 0,
        lastConnection = 0,
        category = category,
        roleId = 1,
        roleName = "文件传输"
    )

internal fun onboardingPreviewNetworkEntry(): NetworkEntry =
    NetworkEntry(
        id = 1,
        network = Network(
            name = "我的网盘",
            pathSeparator = "/",
            protocol = NetworkProtocol.WebDav.name,
            host = "drive.example.com",
            username = "webb",
            password = "",
            pinned = true
        ),
        isPersisted = true
    )
