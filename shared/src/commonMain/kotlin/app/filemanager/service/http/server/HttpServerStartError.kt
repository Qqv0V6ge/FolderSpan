package app.filemanager.service.http.server

import app.filemanager.notification.LocalNotifier
import app.filemanager.notification.RequestNotificationBundle
import app.filemanager.notification.RequestNotificationDispatcher
import app.filemanager.notification.RequestNotificationFactory
import app.filemanager.ui.state.main.NotificationState
import app.filemanager.ui.state.main.NotificationType
import app.filemanager.utils.LogKit
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

fun Throwable.toServerStartFailureMessage(port: Int): String {
    if (isPortInUseFailure()) {
        return portInUseMessage(port)
    }
    val detail = firstNonBlankMessage()
    return if (detail == null) {
        "服务启动失败，请稍后重试。"
    } else {
        "服务启动失败：$detail"
    }
}

fun portInUseMessage(port: Int): String {
    return "端口 $port 已被占用，请在设置中更换端口后重试，或关闭占用端口的应用。"
}

private fun Throwable.firstNonBlankMessage(): String? {
    return generateSequence(this) { item -> item.cause }
        .mapNotNull { item -> item.message?.trim() }
        .firstOrNull { item -> item.isNotEmpty() }
}

fun Throwable.isPortInUseFailure(): Boolean {
    return generateSequence(this) { item -> item.cause }
        .mapNotNull { item -> item.message?.lowercase() }
        .any { message ->
            "address already in use" in message ||
                "eaddrinuse" in message ||
                "bind failed" in message && "in use" in message ||
                "failed to bind" in message && "in use" in message
        }
}

fun notifyServerPortInUse(serviceName: String, port: Int) {
    postServerStartFailureNotification(serviceName, port, portInUseMessage(port))
}

fun notifyServerStartFailure(serviceName: String, port: Int, error: Throwable) {
    postServerStartFailureNotification(serviceName, port, error.toServerStartFailureMessage(port))
}

private fun postServerStartFailureNotification(serviceName: String, port: Int, message: String) {
    val title = "${serviceName}启动失败"
    val metadata = mapOf(
        "kind" to SERVER_START_FAILURE_NOTIFICATION_KIND,
        "service" to serviceName,
        "port" to port.toString()
    )
    val bundle = RequestNotificationFactory.buildCustomNotification(
        kind = SERVER_START_FAILURE_NOTIFICATION_KIND,
        title = title,
        message = message,
        type = NotificationType.Error,
        category = "服务",
        metadata = metadata
    )

    val postedInApp = runCatching {
        ServerStartFailureInAppNotifier.post(bundle)
    }.onFailure { notifyError ->
        LogKit.w("写入应用内通知失败: ${notifyError.message}")
    }.isSuccess

    if (!postedInApp) {
        runCatching {
            val payload = bundle.systemNotification ?: return@runCatching
            LocalNotifier.notify(
                id = payload.id,
                title = payload.title,
                body = payload.body,
                payloadData = payload.payloadData
            )
        }.onFailure { notifyError ->
            LogKit.w("发送服务启动失败通知失败: ${notifyError.message}")
        }
    }
}

private object ServerStartFailureInAppNotifier : KoinComponent {
    private val notificationState by inject<NotificationState>()

    fun post(bundle: RequestNotificationBundle) {
        RequestNotificationDispatcher.post(notificationState, bundle)
    }
}

private const val SERVER_START_FAILURE_NOTIFICATION_KIND = "server_start_failure"
