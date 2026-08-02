package com.folderspan.service.webrtc.signaling

import com.folderspan.utils.secureRandomBytes
import kotlin.io.encoding.Base64

fun generateRoomId(): String {
    return Base64.UrlSafe.encode(secureRandomBytes(32)).trimEnd('=')
}

fun isValidRoomId(roomId: String): Boolean {
    val cleaned = roomId.trim()
    if (cleaned.isEmpty()) return false
    if (!cleaned.all { it.isBase64UrlChar() || it == '=' }) return false
    val normalized = if (cleaned.length % 4 == 0) {
        cleaned
    } else {
        cleaned.padEnd(((cleaned.length + 3) / 4) * 4, '=')
    }
    return runCatching { Base64.UrlSafe.decode(normalized).size == 32 }.getOrDefault(false)
}

private fun Char.isBase64UrlChar(): Boolean {
    return this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9' || this == '-' || this == '_'
}
