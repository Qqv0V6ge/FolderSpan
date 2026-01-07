package app.filemanager.notification

actual object LocalNotifier {
    actual fun initialize(askPermissionOnStart: Boolean) {
        // Kotlin/Wasm does not support JS Notification interop yet; no-op for now.
    }

    actual fun notify(
        id: Int,
        title: String,
        body: String,
        payloadData: NotificationPayload
    ) {
        // no-op
    }

    actual fun remove(id: Int) {
        // no-op
    }

    actual fun addClickListener(listener: NotificationClickListener) {
        // no-op
    }
}
