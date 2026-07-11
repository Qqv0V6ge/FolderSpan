package app.filemanager.ui.screen.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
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
