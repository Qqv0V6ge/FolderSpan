package com.folderspan.service.mcp.http

import com.folderspan.service.mcp.normalizeMcpOrigins
import com.folderspan.service.mcp.isValidMcpOrigin

fun interface McpAllowedHostProvider {
    fun get(): Set<String>
}

class McpHttpSecurityPolicy(
    private val allowedHostProvider: McpAllowedHostProvider,
    private val allowedOriginsProvider: () -> List<String>,
) {
    fun allows(hostHeader: String?, originHeader: String?): Boolean {
        val host = normalizeHostHeader(hostHeader) ?: return false
        val allowedHosts = allowedHostProvider.get().mapNotNull(::normalizeHostHeader).toSet()
        if (!isLoopbackHost(host) && host !in allowedHosts) return false
        val origin = originHeader?.trim()?.trimEnd('/')?.takeIf(String::isNotEmpty) ?: return true
        if (!isValidMcpOrigin(origin)) return false
        val originHost = originHost(origin) ?: return false
        if (isLoopbackHost(originHost)) return true
        return normalizeMcpOrigins(allowedOriginsProvider()).any { allowed -> allowed.equals(origin, ignoreCase = true) }
    }
}

internal fun normalizeHostHeader(value: String?): String? {
    var host = value?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: return null
    if (host.startsWith('[')) {
        val end = host.indexOf(']')
        if (end <= 1) return null
        return host.substring(1, end).substringBefore('%')
    }
    if (host.count { character -> character == ':' } == 1) host = host.substringBefore(':')
    return host.trimEnd('.').substringBefore('%').takeIf(String::isNotEmpty)
}

internal fun isLoopbackHost(host: String): Boolean =
    host == "localhost" || host == "127.0.0.1" || host == "::1" || host.startsWith("127.")

private fun originHost(origin: String): String? {
    val schemeEnd = origin.indexOf("://")
    if (schemeEnd <= 0) return null
    val scheme = origin.substring(0, schemeEnd).lowercase()
    if (scheme != "http" && scheme != "https") return null
    val authority = origin.substring(schemeEnd + 3).substringBefore('/')
    if (authority.contains('@')) return null
    return normalizeHostHeader(authority)
}
