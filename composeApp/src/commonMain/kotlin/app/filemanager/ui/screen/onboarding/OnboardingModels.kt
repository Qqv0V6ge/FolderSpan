package app.filemanager.ui.screen.onboarding

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.ui.graphics.vector.ImageVector
import app.filemanager.ui.screen.device.DeviceScreen
import app.filemanager.ui.screen.file.share.FileShareScreen
import app.filemanager.ui.screen.network.NetworkAddEntryScreen
import app.filemanager.utils.WindowSizeClass
import cafe.adriel.voyager.core.screen.Screen

data class OnboardingPage(
    val key: String,
    val widgetType: OnboardingWidgetType,
    val title: String,
    val label: String,
    val description: String,
    val icon: ImageVector,
    val actions: List<OnboardingAction>,
) {
    val previewType: OnboardingWidgetType
        get() = widgetType
}

data class OnboardingAction(
    val target: String,
    val action: String,
)

enum class OnboardingWidgetType {
    LinkShare,
    DeviceShare,
    RemoteFiles,
    CloudDrive,
}

enum class OnboardingContentLayout {
    Row,
    Column,
}

fun resolveOnboardingContentLayout(windowSizeClass: WindowSizeClass): OnboardingContentLayout =
    when (windowSizeClass) {
        WindowSizeClass.Compact -> OnboardingContentLayout.Column
        WindowSizeClass.Medium,
        WindowSizeClass.Expanded,
        WindowSizeClass.Large,
        WindowSizeClass.ExtraLarge -> OnboardingContentLayout.Row
    }

fun OnboardingPage.targetScreen(): Screen =
    when (widgetType) {
        OnboardingWidgetType.LinkShare -> FileShareScreen
        OnboardingWidgetType.DeviceShare -> DeviceScreen()
        OnboardingWidgetType.RemoteFiles -> DeviceScreen()
        OnboardingWidgetType.CloudDrive -> NetworkAddEntryScreen()
    }

fun OnboardingPage.previewScreen(): Screen = targetScreen()

val onboardingPages = listOf(
    OnboardingPage(
        key = "link-share",
        widgetType = OnboardingWidgetType.LinkShare,
        title = "快捷分享",
        label = "生成链接",
        description = "把当前文件或目录发布成临时访问链接，对方打开浏览器就能下载或查看。",
        icon = Icons.Default.Link,
        actions = listOf(
            OnboardingAction(
                target = "文件",
                action = "确认要分享的文件右侧显示菜单按钮",
            ),
            OnboardingAction(
                target = "文件菜单",
                action = "点击“分享”，进入快捷分享设置",
            ),
            OnboardingAction(
                target = "分享入口",
                action = "扫码或复制访问链接，在其他设备浏览器中打开分享页面",
            ),
        ),
    ),
    OnboardingPage(
        key = "device-share",
        widgetType = OnboardingWidgetType.DeviceShare,
        title = "设备分享",
        label = "选择设备发送",
        description = "在同一网络中选择一个设备发送文件。",
        icon = Icons.Default.Devices,
        actions = listOf(
            OnboardingAction(
                target = "文件",
                action = "确认要分享的文件右侧显示菜单按钮",
            ),
            OnboardingAction(
                target = "文件菜单",
                action = "点击“分享”，进入分享页面",
            ),
            OnboardingAction(
                target = "分享到其他设备",
                action = "选择同一网络中的设备发送文件",
            ),
            OnboardingAction(
                target = "接收方",
                action = "对方同意设备分享请求",
            ),
        ),
    ),
    OnboardingPage(
        key = "remote-file",
        widgetType = OnboardingWidgetType.RemoteFiles,
        title = "跨设备操作文件",
        label = "像本地一样操作远端",
        description = "连接设备后浏览远端目录，直接复制、移动、打开或删除文件，跨设备操作保持同一套文件体验。",
        icon = Icons.Default.FolderOpen,
        actions = listOf(
            OnboardingAction(
                target = "设备",
                action = "选择已连接设备进入远端文件",
            ),
            OnboardingAction(
                target = "远端文件夹",
                action = "选择要复制的文件夹",
            ),
            OnboardingAction(
                target = "文件夹菜单",
                action = "显示完整 Device Menu，并点击“复制”",
            ),
            OnboardingAction(
                target = "本地目录",
                action = "切换到本地并点击“粘贴”",
            ),
        ),
    ),
    OnboardingPage(
        key = "cloud-drive",
        widgetType = OnboardingWidgetType.CloudDrive,
        title = "第三方网盘",
        label = "挂载网络位置",
        description = "添加 WebDAV、S3、SMB 等网络位置，把第三方网盘和服务器目录放进统一文件列表。",
        icon = Icons.Default.Cloud,
        actions = listOf(
            OnboardingAction(
                target = "网络位置",
                action = "选择网络位置进入网盘文件",
            ),
            OnboardingAction(
                target = "远端文件夹",
                action = "选择要复制的文件夹",
            ),
            OnboardingAction(
                target = "文件夹菜单",
                action = "显示完整网络菜单，并点击“复制”",
            ),
            OnboardingAction(
                target = "本地目录",
                action = "切换到本地并点击“粘贴”",
            ),
        ),
    ),
)
