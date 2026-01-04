package app.filemanager.service.http.server.websocket

import app.filemanager.service.http.server.StaticResource
import app.filemanager.ui.state.file.FileShareState
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.html.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import kotlinx.coroutines.sync.Mutex

class HttpShareWebSocketRoutes(
    private val fileShareState: FileShareState,
    private val getPageAssets: suspend () -> app.filemanager.service.http.server.templates.PageAssets,
    private val loadStaticResource: suspend (String) -> StaticResource?,
    private val getFaviconResource: () -> StaticResource,
) {
    private val connections = mutableSetOf<DefaultWebSocketServerSession>()
    private val connectionsMutex = Mutex()
    private val sessionHandler =
        _root_ide_package_.app.filemanager.service.http.server.websocket.HttpShareWebSocketSessionHandler(
            fileShareState = fileShareState,
            connections = connections,
            connectionsMutex = connectionsMutex
        )

    fun register(application: Application) {
        with(application) { configureWebSocketRoutes() }
    }

    private fun Application.configureWebSocketRoutes() {
        if (this.pluginOrNull(WebSockets) == null) {
            install(WebSockets)
        }

        routing {
            get("/favicon.ico") {
                val favicon = getFaviconResource()
                val incomingEtag = call.request.headers[HttpHeaders.IfNoneMatch]
                if (incomingEtag != null && incomingEtag == favicon.etag) {
                    call.respond(HttpStatusCode.NotModified)
                    return@get
                }
                call.response.headers.append(HttpHeaders.CacheControl, "public, max-age=86400, immutable")
                call.response.headers.append(HttpHeaders.ETag, favicon.etag)
                call.response.headers.append(HttpHeaders.ContentLength, favicon.bytes.size.toString())
                call.respondBytes(favicon.bytes, favicon.contentType)
            }

            get("/static/{staticPath...}") {
                val staticPath = call.parameters.getAll("staticPath")?.joinToString("/") ?: ""
                if (staticPath.isBlank()) {
                    call.respond(HttpStatusCode.NotFound)
                    return@get
                }

                val resource = loadStaticResource(staticPath)
                if (resource == null) {
                    call.respond(HttpStatusCode.NotFound)
                    return@get
                }

                val incomingEtag = call.request.headers[HttpHeaders.IfNoneMatch]
                if (incomingEtag != null && incomingEtag == resource.etag) {
                    call.respond(HttpStatusCode.NotModified)
                    return@get
                }

                if (staticPath == "streamsaver/sw.js") {
                    call.response.headers.append("Service-Worker-Allowed", "/")
                    call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                } else if (staticPath == "streamsaver/mitm.html") {
                    call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                    call.response.headers.append(HttpHeaders.ContentType, ContentType.Text.Html.toString())
                } else {
                    call.response.headers.append(HttpHeaders.CacheControl, "public, max-age=86400, immutable")
                }
                call.response.headers.append(HttpHeaders.ETag, resource.etag)
                call.response.headers.append(HttpHeaders.ContentLength, resource.size.toString())
                val overrideContentType = if (staticPath == "streamsaver/mitm.html") ContentType.Text.Html else resource.contentType
                call.respondBytes(resource.bytes, overrideContentType)
            }

            get("/") {
                when (val authResult = call.resolveLinkShareAuth(fileShareState)) {
                    is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Invalid -> {
                        call.respond(HttpStatusCode.Forbidden)
                    }

                    is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Rejected -> {
                        val pageAssets = getPageAssets()
                        call.respondHtml(status = HttpStatusCode.Forbidden) {
                            _root_ide_package_.app.filemanager.service.http.server.templates.HtmlTemplates.requestRejectedPage(assets = pageAssets)(this)
                        }
                    }

                    is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.PasswordRequired -> {
                        val pageAssets = getPageAssets()
                        call.respondHtml {
                            _root_ide_package_.app.filemanager.service.http.server.templates.HtmlTemplates.passwordPage("请输入正确密码！", assets = pageAssets)(this)
                        }
                    }

                    is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Waiting -> {
                        val pageAssets = getPageAssets()
                        call.respondHtml {
                            _root_ide_package_.app.filemanager.service.http.server.templates.HtmlTemplates.waitingPage(assets = pageAssets)(this)
                        }
                    }

                    is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Authorized -> {
                        val pageAssets = getPageAssets()
                        call.respondHtml {
                            _root_ide_package_.app.filemanager.service.http.server.templates.HtmlTemplates.webSocketPage(
                                assets = pageAssets,
                                clientDeviceId = authResult.device.id,
                                clientDeviceName = authResult.device.name
                            )(this)
                        }
                    }
                }
            }

            webSocket("/ws") {
                sessionHandler.handleSession(this)
            }

            get("/{...}") {
                call.respondRedirect("/", permanent = false)
            }
        }
    }
}
