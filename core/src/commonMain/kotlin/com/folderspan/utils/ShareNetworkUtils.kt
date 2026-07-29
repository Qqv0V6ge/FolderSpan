package com.folderspan.utils

import io.ktor.http.*

data class WebDavBaseUrl(
    val normalizedBaseUrl: String,
    val displayAddress: String,
)

data class ShareNetworkLink(
    val baseUrl: String,
    val password: String?,
    val hostLabel: String,
    val requiresUserReview: Boolean = false,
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

    val withScheme = if (
        trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }

    val fragmentPresent = '#' in withScheme
    val withoutFragment = withScheme.substringBefore('#')
    val parts = withoutFragment.split("?", limit = 2)
    val basePart = parts.firstOrNull()?.trim().orEmpty()
    val schemeSeparator = basePart.indexOf("://")
    if (schemeSeparator <= 0) return null
    val scheme = basePart.substring(0, schemeSeparator).lowercase()
    if (scheme != "http" && scheme != "https") return null
    val authorityWithUserInfo = basePart
        .substring(schemeSeparator + 3)
        .substringBefore('/')
        .trim()
    val userInfoPresent = '@' in authorityWithUserInfo
    val authority = authorityWithUserInfo.substringAfterLast('@')
    if (
        authority.isBlank() ||
        authority.any { it.code < 0x20 || it.code == 0x7f } ||
        '/' in authority ||
        '\\' in authority
    ) {
        return null
    }
    var hostLabel = authority
    if (!hasExplicitNetworkPort(authority) && defaultPort != null) {
        hostLabel = "$authority:$defaultPort"
    }
    val baseUrl = "https://$hostLabel"

    val queryItems = parts.getOrNull(1).orEmpty()
        .split('&')
        .filter(String::isNotBlank)
        .map { item ->
            val name = item.substringBefore('=').decodeURLQueryComponent()
            val value = item.substringAfter('=', "").decodeURLQueryComponent()
            name to value
        }
    val passwordValues = queryItems
        .filter { (name, _) -> name.equals("pwd", ignoreCase = true) }
        .map { (_, value) -> value }
        .filter(String::isNotBlank)
    val password = passwordValues.firstOrNull()
    val hasAmbiguousQuery = queryItems.any { (name, _) -> !name.equals("pwd", ignoreCase = true) }

    return ShareNetworkLink(
        baseUrl = baseUrl,
        password = password,
        hostLabel = hostLabel,
        requiresUserReview = fragmentPresent ||
            userInfoPresent ||
            passwordValues.size > 1 ||
            hasAmbiguousQuery,
    )
}

private fun hasExplicitNetworkPort(authority: String): Boolean {
    if (authority.startsWith("[")) {
        val closingBracket = authority.indexOf(']')
        return closingBracket >= 0 &&
            authority.substring(closingBracket + 1).startsWith(":") &&
            authority.substring(closingBracket + 2).toIntOrNull() != null
    }
    return authority.count { it == ':' } == 1 &&
        authority.substringAfterLast(':').toIntOrNull() != null
}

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
    if (scheme != "http" && scheme != "https") return null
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
