package app.filemanager.service.http.plugins

import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.pluginOrNull
import io.ktor.server.application.install
import io.ktor.server.request.path

private val DEFAULT_CSP = buildCsp(allowInlineScript = false)
private val INLINE_SCRIPT_CSP = buildCsp(allowInlineScript = true)

val HttpSecurityHeadersPlugin = createApplicationPlugin("HttpSecurityHeaders") {
    onCall { call ->
        val path = call.request.path()
        val isStreamSaverMitm = path.endsWith("/static/streamsaver/mitm.html")
        val csp = if (isStreamSaverMitm) {
            INLINE_SCRIPT_CSP
        } else {
            DEFAULT_CSP
        }
        call.applySecurityHeaders(csp, allowSameOriginFrame = isStreamSaverMitm)
    }
}

fun Application.installHttpSecurityHeaders() {
    if (pluginOrNull(HttpSecurityHeadersPlugin) == null) {
        install(HttpSecurityHeadersPlugin)
    }
}

private fun ApplicationCall.applySecurityHeaders(csp: String, allowSameOriginFrame: Boolean) {
    val headers = response.headers
    headers.append("Content-Security-Policy", csp)
    headers.append("X-Content-Type-Options", "nosniff")
    headers.append("X-Frame-Options", if (allowSameOriginFrame) "SAMEORIGIN" else "DENY")
    headers.append("Referrer-Policy", "no-referrer")
    headers.append(
        "Permissions-Policy",
        "geolocation=(), microphone=(), camera=(), payment=(), usb=(), interest-cohort=()"
    )
}

private fun buildCsp(allowInlineScript: Boolean): String {
    val scriptSrc = buildString {
        append("script-src 'self'")
        if (allowInlineScript) {
            append(" 'unsafe-inline'")
        }
    }
    return listOf(
        "default-src 'self'",
        "base-uri 'self'",
        "object-src 'none'",
        "frame-ancestors 'self'",
        "form-action 'self'",
        "img-src 'self' data:",
        "font-src 'self'",
        "style-src 'self' 'unsafe-inline'",
        scriptSrc,
        "connect-src 'self'",
        "worker-src 'self' blob:",
        "child-src 'self' blob:"
    ).joinToString("; ")
}
