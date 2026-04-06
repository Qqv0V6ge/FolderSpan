package app.filemanager.service.webrtc

private val webRtcConfigValueSeparatorRegex = Regex("[,;\\n\\r]+")

data class WebRtcRoomEntry(
    val index: Int,
    val wssUrl: String,
    val roomId: String
) {
    val entryKey: String = buildEntryKey(wssUrl = wssUrl, roomId = roomId)
    val roomIdValid: Boolean = roomId.isBlank() || isValidRoomId(roomId)
}

data class WebRtcRoomEntries(
    val items: List<WebRtcRoomEntry>,
    val hostCount: Int,
    val roomCount: Int,
    val pairingError: String? = null
) {
    val hasMultipleHosts: Boolean = hostCount > 1
    val hasMultipleRooms: Boolean = roomCount > 1
    val allRoomIdsValid: Boolean = items.all { item -> item.roomIdValid }
    val invalidRoomIds: List<String> = items.filterNot { item -> item.roomIdValid }.map { item -> item.roomId }
}

fun parseWebRtcConfigValues(raw: String): List<String> {
    return raw
        .split(webRtcConfigValueSeparatorRegex)
        .map { item -> item.trim() }
        .filter { item -> item.isNotEmpty() }
}

fun appendWebRtcConfigValue(raw: String, value: String): String {
    val normalizedValue = value.trim()
    if (normalizedValue.isBlank()) {
        return raw
    }

    val mergedValues = parseWebRtcConfigValues(raw).toMutableList()
    if (normalizedValue !in mergedValues) {
        mergedValues += normalizedValue
    }
    return mergedValues.joinToString(", ")
}

fun parseWebRtcRoomEntries(wssUrl: String, roomId: String): WebRtcRoomEntries {
    val hosts = parseWebRtcConfigValues(wssUrl)
    val rooms = parseWebRtcConfigValues(roomId)
    if (hosts.isEmpty() && rooms.isEmpty()) {
        return WebRtcRoomEntries(
            items = emptyList(),
            hostCount = 0,
            roomCount = 0
        )
    }

    if (hosts.size > 1 && rooms.size > 1 && hosts.size != rooms.size) {
        return WebRtcRoomEntries(
            items = emptyList(),
            hostCount = hosts.size,
            roomCount = rooms.size,
            pairingError = "多个 Server 与多个 Room ID 数量不一致，请保持一一对应，或仅将其中一项配置为多个值。"
        )
    }

    val itemCount = maxOf(hosts.size.coerceAtLeast(1), rooms.size.coerceAtLeast(1))
    val items = buildList {
        repeat(itemCount) { index ->
            add(
                WebRtcRoomEntry(
                    index = index,
                    wssUrl = when {
                        hosts.isEmpty() -> ""
                        hosts.size == 1 -> hosts.first()
                        else -> hosts[index]
                    },
                    roomId = when {
                        rooms.isEmpty() -> ""
                        rooms.size == 1 -> rooms.first()
                        else -> rooms[index]
                    }
                )
            )
        }
    }.distinctBy { item -> item.entryKey }

    return WebRtcRoomEntries(
        items = items,
        hostCount = hosts.size,
        roomCount = rooms.size
    )
}

fun buildEntryKey(wssUrl: String, roomId: String): String {
    return "$wssUrl::$roomId"
}
