package app.filemanager.notification

import com.mmk.kmpnotifier.notification.NotifierManager
import com.mmk.kmpnotifier.notification.PayloadData

actual object LocalNotifier {
    actual fun initialize(askPermissionOnStart: Boolean) {
        // Initialization is handled in composeApp (NotificationInitializer).
    }

    actual fun notify(
        id: Int,
        title: String,
        body: String,
        payloadData: NotificationPayload
    ) {
        NotifierManager.getLocalNotifier().notify(id, title, body, payloadData)
    }

    actual fun remove(id: Int) {
        NotifierManager.getLocalNotifier().remove(id)
    }

    actual fun addClickListener(listener: NotificationClickListener) {
        NotifierManager.addListener(object : NotifierManager.Listener {
            override fun onNotificationClicked(data: PayloadData) {
                listener(data.mapValues { it.value?.toString().orEmpty() })
            }
        })
    }
}
