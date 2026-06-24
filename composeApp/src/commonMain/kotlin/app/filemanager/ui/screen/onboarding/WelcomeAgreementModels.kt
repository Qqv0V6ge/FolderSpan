package app.filemanager.ui.screen.onboarding

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class WelcomeAgreementFeature(
    val title: String,
    val description: String,
    val icon: ImageVector,
)

enum class WelcomeAgreementDocumentType {
    UserAgreement,
    PrivacyPolicy,
}

data class WelcomeAgreementDocument(
    val title: String,
    val paragraphs: List<String>,
)

enum class WelcomeAgreementContentLayout {
    Row,
    Column,
}

enum class WelcomeAgreementContentPlacement {
    Center,
    Top,
}

fun welcomeAgreementTitle(): String = "欢迎使用 File Manager"

fun welcomeAgreementSubtitle(): String =
    "一个面向多设备文件管理、局域网传输和远端存储连接的工具。"

val welcomeAgreementFeatures = listOf(
    WelcomeAgreementFeature(
        title = "本地文件管理",
        description = "浏览、复制、移动、重命名和删除本机文件，保持清晰的目录操作体验。",
        icon = Icons.Default.FolderOpen,
    ),
    WelcomeAgreementFeature(
        title = "快捷链接分享",
        description = "把文件或目录发布成临时访问链接，让其他设备通过浏览器下载或查看。",
        icon = Icons.Default.Link,
    ),
    WelcomeAgreementFeature(
        title = "同网设备传输",
        description = "发现并连接同一局域网中的设备，经过对方确认后发送或接收文件。",
        icon = Icons.Default.Devices,
    ),
    WelcomeAgreementFeature(
        title = "远端与网盘连接",
        description = "添加 WebDAV、S3、SMB 等第三方网盘或服务器位置，在统一文件列表中操作。",
        icon = Icons.Default.Cloud,
    ),
)

fun welcomeAgreementDocument(type: WelcomeAgreementDocumentType): WelcomeAgreementDocument =
    when (type) {
        WelcomeAgreementDocumentType.UserAgreement -> WelcomeAgreementDocument(
            title = "用户协议",
            paragraphs = listOf(
                "你可以使用 File Manager 管理本地文件、连接同一局域网设备、创建文件分享链接，以及添加 WebDAV、S3、SMB 等第三方网盘或服务器位置。",
                "你应确保自己有权访问、分享、复制、移动、删除或上传相关文件。因主动分享链接、连接设备或配置远端存储而产生的数据访问行为，由你自行确认并承担相应责任。",
                "应用可能需要文件访问、局域网访问、通知、后台运行等权限。这些权限用于完成文件浏览、设备发现、传输提醒和分享服务，不应用于与功能无关的用途。",
            )
        )

        WelcomeAgreementDocumentType.PrivacyPolicy -> WelcomeAgreementDocument(
            title = "隐私政策",
            paragraphs = listOf(
                "File Manager 默认在本机保存设备名称、连接配置、分享设置、网盘配置和界面偏好等必要数据，用于维持软件功能。",
                "应用不会主动上传你的本地文件。只有当你主动创建分享链接、同意设备连接、发送文件、上传文件，或配置第三方网盘与服务器时，相关文件和连接信息才会通过你选择的网络通道传输。",
                "局域网设备发现、文件分享链接和第三方网盘访问会使用网络能力。请只连接可信设备和可信服务，并妥善保管分享链接、密码、密钥和远端服务凭据。",
            )
        )
    }

fun resolveWelcomeAgreementContentLayout(width: Dp, height: Dp): WelcomeAgreementContentLayout =
    if (width > height) {
        WelcomeAgreementContentLayout.Row
    } else {
        WelcomeAgreementContentLayout.Column
    }

fun welcomeAgreementContentMaxWidth(layout: WelcomeAgreementContentLayout): Dp =
    when (layout) {
        WelcomeAgreementContentLayout.Row -> 1120.dp
        WelcomeAgreementContentLayout.Column -> 720.dp
    }

fun welcomeAgreementContentPlacement(layout: WelcomeAgreementContentLayout): WelcomeAgreementContentPlacement =
    when (layout) {
        WelcomeAgreementContentLayout.Row -> WelcomeAgreementContentPlacement.Center
        WelcomeAgreementContentLayout.Column -> WelcomeAgreementContentPlacement.Top
    }

fun shouldScrollWelcomeAgreementContent(): Boolean = true

fun canContinueWelcomeAgreement(agreementAccepted: Boolean): Boolean = agreementAccepted
