package app.filemanager.extensions

import app.filemanager.data.main.Device
import app.filemanager.data.main.DeviceType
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


    val displayBrowser = browser.takeIf { it.isNotBlank() && it != "Unknown Browser" }
    val displayOs = os.takeIf { it.isNotBlank() && it != "Unknown OS" }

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

/**
 * 解析浏览器信息
 */
private fun parseBrowser(userAgent: String): String {
    // 终端/工具
    if (userAgent.contains("curl", ignoreCase = true)) return extractVersion(userAgent, "curl/([\\d.]+)", "Curl")
    if (userAgent.contains("Wget", ignoreCase = true)) return extractVersion(userAgent, "Wget/([\\d.]+)", "Wget")
    if (userAgent.contains("PostmanRuntime", ignoreCase = true)) return extractVersion(
        userAgent,
        "PostmanRuntime/([\\d.]+)",
        "Postman"
    )

    // iOS 上的浏览器标识（基于 Safari 内核）
    if (userAgent.contains("CriOS/", ignoreCase = true)) return extractVersion(
        userAgent,
        "CriOS/([\\d.]+)",
        "Chrome iOS"
    )
    if (userAgent.contains("EdgiOS/", ignoreCase = true)) return extractVersion(
        userAgent,
        "EdgiOS/([\\d.]+)",
        "Edge iOS"
    )
    if (userAgent.contains("FxiOS/", ignoreCase = true)) return extractVersion(
        userAgent,
        "FxiOS/([\\d.]+)",
        "Firefox iOS"
    )
    if (userAgent.contains("OPiOS/", ignoreCase = true)) return extractVersion(
        userAgent,
        "OPiOS/([\\d.]+)",
        "Opera iOS"
    )

    return when {
        // Android/桌面常见浏览器
        userAgent.contains("Firefox/", ignoreCase = true) -> extractVersion(userAgent, "Firefox/([\\d.]+)", "Firefox")
        userAgent.contains("EdgA/", ignoreCase = true) -> extractVersion(userAgent, "EdgA/([\\d.]+)", "Edge Android")
        userAgent.contains("Edg/", ignoreCase = true) -> extractVersion(userAgent, "Edg/([\\d.]+)", "Edge")
        userAgent.contains("OPR/", ignoreCase = true) || userAgent.contains("Opera/", ignoreCase = true) ->
            extractVersion(userAgent, "(?:OPR|Opera)/([\\d.]+)", "Opera")

        userAgent.contains("Vivaldi/", ignoreCase = true) -> extractVersion(userAgent, "Vivaldi/([\\d.]+)", "Vivaldi")
        userAgent.contains("SamsungBrowser/", ignoreCase = true) -> extractVersion(
            userAgent,
            "SamsungBrowser/([\\d.]+)",
            "Samsung Internet"
        )

        userAgent.contains("Chrome/", ignoreCase = true) -> extractVersion(userAgent, "Chrome/([\\d.]+)", "Chrome")

        // Safari（排除 Chrome/Chromium 情况）
        userAgent.contains("Safari/", ignoreCase = true) && !userAgent.contains("Chrome", ignoreCase = true) ->
            extractVersion(userAgent, "Version/([\\d.]+)", "Safari")

        // IE
        userAgent.contains("MSIE", ignoreCase = true) || userAgent.contains("Trident/", ignoreCase = true) -> {
            if (userAgent.contains("MSIE", ignoreCase = true)) {
                extractVersion(userAgent, "MSIE ([\\d.]+)", "Internet Explorer")
            } else {
                "Internet Explorer 11.0"
            }
        }

        else -> "Unknown Browser"
    }
}

private fun extractVersion(ua: String, pattern: String, name: String): String {
    val regex = pattern.toRegex()
    val match = regex.find(ua)
    val version = match?.groupValues?.getOrNull(1)
    return if (version.isNullOrBlank()) name else "$name $version"
}

