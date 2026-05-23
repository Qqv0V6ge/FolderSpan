package app.filemanager.service.http.server

import app.filemanager.service.http.tls.normalizeTlsFingerprintSha256
import app.filemanager.utils.NetworkHostUtils

const val LINK_SHARE_HTTPS_DIRECT_QUERY = "fm_https_direct"
const val LINK_SHARE_HTTPS_CONSENT_COOKIE = "FileManagerLinkShareHttpsConsent"

data class LinkSharePageConfig(
    val httpBaseUrl: String,
    val httpsBaseUrl: String?,
    val tlsFingerprintSha256: String,
    val httpsConsentKey: String,
    val httpsConsentCookie: String = LINK_SHARE_HTTPS_CONSENT_COOKIE,
    val directHttpsOpen: Boolean = false,
) {
    val httpsAvailable: Boolean
        get() = !httpsBaseUrl.isNullOrBlank() && httpsConsentKey.isNotBlank()
}

fun defaultLinkShareHttpsPort(httpPort: Int): Int? {
    return when (httpPort) {
        in 1..65534 -> httpPort + 1
        65535 -> 65534
        else -> null
    }
}

fun buildLinkShareBaseUrl(scheme: String, host: String, port: Int): String {
    return "$scheme://${NetworkHostUtils.combineHostPort(host, port)}"
}

fun buildLinkShareHttpsConsentKey(
    host: String,
    httpPort: Int,
    httpsPort: Int,
    tlsFingerprintSha256: String,
): String {
    val fingerprint = normalizeTlsFingerprintSha256(tlsFingerprintSha256)
    if (host.isBlank() || httpPort !in 1..65535 || httpsPort !in 1..65535 || fingerprint.isBlank()) {
        return ""
    }
    return listOf(
        "v1",
        host.trim().lowercase(),
        httpPort.toString(),
        httpsPort.toString(),
        fingerprint
    ).joinToString(":")
}

fun shouldRedirectDirectHttpsBrowserRequest(
    scheme: String,
    path: String,
    isApiRequest: Boolean,
    hasConsent: Boolean,
): Boolean {
    if (!scheme.equals("https", ignoreCase = true) || isApiRequest || hasConsent) return false
    return isLinkShareBrowserPagePath(path)
}

fun isLinkShareBrowserPagePath(path: String): Boolean {
    val normalized = if (path.startsWith("/")) path else "/$path"
    return normalized != "/favicon.ico" &&
        normalized != "/auth" &&
        !normalized.startsWith("/api/") &&
        !normalized.startsWith("/static/")
}

fun shouldRedirectHttpsRequestOnHttpPort(
    scheme: String,
    requestPort: Int,
    httpPort: Int?,
    httpsAvailable: Boolean,
): Boolean {
    return httpsAvailable &&
        httpPort != null &&
        requestPort == httpPort &&
        scheme.equals("https", ignoreCase = true)
}

fun buildHttpsPortRedirectLocation(httpsBaseUrl: String, uri: String): String {
    val target = when {
        uri.isBlank() -> "/"
        uri.startsWith("/") -> uri
        else -> "/"
    }
    return httpsBaseUrl.trimEnd('/') + target
}

fun appendDirectHttpsMarker(uri: String): String {
    if (uri.contains("$LINK_SHARE_HTTPS_DIRECT_QUERY=1")) return uri
    val fragmentIndex = uri.indexOf('#')
    val beforeFragment = if (fragmentIndex >= 0) uri.substring(0, fragmentIndex) else uri
    val fragment = if (fragmentIndex >= 0) uri.substring(fragmentIndex) else ""
    val separator = if (beforeFragment.contains('?')) "&" else "?"
    return beforeFragment + separator + LINK_SHARE_HTTPS_DIRECT_QUERY + "=1" + fragment
}
