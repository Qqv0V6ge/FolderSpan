package app.filemanager.notification

import com.mmk.kmpnotifier.notification.NotifierManager
import com.mmk.kmpnotifier.notification.configuration.NotificationPlatformConfiguration
import com.mmk.kmpnotifier.extensions.composeDesktopResourcesPath

actual fun initializeNotifications() {
    val resourcesPath = composeDesktopResourcesPath()
    val trayIconPath = resourcesPath?.let {
        "$it/composeResources/filemanager.composeapp.generated.resources/drawable/tray_icon.png"
    }
    NotifierManager.initialize(
        NotificationPlatformConfiguration.Desktop(
            notificationIconPath = trayIconPath
        )
    )
}
