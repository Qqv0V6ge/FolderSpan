package com.folderspan.utils

import io.ktor.http.*

data class WebDavBaseUrl(
    val normalizedBaseUrl: String,
    val displayAddress: String,
)

data class ShareNetworkLink(
    val baseUrl: String,
    val hostLabel: String,
)

data class NetworkAddress(
    val normalizedHost: String,
    val displayAddress: String,
    val hostLabel: String,
)

data class SmbNetworkAddress(
    val normalizedHost: String,
    val displayAddress: String,
    val hostLabel: String,
    val shareName: String,
)

fun parseShareNetworkLink(input: String, defaultPort: Int? = null): ShareNetworkLink? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    if ('?' in trimmed || '#' in trimmed) return null

    val schemeSeparator = trimmed.indexOf("://")
    if (schemeSeparator <= 0) return null
    val scheme = trimmed.substring(0, schemeSeparator).lowercase()
    if (scheme != "https") return null
    val remainder = trimmed.substring(schemeSeparator + 3)
    val authority = remainder.substringBefore('/')
    val path = remainder.substring(authority.length)
    if (
        authority.isBlank() ||
        authority != authority.trim() ||
        '@' in authority ||
        authority.any { it.code < 0x20 || it.code == 0x7f } ||
        '/' in authority ||
        '\\' in authority ||
        (path.isNotEmpty() && path != "/")
    ) {
        return null
    }
    val hostLabel = normalizeShareAuthority(authority, defaultPort) ?: return null
    val baseUrl = "https://$hostLabel"

    return ShareNetworkLink(
        baseUrl = baseUrl,
        hostLabel = hostLabel,
    )
}

private fun normalizeShareAuthority(authority: String, defaultPort: Int?): String? {
    val fallbackPort = defaultPort?.takeIf(::isValidNetworkPort)
    if (defaultPort != null && fallbackPort == null) return null

    val host: String
    val explicitPort: Int?
    if (authority.startsWith("[")) {
        val closingBracket = authority.indexOf(']')
        if (closingBracket <= 1) return null
        val address = authority.substring(1, closingBracket)
        if (
            ':' !in address ||
            address.any { it.isWhitespace() || it in "[]/?#@\\" }
        ) {
            return null
        }
        host = authority.substring(0, closingBracket + 1)
        val suffix = authority.substring(closingBracket + 1)
        explicitPort = when {
            suffix.isEmpty() -> null
            !suffix.startsWith(':') -> return null
            else -> suffix.substring(1).toIntOrNull()?.takeIf(::isValidNetworkPort) ?: return null
        }
    } else {
        if (authority.any { it.isWhitespace() || it in "[]/?#@\\" }) return null
        if (authority.count { it == ':' } > 1) return null
        val separator = authority.lastIndexOf(':')
        host = if (separator >= 0) authority.substring(0, separator) else authority
        if (host.isBlank()) return null
        explicitPort = if (separator >= 0) {
            authority.substring(separator + 1).toIntOrNull()?.takeIf(::isValidNetworkPort) ?: return null
        } else {
            null
        }
    }

    val port = explicitPort ?: fallbackPort
    return if (port == null) host else "$host:$port"
}

private fun isValidNetworkPort(port: Int): Boolean = port in 1..65535

fun parseNetworkAddress(input: String, defaultPort: Int? = null): NetworkAddress? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null

    val withoutFragment = trimmed.substringBefore("#")
    val withoutQuery = withoutFragment.substringBefore("?")

    val uncPrefix = "\\\\"
    if (withoutQuery.startsWith(uncPrefix)) {
        val hostPart = withoutQuery.removePrefix(uncPrefix)
            .substringBefore("\\")
            .substringBefore("/")
        val normalized = normalizeHostPort(hostPart, defaultPort) ?: return null
        return NetworkAddress(
            normalizedHost = normalized,
            displayAddress = normalized,
            hostLabel = normalized,
        )
    }

    val schemeIndex = withoutQuery.indexOf("://")
    if (schemeIndex > 0) {
        val scheme = withoutQuery.substring(0, schemeIndex)
        val remainder = withoutQuery.substring(schemeIndex + 3)
        val hostPart = remainder.substringBefore("/").substringBefore("\\")
        val normalized = normalizeHostPort(hostPart, defaultPort) ?: return null
        return NetworkAddress(
            normalizedHost = normalized,
            displayAddress = "$scheme://$normalized",
            hostLabel = normalized,
        )
    }

    val hostPart = withoutQuery.substringBefore("/").substringBefore("\\")
    val normalized = normalizeHostPort(hostPart, defaultPort) ?: return null
    return NetworkAddress(
        normalizedHost = normalized,
        displayAddress = normalized,
        hostLabel = normalized,
    )
}

