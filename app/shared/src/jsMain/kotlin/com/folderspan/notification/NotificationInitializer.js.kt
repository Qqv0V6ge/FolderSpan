package com.folderspan.notification

import com.folderspan.notification.LocalNotifier

actual fun initializeNotifications() {
    LocalNotifier.initialize(askPermissionOnStart = false)
}
