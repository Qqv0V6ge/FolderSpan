package app.filemanager.notification

import app.filemanager.ui.screen.main.NotificationScreen
import app.filemanager.ui.state.main.MainState
import com.mmk.kmpnotifier.notification.NotifierManager
import com.mmk.kmpnotifier.notification.PayloadData

object NotificationDeepLinkHandler {
    @Volatile
    private var registered = false

    fun register(mainState: MainState) {
        if (registered) return
        registered = true
        NotifierManager.addListener(object : NotifierManager.Listener {
            override fun onNotificationClicked(data: PayloadData) {
                val requestId = data[RequestNotificationFactory.META_REQUEST_ID]?.toString()?.trim()
                if (requestId.isNullOrEmpty()) return
                mainState.requestOpenScreen(NotificationScreen(openRequestId = requestId))
            }
        })
    }
}
