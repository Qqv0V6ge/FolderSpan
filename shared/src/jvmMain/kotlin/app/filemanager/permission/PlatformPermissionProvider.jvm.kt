package app.filemanager.permission

actual object PlatformPermissionProvider {
    actual fun permissions(): List<PlatformPermission> =
        if (DesktopLoginStartupManager.isCurrentPlatformSupported()) {
            listOf(
                PlatformPermission(
                    PermissionIds.LoginStartup,
                    PermissionAction.Request,
                    title = "开机启动",
                    description = "允许 File Manager 在当前用户登录系统后自动启动"
                )
            )
        } else {
            emptyList()
        }

    actual suspend fun status(permission: PlatformPermission): PermissionStatus {
        return when (permission.id) {
            PermissionIds.LoginStartup -> DesktopLoginStartupManager.status()
            else -> PermissionStatus.Unsupported
        }
    }

    actual fun request(permission: PlatformPermission, onResult: (PermissionStatus) -> Unit) {
        val result = when (permission.id) {
            PermissionIds.LoginStartup -> DesktopLoginStartupManager.enable()
            else -> PermissionStatus.Unsupported
        }
        onResult(result)
    }

    actual fun openSettings(permission: PlatformPermission) {
        if (permission.id == PermissionIds.LoginStartup) {
            DesktopLoginStartupManager.openSettings()
        }
    }
}
