package app.filemanager.service.http.plugins

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.host
import io.ktor.server.request.httpMethod
import io.ktor.server.request.port
import io.ktor.server.response.appendIfAbsent
import io.ktor.server.response.respond
import io.ktor.util.AttributeKey

/**
 * 安装 CORS (跨域资源共享) 支持
 * 允许所有来源的跨域请求，支持常用的 HTTP 方法和头
 */
private val CustomCorsInstalledKey = AttributeKey<Unit>("CustomCorsInstalled")

fun Application.installCORS() {
    if (attributes.contains(CustomCorsInstalledKey)) return
    attributes.put(CustomCorsInstalledKey, Unit)

    intercept(ApplicationCallPipeline.Setup) {
        val origin = call.request.headers[HttpHeaders.Origin] ?: return@intercept
        if (!call.isAllowedCorsOrigin(origin)) {
            if (call.request.httpMethod == HttpMethod.Options) {
                call.respond(HttpStatusCode.Forbidden)
                finish()
            }
            return@intercept
        }

        call.response.headers.appendIfAbsent(HttpHeaders.AccessControlAllowOrigin, origin)
        call.response.headers.appendIfAbsent(HttpHeaders.Vary, HttpHeaders.Origin)
        call.response.headers.appendIfAbsent(
            HttpHeaders.AccessControlAllowMethods,
            "GET, POST, PUT, DELETE, PATCH, OPTIONS, HEAD"
        )

        val requestHeaders = call.request.headers[HttpHeaders.AccessControlRequestHeaders]
        if (!requestHeaders.isNullOrBlank()) {
            call.response.headers.appendIfAbsent(HttpHeaders.AccessControlAllowHeaders, requestHeaders)
        } else {
            call.response.headers.appendIfAbsent(
                HttpHeaders.AccessControlAllowHeaders,
                "Authorization, Content-Type, Range, X-API-Request, X-Requested-With"
            )
        }

        call.response.headers.appendIfAbsent(
            HttpHeaders.AccessControlExposeHeaders,
            "Content-Range, Content-Length, Content-Disposition, ETag, Accept-Ranges"
        )
        call.response.headers.appendIfAbsent(HttpHeaders.AccessControlAllowCredentials, "true")
        call.response.headers.appendIfAbsent(HttpHeaders.AccessControlMaxAge, "86400")

        if (call.request.httpMethod == HttpMethod.Options) {
            call.respond(HttpStatusCode.OK)
            finish()
        }
    }
}

private fun ApplicationCall.isAllowedCorsOrigin(origin: String): Boolean {
    val originUrl = runCatching { Url(origin) }.getOrNull() ?: return false
    val originPort = originUrl.specifiedPort.takeIf { item -> item > 0 } ?: originUrl.protocol.defaultPort
    return originUrl.host.equals(request.host(), ignoreCase = true) && originPort == request.port()
}
