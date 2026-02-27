package app.filemanager.service.http.server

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
        return "端口 $port 已被占用，请在设置中更换端口后重试。"
    }
    val detail = firstNonBlankMessage()
    return if (detail == null) {
        "服务启动失败，请稍后重试。"
    } else {
        "服务启动失败：$detail"
    }
}

private fun Throwable.isPortInUseError(): Boolean {
    val messages = generateSequence(this) { item -> item.cause }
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
