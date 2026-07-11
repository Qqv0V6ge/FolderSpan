package app.filemanager.notification

actual fun initializeNotifications() {
    LocalNotifier.initialize(askPermissionOnStart = false)
}
