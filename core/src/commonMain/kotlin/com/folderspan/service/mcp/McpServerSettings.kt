package com.folderspan.service.mcp

import com.folderspan.utils.McpSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val DEFAULT_MCP_PORT: Int = 52137

data class McpServerSettings(
    val enabled: Boolean = false,
    val port: Int = DEFAULT_MCP_PORT,
    val allowedOrigins: List<String> = emptyList(),
)

class McpServerSettingsStore(
    private val settings: McpSettings = McpSettings,
) {
    fun read(): McpServerSettings = McpServerSettings(
        enabled = settings.isEnabled(),
        port = settings.getPort(DEFAULT_MCP_PORT).takeIf(::isValidMcpPort) ?: DEFAULT_MCP_PORT,
        allowedOrigins = decodeOrigins(settings.getAllowedOriginsJson()),
    )

    fun write(value: McpServerSettings): McpServerSettings {
        require(isValidMcpPort(value.port)) { "MCP port must be between 1 and 65535" }
        val normalizedOrigins = normalizeMcpOrigins(value.allowedOrigins)
        require(normalizedOrigins.all(::isValidMcpOrigin)) { "MCP origins must use http(s)://host[:port]" }
        val normalized = value.copy(allowedOrigins = normalizedOrigins)
        settings.putEnabled(normalized.enabled)
        settings.putPort(normalized.port)
        settings.putAllowedOriginsJson(Json.encodeToString(normalized.allowedOrigins))
        return normalized
    }

    private fun decodeOrigins(value: String): List<String> = runCatching {
        normalizeMcpOrigins(Json.decodeFromString<List<String>>(value))
    }.getOrDefault(emptyList())
}

fun isValidMcpPort(port: Int): Boolean = port in 1..65535

fun isValidMcpOrigin(value: String): Boolean {
    val origin = value.trim().trimEnd('/')
    val schemeEnd = origin.indexOf("://")
    if (schemeEnd <= 0) return false
    val scheme = origin.substring(0, schemeEnd).lowercase()
    if (scheme != "http" && scheme != "https") return false
    val authority = origin.substring(schemeEnd + 3)
    if (authority.isBlank() || authority.any(Char::isWhitespace)) return false
    if (authority.any { item -> item == '/' || item == '?' || item == '#' || item == '@' }) return false
    val hostText: String
    val portText = when {
        authority.startsWith('[') -> {
            val bracket = authority.indexOf(']')
            if (bracket <= 1) return false
            hostText = authority.substring(1, bracket)
            val suffix = authority.substring(bracket + 1)
            when {
                suffix.isEmpty() -> null
                suffix.startsWith(':') -> suffix.drop(1)
                else -> return false
            }
        }
        authority.count { item -> item == ':' } > 1 -> return false
        ':' in authority -> {
            hostText = authority.substringBeforeLast(':')
            authority.substringAfterLast(':')
        }
        else -> {
            hostText = authority
            null
        }
    }
    return hostText.isNotBlank() && (portText == null || portText.toIntOrNull()?.let(::isValidMcpPort) == true)
}

fun normalizeMcpOrigins(origins: Iterable<String>): List<String> = origins
    .map(String::trim)
    .filter(String::isNotEmpty)
    .map { origin -> origin.trimEnd('/') }
    .distinctBy(String::lowercase)
    .sortedBy(String::lowercase)
