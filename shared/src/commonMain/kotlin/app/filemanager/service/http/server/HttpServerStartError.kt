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

private val portInUseHints = listOf(
    "address already in use",
    "eaddrinuse",
    "bind failed",
    "port is in use",
    "port already in use",
    "端口被占用"
)

fun Throwable.toServerStartFailureMessage(port: Int): String {
    if (isPortInUseError()) {
        return "端口 $port 已被占用，请在设置中更换端口后重试，或关闭占用端口的应用。"
    }
    val detail = firstNonBlankMessage()
    return if (detail == null) {
        "服务启动失败，请稍后重试。"
    } else {
        "服务启动失败：$detail"
    }
}

fun Throwable.isPortInUseError(): Boolean {
    val chain = generateSequence(this) { item -> item.cause }.toList()
    val signatures = chain.map { item -> item.toString().lowercase() }
    if (signatures.any { signature ->
            ("addressalreadyinuseexception" in signature) ||
                ("bindexception" in signature) ||
                ("eaddrinuse" in signature)
        }) {
        return true
    }

    val messages = chain.asSequence()
        .mapNotNull { item -> item.message }
        .map { message -> message.lowercase() }
    return messages.any { message ->
        portInUseHints.any { hint -> hint in message } ||
            (("bind" in message) && ("in use" in message))
    }
}

private fun Throwable.firstNonBlankMessage(): String? {
    return generateSequence(this) { item -> item.cause }
        .mapNotNull { item -> item.message?.trim() }
        .firstOrNull { item -> item.isNotEmpty() }
}

fun notifyServerStartFailure(serviceName: String, port: Int, error: Throwable) {
    val message = error.toServerStartFailureMessage(port)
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
