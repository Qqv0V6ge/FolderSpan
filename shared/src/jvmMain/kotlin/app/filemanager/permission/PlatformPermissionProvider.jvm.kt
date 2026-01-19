package app.filemanager.permission

actual object PlatformPermissionProvider {
    actual fun permissions(): List<PlatformPermission> = emptyList()

    actual suspend fun status(permission: PlatformPermission): PermissionStatus =
        PermissionStatus.Unsupported

    actual fun request(permission: PlatformPermission, onResult: (PermissionStatus) -> Unit) {
        onResult(PermissionStatus.Unsupported)
    }

    actual fun openSettings(permission: PlatformPermission) {
        // No-op on JVM.
    }
}
