package app.filemanager.signaling

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

private val configJson = Json { ignoreUnknownKeys = true }

internal data class SignalingConfig(
    val host: String,
    val port: Int,
    val tls: TlsConfig?,
    val limits: LimitsConfig,
    val heartbeat: HeartbeatConfig,
) {
    companion object {
        fun load(path: Path = Paths.get("server/config.json")): SignalingConfig {
            val configPath = resolveConfigPath(path)
            val content = try {
                Files.readString(configPath)
            } catch (e: Exception) {
                throw IllegalStateException("Failed to read config file: $configPath", e)
            }
            val root = configJson.parseToJsonElement(content).jsonObject
            val tlsObject = root.optionalObject("tls")
            val limitsObject = root.requireObject("limits")
            val heartbeatObject = root.requireObject("heartbeat")

            val configDir = configPath.parent ?: Paths.get(".")
            val tlsEnabled = tlsObject?.optionalBoolean("enabled") ?: (tlsObject != null)

            return SignalingConfig(
                host = root.requireString("host"),
                port = root.requireInt("port"),
                tls = if (tlsEnabled) {
                    val tlsConfig = tlsObject ?: error("Missing tls config")
                    TlsConfig(
                        keystorePath = configDir.resolve(tlsConfig.requireString("keystorePath")).normalize(),
                        keystorePassword = tlsConfig.requireString("keystorePassword"),
                        privateKeyPassword = tlsConfig.optionalString("privateKeyPassword")
                    )
                } else {
                    null
                },
                limits = LimitsConfig(
                    roomMaxMembers = limitsObject.requireInt("roomMaxMembers"),
                    roomIdleTimeoutMs = limitsObject.requireLong("roomIdleTimeoutMs"),
                    messageMaxBytes = limitsObject.requireLong("messageMaxBytes"),
                    rateLimitPerSecond = limitsObject.requireInt("rateLimitPerSecond")
                ),
                heartbeat = HeartbeatConfig(
                    pingIntervalMs = heartbeatObject.requireLong("pingIntervalMs"),
                    timeoutMs = heartbeatObject.requireLong("timeoutMs")
                )
            ).also { it.validate() }
        }

        private fun resolveConfigPath(path: Path): Path {
            val candidates = listOf(path, Paths.get(path.fileName.toString()))
                .map { it.toAbsolutePath().normalize() }
            val existing = candidates.firstOrNull { Files.exists(it) }
            if (existing != null) {
                return existing
            }
            val attempted = candidates.joinToString(", ")
            throw IllegalStateException("Failed to read config file. Tried: $attempted")
        }
    }

    private fun validate() {
        require(port in 1..65535) { "port must be in 1..65535" }
        require(limits.roomMaxMembers > 0) { "roomMaxMembers must be > 0" }
        require(limits.roomIdleTimeoutMs >= 0) { "roomIdleTimeoutMs must be >= 0" }
        require(limits.messageMaxBytes > 0) { "messageMaxBytes must be > 0" }
        require(limits.rateLimitPerSecond > 0) { "rateLimitPerSecond must be > 0" }
        require(heartbeat.pingIntervalMs > 0) { "pingIntervalMs must be > 0" }
        require(heartbeat.timeoutMs > 0) { "timeoutMs must be > 0" }
    }
}

internal data class TlsConfig(
    val keystorePath: Path,
    val keystorePassword: String,
    val privateKeyPassword: String?,
)

internal data class LimitsConfig(
    val roomMaxMembers: Int,
    val roomIdleTimeoutMs: Long,
    val messageMaxBytes: Long,
    val rateLimitPerSecond: Int,
)

internal data class HeartbeatConfig(
    val pingIntervalMs: Long,
    val timeoutMs: Long,
)

private fun JsonObject.requireString(key: String): String {
    val value = get(key)?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    require(value.isNotEmpty()) { "Missing or empty string: $key" }
    return value
}

private fun JsonObject.optionalString(key: String): String? {
    return get(key)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
}

private fun JsonObject.requireInt(key: String): Int {
    val value = get(key)?.jsonPrimitive?.intOrNull
    require(value != null) { "Missing or invalid int: $key" }
    return value
}

private fun JsonObject.requireLong(key: String): Long {
    val value = get(key)?.jsonPrimitive?.longOrNull
    require(value != null) { "Missing or invalid long: $key" }
    return value
}

private fun JsonObject.requireObject(key: String): JsonObject {
    val element: JsonElement = get(key) ?: error("Missing object: $key")
    return element.jsonObject
}

private fun JsonObject.optionalObject(key: String): JsonObject? {
    return get(key)?.jsonObject
}

private fun JsonObject.optionalBoolean(key: String): Boolean? {
    return get(key)?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()?.let { raw ->
        when (raw) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }
}

private val JsonPrimitive.intOrNull: Int?
    get() = contentOrNull?.toIntOrNull()

private val JsonPrimitive.longOrNull: Long?
    get() = contentOrNull?.toLongOrNull()
