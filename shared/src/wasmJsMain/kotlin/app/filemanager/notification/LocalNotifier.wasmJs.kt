@file:OptIn(ExperimentalWasmJsInterop::class)

package app.filemanager.notification

import kotlin.js.JsAny

external interface JsNotificationOptions {
    var body: String?
    var data: JsAny?
    var tag: String?
}

external interface JsNotification {
    var onclick: ((JsAny?) -> Unit)?
    fun close()
}

@JsFun("(title, options) => new Notification(title, options)")
private external fun createNotification(title: String, options: JsNotificationOptions): JsNotification

@JsFun("() => ({})")
private external fun createNotificationOptions(): JsNotificationOptions

@JsFun("() => typeof Notification !== 'undefined'")
private external fun isNotificationSupported(): Boolean

@JsFun("() => Notification.permission")
private external fun notificationPermission(): String

@JsFun(
    """
    () => {
      try {
        if (typeof Notification === 'undefined') return;
        if (Notification.permission !== 'default') return;
        Notification.requestPermission();
      } catch (e) {}
    }
    """
)
private external fun requestPermissionIfNeeded()

actual object LocalNotifier {
    private val clickListeners = mutableSetOf<NotificationClickListener>()
    private val pendingClicks = mutableListOf<NotificationPayload>()
    private val activeNotifications = mutableMapOf<Int, JsNotification>()

    actual fun initialize(askPermissionOnStart: Boolean) {
        if (!askPermissionOnStart) return
        requestPermissionIfNeeded()
    }

    actual fun notify(
        id: Int,
        title: String,
        body: String,
        payloadData: NotificationPayload
    ) {
        if (!isNotificationSupported()) return
        requestPermissionIfNeeded()
        if (notificationPermission() != PERMISSION_GRANTED) return
        val options = createNotificationOptions().apply {
            this.body = body
            this.tag = id.toString()
        }
        val notification = createNotification(title, options)
        val payload = payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_DEFAULT)
        notification.onclick = {
            dispatchClick(payload)
            notification.close()
        }
        activeNotifications[id] = notification
    }

    actual fun remove(id: Int) {
        activeNotifications.remove(id)?.close()
    }

    actual fun addClickListener(listener: NotificationClickListener) {
        clickListeners.add(listener)
        if (pendingClicks.isNotEmpty()) {
            val pending = pendingClicks.toList()
            pendingClicks.clear()
            pending.forEach { payload ->
                runCatching { listener(payload) }
            }
        }
    }

    private fun dispatchClick(payload: NotificationPayload) {
        if (clickListeners.isEmpty()) {
            pendingClicks.add(payload)
            return
        }
        clickListeners.forEach { listener ->
            runCatching { listener(payload) }
        }
    }
}

private const val PERMISSION_GRANTED = "granted"
