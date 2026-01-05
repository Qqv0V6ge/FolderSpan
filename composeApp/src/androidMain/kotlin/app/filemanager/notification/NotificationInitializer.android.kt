package app.filemanager.notification

import app.filemanager.R
import com.mmk.kmpnotifier.notification.NotifierManager
import com.mmk.kmpnotifier.notification.configuration.NotificationPlatformConfiguration

actual fun initializeNotifications() {
    NotifierManager.initialize(
        NotificationPlatformConfiguration.Android(
            notificationIconResId = R.mipmap.ic_launcher
        )
    )
}
