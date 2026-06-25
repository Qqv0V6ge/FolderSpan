package app.filemanager.service.webrtc.signaling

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
    val invalidRoomIds: List<String> = items.filterNot { item -> item.roomIdValid }.map { item -> item.roomId }.distinct()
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

    val normalizedHosts = if (hosts.isEmpty()) listOf("") else hosts
    val normalizedRooms = if (rooms.isEmpty()) listOf("") else rooms
    val items = buildList {
        normalizedHosts.forEach { host ->
            normalizedRooms.forEach { room ->
                add(
                    WebRtcRoomEntry(
                        index = size,
                        wssUrl = host,
                        roomId = room
                    )
                )
            }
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
