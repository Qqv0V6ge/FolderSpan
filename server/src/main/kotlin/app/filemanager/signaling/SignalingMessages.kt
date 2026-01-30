package app.filemanager.signaling

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.client.HttpRouteClientManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64

internal object SignalingJson {
    val json = Json { encodeDefaults = false; ignoreUnknownKeys = true }

    fun parseMessage(text: String): IncomingMessage {
        val element = json.parseToJsonElement(text)
        val obj = element.jsonObject
        val type = obj.requireString("type")
        val roomId = obj.optionalString("roomId")
        val from = obj["from"]?.let { parseDevice(it) }
        val to = obj["to"]?.let { parseDevice(it) }
        val ts = obj["ts"]?.jsonPrimitive?.longOrNull
        return IncomingMessage(type = type, roomId = roomId, from = from, to = to, ts = ts, raw = obj, rawText = text)
    }

    fun buildJoined(roomId: String, self: SocketDevice, peers: List<SocketDevice>): String {
        return json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("type", "joined")
                put("roomId", roomId)
                put("from", deviceToJson(self))
                put("ts", nowMs())
                put(
                    "peers",
                    buildJsonArray {
                        peers.forEach { add(deviceToJson(it)) }
                    }
                )
            }
        )
    }

    fun buildPeerJoined(roomId: String, peer: SocketDevice): String {
        return json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("type", "peer-joined")
                put("roomId", roomId)
                put("from", deviceToJson(peer))
                put("ts", nowMs())
            }
        )
    }

    fun buildPeerLeft(roomId: String, peer: SocketDevice): String {
        return json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("type", "peer-left")
                put("roomId", roomId)
                put("from", deviceToJson(peer))
                put("ts", nowMs())
            }
        )
    }

    fun buildPong(roomId: String? = null): String {
        return json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("type", "pong")
                roomId?.let { put("roomId", it) }
                put("ts", nowMs())
            }
        )
    }

    fun buildError(roomId: String?, code: String, message: String): String {
        return json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("type", "error")
                roomId?.let { put("roomId", it) }
                put("code", code)
                put("message", message)
                put("ts", nowMs())
            }
        )
    }

    private fun deviceToJson(device: SocketDevice): JsonObject {
        return buildJsonObject {
            put("id", device.id)
            put("name", device.name)
            put("pathSeparator", device.pathSeparator)
            put("host", device.host)
            put("port", device.port)
            put("type", device.type.name)
            put("connectType", device.connectType.name)
        }
    }

    private fun parseDevice(element: JsonElement): SocketDevice? {
        val obj = element.jsonObject
        val id = obj.requireString("id")
        val name = obj.optionalString("name") ?: ""
        val pathSeparator = obj.optionalString("pathSeparator") ?: "/"
        val host = obj.optionalString("host") ?: ""
        val port = obj["port"]?.jsonPrimitive?.intOrNull ?: HttpRouteClientManager.PORT
        val type = obj.optionalString("type")?.let { parseDeviceType(it) } ?: DeviceType.JVM
        val connectType = obj.optionalString("connectType")?.let { parseConnectType(it) } ?: ConnectType.New

        return SocketDevice(
            id = id,
            name = name,
            pathSeparator = pathSeparator,
            host = host,
            port = port,
            type = type,
            connectType = connectType
        )
    }
}

internal data class IncomingMessage(
    val type: String,
    val roomId: String?,
    val from: SocketDevice?,
    val to: SocketDevice?,
    val ts: Long?,
    val raw: JsonObject,
    val rawText: String
)

internal fun isValidRoomId(roomId: String): Boolean {
    val cleaned = roomId.trim()
    if (cleaned.isEmpty()) return false
    if (!cleaned.all { it.isBase64UrlChar() || it == '=' }) return false
    return try {
        val normalized = if (cleaned.length % 4 == 0) cleaned else cleaned.padEnd(((cleaned.length + 3) / 4) * 4, '=')
        val bytes = Base64.getUrlDecoder().decode(normalized)
        bytes.size == 32
    } catch (_: Exception) {
        false
    }
}

private fun Char.isBase64UrlChar(): Boolean {
    return this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9' || this == '-' || this == '_'
}

private fun JsonObject.requireString(key: String): String {
    val value = get(key)?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    require(value.isNotEmpty()) { "Missing or empty string: $key" }
    return value
}

private fun JsonObject.optionalString(key: String): String? {
    return get(key)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
}

private val JsonPrimitive.intOrNull: Int?
    get() = contentOrNull?.toIntOrNull()

private val JsonPrimitive.longOrNull: Long?
    get() = contentOrNull?.toLongOrNull()

private fun nowMs(): Long = System.currentTimeMillis()

private fun parseDeviceType(value: String): DeviceType {
    return DeviceType.values().firstOrNull { it.name.equals(value, ignoreCase = true) } ?: DeviceType.JVM
}

private fun parseConnectType(value: String): ConnectType {
    return ConnectType.values().firstOrNull { it.name.equals(value, ignoreCase = true) } ?: ConnectType.New
}