/**
 * 解析操作系统信息
 */
private fun parseOperatingSystem(userAgent: String): String {
    return when {
        // 移动操作系统
        userAgent.contains("Android", ignoreCase = true) -> {
            val version = "Android ([\\d.]+)".toRegex().find(userAgent)?.groupValues?.getOrNull(1)
            "Android ${version ?: ""}".trim()
        }

        // iOS 与 iPadOS：兼容多种写法
        userAgent.contains("iPhone", ignoreCase = true) || userAgent.contains("CPU iPhone OS", ignoreCase = true) -> {
            val v = "(?:iPhone OS|CPU iPhone OS) ([\\d_]+)".toRegex().find(userAgent)?.groupValues?.getOrNull(1)
            "iOS ${v?.replace('_', '.') ?: ""}".trim()
        }

        userAgent.contains("iPad", ignoreCase = true) || userAgent.contains("CPU OS", ignoreCase = true) -> {
            val v = "(?:CPU OS|iPad OS) ([\\d_]+)".toRegex().find(userAgent)?.groupValues?.getOrNull(1)
            "iPadOS ${v?.replace('_', '.') ?: ""}".trim()
        }

        // 桌面操作系统
        userAgent.contains("Windows NT", ignoreCase = true) -> {
            val version = "Windows NT ([\\d.]+)".toRegex().find(userAgent)?.groupValues?.getOrNull(1)
            when (version) {
                "10.0" -> "Windows 10/11"
                "6.3" -> "Windows 8.1"
                "6.2" -> "Windows 8"
                "6.1" -> "Windows 7"
                "6.0" -> "Windows Vista"
                "5.2" -> "Windows XP x64"
                "5.1" -> "Windows XP"
                else -> "Windows ${version ?: ""}".trim()
            }
        }

        userAgent.contains("CrOS", ignoreCase = true) -> {
            val v = "CrOS [^ ]+ ([\\d.]+)".toRegex().find(userAgent)?.groupValues?.getOrNull(1)
            "ChromeOS ${v ?: ""}".trim()
        }

        userAgent.contains("Mac OS X", ignoreCase = true) -> {
            val v = "Mac OS X ([\\d_\\.]+)".toRegex().find(userAgent)?.groupValues?.getOrNull(1)
            "macOS ${v?.replace('_', '.') ?: ""}".trim()
        }

        userAgent.contains("Linux", ignoreCase = true) -> {
            when {
                userAgent.contains("Ubuntu", ignoreCase = true) -> "Ubuntu Linux"
                userAgent.contains("Fedora", ignoreCase = true) -> "Fedora Linux"
                userAgent.contains("Arch", ignoreCase = true) -> "Arch Linux"
                else -> "Linux"
            }
        }

        else -> {
            "Unknown OS"
        }
    }
}

/**
 * 解析设备信息
 */
private fun parseDevice(userAgent: String): String {
    return when {
        // 机器人/脚本
        userAgent.contains("bot", ignoreCase = true) -> "Bot"
        userAgent.contains("curl", ignoreCase = true) || userAgent.contains("Wget", ignoreCase = true) -> "CLI"

        // 移动设备
        userAgent.contains("iPhone", ignoreCase = true) -> "iPhone"
        userAgent.contains("iPad", ignoreCase = true) -> "iPad"
        userAgent.contains("Android", ignoreCase = true) -> if (userAgent.contains(
                "Mobile",
                ignoreCase = true
            )
        ) "Android Mobile" else "Android Tablet"

        // 桌面设备
        userAgent.contains("Windows", ignoreCase = true) -> "Windows PC"
        userAgent.contains("Macintosh", ignoreCase = true) || userAgent.contains("Mac OS X", ignoreCase = true) -> "Mac"
        userAgent.contains("CrOS", ignoreCase = true) -> "Chromebook"
        userAgent.contains("Linux", ignoreCase = true) -> "Linux PC"

        else -> "Unknown"
    }
}
