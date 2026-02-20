package app.filemanager.notification

import app.filemanager.notification.LocalNotifier

actual fun initializeNotifications() {
    LocalNotifier.initialize(askPermissionOnStart = false)
}
