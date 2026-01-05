package app.filemanager.notification

import kotlin.js.JsName
import kotlin.js.Promise
import kotlin.js.unsafeCast

@JsName("Notification")
external class JsNotification(
    title: String,
    options: JsNotificationOptions = definedExternally
) {
    var onclick: ((dynamic) -> Unit)?
    fun close()

    companion object {
        fun requestPermission(): Promise<String>
        val permission: String
    }
}

external interface JsNotificationOptions {
    var body: String?
    var data: dynamic
    var tag: String?
}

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
        if (!isSupported()) return
        requestPermissionIfNeeded()
        if (JsNotification.permission != PERMISSION_GRANTED) return
        val options = js("{}").unsafeCast<JsNotificationOptions>().apply {
            this.body = body
            this.data = payloadData
            this.tag = id.toString()
        }
        val notification = JsNotification(title, options)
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

    private fun requestPermissionIfNeeded() {
        if (!isSupported()) return
        if (JsNotification.permission != PERMISSION_DEFAULT) return
        runCatching { JsNotification.requestPermission() }
    }

    private fun isSupported(): Boolean =
        js("typeof Notification !== 'undefined'") as Boolean
}

private const val PERMISSION_GRANTED = "granted"
private const val PERMISSION_DEFAULT = "default"
