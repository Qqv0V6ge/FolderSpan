package com.folderspan.security

const val CURRENT_NETWORK_SECURITY_VERSION = 2
const val MINIMUM_NETWORK_SECURITY_VERSION = 2

fun actionableSecureTransportError(error: Throwable): Throwable {
    val detail = buildString {
        append(error::class.simpleName.orEmpty())
        append(' ')
        append(error.message.orEmpty())
    }.lowercase()
    val isTrustFailure = listOf(
        "certificate",
        "certpath",
        "hostname",
        "handshake",
        "pkix",
        "ssl",
        "tls",
        "trust anchor",
        "untrusted",
    ).any(detail::contains)
    if (!isTrustFailure) return error

    return IllegalStateException(
        "HTTPS 证书校验失败。请在设备上核对并信任当前证书指纹后重试；安全连接不会降级为明文 HTTP。",
        error,
    )
}
