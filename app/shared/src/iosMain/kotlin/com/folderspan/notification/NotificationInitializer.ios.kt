package com.folderspan.notification

actual fun initializeNotifications() {
    LocalNotifier.initialize(askPermissionOnStart = false)
}
