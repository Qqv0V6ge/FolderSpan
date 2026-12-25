package com.folderspan.ui.screen.onboarding

import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import strings.AppStrings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp

data class WelcomeAgreementFeature(
    val title: String,
    val description: String,
    val icon: ImageVector,
    val requiresSoftwareConsent: Boolean,
)

enum class WelcomeAgreementDocumentType(private val slug: String) {
    UserAgreement("software-user-agreement"),
    PrivacyPolicy("software-privacy-policy");

    fun url(language: String?): String {
        val prefix = if (language?.substringBefore('-')?.substringBefore('_') == "en") "en/" else ""
        return "https://folderspan.com/${prefix}legal/$slug/"
    }
}

enum class WelcomeAgreementContentLayout {
    Row,
    Column,
}

enum class WelcomeAgreementContentPlacement {
    Center,
    Top,
}

fun welcomeAgreementTitle(): String = AppStrings.ui_welcome_folderspan

fun welcomeAgreementSubtitle(): String =
    AppStrings.welcome_local_description

val welcomeAgreementFeatures: List<WelcomeAgreementFeature> get() = listOf(
    WelcomeAgreementFeature(
        title = AppStrings.ui_local_file_management,
        description = AppStrings.ui_browse_copy_move_rename_delete_local_files_while_maintaining,
        icon = Icons.Default.FolderOpen,
        requiresSoftwareConsent = false,
    ),
    WelcomeAgreementFeature(
        title = AppStrings.ui_quick_link_sharing,
        description = AppStrings.ui_publish_files_directories_temporary_access_links_other_devices_download,
        icon = Icons.Default.Link,
        requiresSoftwareConsent = true,
    ),
    WelcomeAgreementFeature(
        title = AppStrings.ui_transmission_between_devices_same_network,
        description = AppStrings.ui_discover_connect_devices_same_lan_send_receive_files_after,
        icon = Icons.Default.Devices,
        requiresSoftwareConsent = true,
    ),
    WelcomeAgreementFeature(
        title = AppStrings.ui_remote_connection_network_disk,
        description = AppStrings.ui_add_third_party_network_disks_server_locations_such_webdav,
        icon = Icons.Default.Cloud,
        requiresSoftwareConsent = true,
    ),
)

fun resolveWelcomeAgreementContentLayout(width: Dp, height: Dp): WelcomeAgreementContentLayout =
    if (calculateWindowSizeClass(width, height) >= WindowSizeClass.Expanded) {
        WelcomeAgreementContentLayout.Row
    } else {
        WelcomeAgreementContentLayout.Column
    }

fun welcomeAgreementContentPlacement(layout: WelcomeAgreementContentLayout): WelcomeAgreementContentPlacement =
    when (layout) {
        WelcomeAgreementContentLayout.Row -> WelcomeAgreementContentPlacement.Center
        WelcomeAgreementContentLayout.Column -> WelcomeAgreementContentPlacement.Top
    }

fun canContinueWelcomeAgreement(agreementAccepted: Boolean): Boolean = agreementAccepted
