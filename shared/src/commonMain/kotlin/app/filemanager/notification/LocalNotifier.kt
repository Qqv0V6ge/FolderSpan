package app.filemanager.notification

typealias NotificationPayload = Map<String, String>
typealias NotificationClickListener = (NotificationPayload) -> Unit

expect object LocalNotifier {
    fun initialize(askPermissionOnStart: Boolean = true)

    fun notify(
        id: Int,
        title: String,
        body: String,
        payloadData: NotificationPayload = emptyMap()
    ): Boolean

    fun remove(id: Int)

    fun addClickListener(listener: NotificationClickListener)
}
