package com.folderspan.service.webui

import com.folderspan.service.mcp.http.isLoopbackHost
import com.folderspan.service.mcp.http.normalizeHostHeader

class WebUiSecurityPolicy(
    private val advertisedHostProvider: () -> Set<String>,
) {
    fun allows(hostHeader: String?, originHeader: String?): Boolean {
        val authority = hostHeader?.trim() ?: return false
        if (authority.any { it in "/\\@?#" } || runCatching { WebUiRuntimeAddress.parse("http://$authority") }.isFailure) return false
        val host = normalizeHostHeader(authority) ?: return false
        val allowedHosts = advertisedHostProvider().mapNotNull(::normalizeHostHeader).toSet()
        if (!isLoopbackHost(host) && host !in allowedHosts) return false
        if (originHeader == null) return true
        val origin = originHeader.trim()
        return "://" in origin && '/' !in origin.substringAfter("://") &&
            runCatching { WebUiRuntimeAddress.parse(origin) }.isSuccess
    }
}

data class WebUiAdvertisedEndpoint(
    val scheme: String,
    val host: String,
    val port: Int,
    val url: String,
    val origin: String,
    val loopback: Boolean,
)

fun webUiAdvertisedHosts(lanAddresses: Iterable<String>): List<String> {
    val loopback = listOf("127.0.0.1", "localhost")
    return (loopback + lanAddresses.map { item -> item.removePrefix("[").removeSuffix("]") })
        .filter(String::isNotBlank)
        .distinct()
}

fun buildWebUiAdvertisedEndpoints(
    hosts: Iterable<String>,
    port: Int,
): List<WebUiAdvertisedEndpoint> {
    val normalized = hosts.map { item -> item.removePrefix("[").removeSuffix("]") }
        .filter(String::isNotBlank)
        .distinct()
    return listOf("https", "http").flatMap { scheme ->
        normalized.map { host ->
            val loopback = isLoopbackHost(host)
            val authorityHost = if (':' in host) "[$host]" else host
            val origin = "$scheme://$authorityHost:$port"
            WebUiAdvertisedEndpoint(
                scheme = scheme,
                host = host,
                port = port,
                url = origin,
                origin = origin,
                loopback = loopback,
            )
        }.sortedBy { endpoint -> if (endpoint.loopback) 0 else 1 }
    }
}
