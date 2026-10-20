package com.folderspan.permission

import strings.AppStrings

actual object PlatformPermissionProvider {
    private val notifications = MacNotificationPermission()

    actual fun permissions(): List<PlatformPermission> =
        desktopPlatformPermissions(System.getProperty("os.name").orEmpty(), System.getProperty("os.version").orEmpty())

    actual suspend fun status(permission: PlatformPermission): PermissionStatus {
        return when (permission.id) {
            PermissionIds.Notifications -> notifications.status()
            PermissionIds.LocalNetwork -> MacLocalNetworkPermission.status()
            PermissionIds.FilesAndFolders, PermissionIds.FullDiskAccess,
            PermissionIds.AppManagement -> MacPermissionSettings.privacyStatus(permission.id)
            PermissionIds.LoginStartup -> DesktopLoginStartupManager.status()
            else -> PermissionStatus.Unsupported
        }
    }

    actual fun request(permission: PlatformPermission, onResult: (PermissionStatus) -> Unit) {
        if (permission.id == PermissionIds.Notifications) {
            notifications.request(onResult)
            return
        }
        val result = when (permission.id) {
            PermissionIds.LocalNetwork -> MacLocalNetworkPermission.request()
            PermissionIds.FilesAndFolders, PermissionIds.FullDiskAccess, PermissionIds.AppManagement -> {
                MacPermissionSettings.open(permission.id)
                MacPermissionSettings.privacyStatus(permission.id)
            }
            PermissionIds.LoginStartup -> DesktopLoginStartupManager.enable()
            else -> PermissionStatus.Unsupported
        }
        onResult(result)
    }

    actual fun openSettings(permission: PlatformPermission) {
        when (permission.id) {
            PermissionIds.Notifications, PermissionIds.LocalNetwork,
            PermissionIds.FilesAndFolders, PermissionIds.FullDiskAccess,
            PermissionIds.AppManagement -> MacPermissionSettings.open(permission.id)
            PermissionIds.LoginStartup -> DesktopLoginStartupManager.openSettings()
        }
    }
}

internal fun desktopPlatformPermissions(osName: String, osVersion: String): List<PlatformPermission> = buildList {
    if (MacLocalNetworkPermission.isSupported(osName, osVersion)) {
        add(
            PlatformPermission(
                PermissionIds.LocalNetwork,
                PermissionAction.Request,
                title = AppStrings.permission_local_network_title,
                description = AppStrings.permission_local_network_macos_description,
            )
        )
    }
    if (MacPermissionSettings.supports(10, 14, osName, osVersion)) {
        add(
            PlatformPermission(
                PermissionIds.Notifications,
                PermissionAction.RequestOnce,
                title = AppStrings.permission_notifications_title,
                description = AppStrings.permission_notifications_description,
            )
        )
        add(
            PlatformPermission(
                PermissionIds.FullDiskAccess,
                PermissionAction.OpenSettings,
                title = AppStrings.permission_full_disk_access_title,
                description = AppStrings.permission_full_disk_access_description,
            )
        )
    }
    if (MacPermissionSettings.supports(10, 15, osName, osVersion)) {
        add(
            PlatformPermission(
                PermissionIds.FilesAndFolders,
                PermissionAction.OpenSettings,
                title = AppStrings.permission_files_and_folders_title,
                description = AppStrings.permission_files_and_folders_description,
            )
        )
    }
    if (MacPermissionSettings.supports(13, osName = osName, osVersion = osVersion)) {
        add(
            PlatformPermission(
                PermissionIds.AppManagement,
                PermissionAction.OpenSettings,
                title = AppStrings.permission_app_management_title,
                description = AppStrings.permission_app_management_description,
            )
        )
    }
    if (DesktopLoginStartupManager.isCurrentPlatformSupported(osName)) {
        add(
            PlatformPermission(
                PermissionIds.LoginStartup,
                PermissionAction.Request,
                title = AppStrings.permission_login_startup_title,
                description = AppStrings.permission_login_startup_description,
            )
        )
    }
}