fun parseSmbAddress(input: String, defaultPort: Int? = null): SmbNetworkAddress? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null

    val withoutFragment = trimmed.substringBefore("#")
    val withoutQuery = withoutFragment.substringBefore("?")

    val uncPrefix = "\\\\"
    if (withoutQuery.startsWith(uncPrefix)) {
        val remainder = withoutQuery.removePrefix(uncPrefix)
        val parts = remainder.split('\\', '/', limit = 3)
        val hostPart = parts.getOrNull(0).orEmpty()
        val shareName = parts.getOrNull(1).orEmpty().trim()
        val normalized = normalizeHostPort(hostPart, defaultPort) ?: return null
        return SmbNetworkAddress(
            normalizedHost = normalized,
            displayAddress = listOf(normalized, shareName).filter { item -> item.isNotBlank() }.joinToString("\\"),
            hostLabel = normalized,
            shareName = shareName,
        )
    }

    val schemeIndex = withoutQuery.indexOf("://")
    if (schemeIndex > 0) {
        val scheme = withoutQuery.substring(0, schemeIndex)
        val remainder = withoutQuery.substring(schemeIndex + 3)
        val hostPart = remainder.substringBefore("/").substringBefore("\\")
        val pathPart = remainder.substringAfter(hostPart, "")
        val shareName = pathPart.trim('/', '\\')
            .substringBefore("/")
            .substringBefore("\\")
            .trim()
        val normalized = normalizeHostPort(hostPart, defaultPort) ?: return null
        val shareSuffix = shareName.takeIf { item -> item.isNotBlank() }?.let { item -> "/$item" }.orEmpty()
        return SmbNetworkAddress(
            normalizedHost = normalized,
            displayAddress = "$scheme://$normalized$shareSuffix",
            hostLabel = normalized,
            shareName = shareName,
        )
    }

    val hostPart = withoutQuery.substringBefore("/").substringBefore("\\")
    val pathPart = withoutQuery.substringAfter(hostPart, "")
    val shareName = pathPart.trim('/', '\\')
        .substringBefore("/")
        .substringBefore("\\")
        .trim()
    val normalized = normalizeHostPort(hostPart, defaultPort) ?: return null
    val shareSuffix = shareName.takeIf { item -> item.isNotBlank() }?.let { item -> "/$item" }.orEmpty()
    return SmbNetworkAddress(
        normalizedHost = normalized,
        displayAddress = "$normalized$shareSuffix",
        hostLabel = normalized,
        shareName = shareName,
    )
}

fun parseWebDavBaseUrl(input: String): WebDavBaseUrl? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val url = runCatching { Url(trimmed) }.getOrNull() ?: return null
    val scheme = url.protocol.name.lowercase()
    if (scheme != "https") return null
    val normalized = url.toString().trimEnd('/')
    return WebDavBaseUrl(
        normalizedBaseUrl = normalized,
        displayAddress = normalized,
    )
}

private fun normalizeHostPort(hostPart: String, defaultPort: Int? = null): String? {
    val trimmedHost = hostPart.trim()
    if (trimmedHost.isEmpty()) return null

    val invalidPort = hasInvalidPortSuffix(trimmedHost)
    if (invalidPort) return null

    val parsed = NetworkHostUtils.splitHostPort(trimmedHost)
    val resolvedPort = parsed.port ?: defaultPort
    return NetworkHostUtils.combineHostPort(parsed.host, resolvedPort)
}

private fun hasInvalidPortSuffix(value: String): Boolean {
    if (value.startsWith("[")) {
        val end = value.indexOf(']')
        if (end < 0) return false
        val portPart = if (end + 1 < value.length && value[end + 1] == ':') {
            value.substring(end + 2)
        } else {
            ""
        }
        return portPart.isNotEmpty() && portPart.toIntOrNull() == null
    }
    val lastColon = value.lastIndexOf(':')
    if (lastColon <= 0) return false
    val isIpv6 = value.count { it == ':' } > 1
    if (isIpv6) return false
    val portPart = value.substring(lastColon + 1)
    return portPart.isNotEmpty() && portPart.toIntOrNull() == null
}
