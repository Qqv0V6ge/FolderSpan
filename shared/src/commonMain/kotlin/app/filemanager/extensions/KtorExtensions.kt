package app.filemanager.extensions

import app.filemanager.data.main.device.Device
import app.filemanager.data.main.device.DeviceType
import app.filemanager.utils.parseBrowser
import app.filemanager.utils.parseDevice
import app.filemanager.utils.parseOperatingSystem
import io.ktor.server.application.*
import io.ktor.server.plugins.*

/**
 * 从ApplicationCall中获取客户端设备信息
 */
fun ApplicationCall.getClientDeviceInfo(): Device? {
    // 获取客户端 IP
    val xForwardedFor = request.headers["X-Forwarded-For"]
    val remoteHost = request.origin.remoteHost
    val clientIp = xForwardedFor?.split(",")?.firstOrNull()?.trim() ?: remoteHost

    // 获取User-Agent
    val userAgent = request.headers["User-Agent"] ?: return null

    // 解析浏览器、操作系统与设备信息
    val browser = parseBrowser(userAgent)
    val os = parseOperatingSystem(userAgent)
    val deviceInfo = parseDevice(userAgent)

    // 确定设备类型
    val deviceType = when {
        userAgent.contains("Android", ignoreCase = true) -> DeviceType.Android
        userAgent.contains("iPhone", ignoreCase = true) || userAgent.contains(
            "iPad",
            ignoreCase = true
        ) -> DeviceType.IOS
        // JVM 客户端（如 Ktor/OkHttp 在桌面/服务器环境）
        (userAgent.contains("ktor", ignoreCase = true) || userAgent.contains("okhttp", ignoreCase = true)) &&
                !userAgent.contains("Android", ignoreCase = true) -> DeviceType.JVM

        else -> DeviceType.JS
    }


    val displayBrowser = browser.takeIf { item ->  item.isNotBlank() && item != "Unknown Browser" }
    val displayOs = os.takeIf { item ->  item.isNotBlank() && item != "Unknown OS" }

    val composedName = buildString {
        if (!displayBrowser.isNullOrBlank()) {
            append(displayBrowser)
        }
        if (displayOs != null) {
            if (isNotEmpty()) append(" - ")
            append(displayOs)
        }
    }.ifBlank { "Unknown" }

    return Device(
        id = clientIp,
        name = composedName,
        pathSeparator = "/",
        host = mutableMapOf(),
        type = deviceType,
        token = ""
    )
}
