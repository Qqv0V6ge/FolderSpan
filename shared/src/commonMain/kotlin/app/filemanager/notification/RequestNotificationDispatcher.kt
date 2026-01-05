package app.filemanager.notification

import app.filemanager.ui.state.main.NotificationState

object RequestNotificationDispatcher {
    fun post(notificationState: NotificationState, bundle: RequestNotificationBundle) {
        notificationState.upsert(bundle.notification)
        bundle.systemNotification?.let { payload ->
            runCatching {
                LocalNotifier.notify(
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
            LocalNotifier.remove(systemId)
        }
    }
}
