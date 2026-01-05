package app.filemanager.notification

import app.filemanager.ui.state.main.NotificationState
import com.mmk.kmpnotifier.notification.NotifierManager

object RequestNotificationDispatcher {
    fun post(notificationState: NotificationState, bundle: RequestNotificationBundle) {
        notificationState.upsert(bundle.notification)
        bundle.systemNotification?.let { payload ->
            runCatching {
                NotifierManager.getLocalNotifier().notify(
                    payload.id,
                    payload.title,
                    payload.body,
                    payload.payloadData
                )
            }
        }
    }

    fun remove(notificationState: NotificationState, requestId: String) {
        notificationState.removeByRequestId(requestId)
        val systemId = RequestNotificationFactory.systemNotificationIdFor(requestId)
        runCatching {
            NotifierManager.getLocalNotifier().remove(systemId)
        }
    }
}
