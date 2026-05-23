package app.filemanager.service.http.server

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.extensions.getClientDeviceInfo
import app.filemanager.extensions.parsePath
import app.filemanager.extensions.randomString
import app.filemanager.extensions.withSharedProtocol
import app.filemanager.service.file.DeviceFileClient
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.http.plugins.installCORS
import app.filemanager.service.http.plugins.installHttpSecurityHeaders
import app.filemanager.service.http.tls.currentDeviceTlsFingerprint
import app.filemanager.service.http.server.templates.*
import app.filemanager.service.http.server.templates.route.BreadcrumbItem
import app.filemanager.ui.state.file.*
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.theme.getDefaultColorScheme
import app.filemanager.utils.*
import filemanager.shared.generated.resources.Res
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.html.*
import io.ktor.server.plugins.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.util.*
import io.ktor.utils.io.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * HttpShareFileServer的通用功能抽象类，包含Android和JVM平台共享的代码
 */
abstract class HttpShareFileServerCommon(protected val fileShareState: FileShareState) :
    HttpShareFileServerInterface,
    KoinComponent {
    protected var server: EmbeddedServer<*, *>? = null
    private val mainState: MainState by inject()

    private val themeCssMutex = Mutex()
    private var cachedThemeCss: CachedThemeConfigCss? = null
    private var configuredHttpPort: Int? = null
    private var configuredHttpsPort: Int? = null

    override suspend fun stop() {
        try {
            LogKit.d("停止 HttpShareFileServer")
            server?.stop(500, 1000)
        } catch (e: Exception) {
            LogKit.e("停止 HttpShareFileServer 异常: ${e.message}", e)
        } finally {
            server = null
        }
    }

    override fun isRunning(): Boolean {
        return server != null
    }


    fun ApplicationCall.isApiRequest(): Boolean {
        return this.request.headers["X-API-Request"] != null
    }

    protected fun configureLinkSharePorts(httpPort: Int, httpsPort: Int?) {
        configuredHttpPort = httpPort.takeIf { item -> item in 1..65535 }
        configuredHttpsPort = httpsPort?.takeIf { item -> item in 1..65535 && item != configuredHttpPort }
    }

    @OptIn(ExperimentalResourceApi::class)
    fun Application.configureRoutes() {
        installCORS()
        installHttpSecurityHeaders()
        configureHttpRoutes()
    }

    @OptIn(ExperimentalResourceApi::class)
    private fun Application.configureHttpRoutes() {
        routing {
            install(createRouteScopedPlugin("LinkShareHttpsHttpPortRedirect") {
                onCall { call ->
                    val pageConfig = call.buildLinkSharePageConfig()
                    if (shouldRedirectHttpsRequestOnHttpPort(
                            scheme = call.request.origin.scheme,
                            requestPort = call.request.port(),
                            httpPort = configuredHttpPort,
                            httpsAvailable = pageConfig.httpsAvailable
                        )
                    ) {
                        val redirectUrl = buildHttpsPortRedirectLocation(
                            httpsBaseUrl = pageConfig.httpsBaseUrl.orEmpty(),
                            uri = call.request.uri
                        )
                        call.response.headers.append(HttpHeaders.Location, redirectUrl)
                        call.respond(HttpStatusCode.PermanentRedirect)
                        return@onCall
                    }
                }
            })

            get("/favicon.ico") {
                val favicon = buildFaviconResource()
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
                if (staticPath == "theme-config.css") {
                    try {
                        val themeCss = getThemeConfigCss()
                        call.response.headers.append(HttpHeaders.CacheControl, "no-store, no-cache, must-revalidate")
                        call.respondText(themeCss, ContentType.Text.CSS)
                    } catch (e: Exception) {
                        LogKit.e("生成主题样式失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError)
                    }
                    return@get
                }

                val resource = loadStaticResource(staticPath)
                if (resource == null) {
                    call.respond(HttpStatusCode.NotFound)
                } else {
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
            }

            route("/") {
                install(createRouteScopedPlugin("LinkShareHttpsBrowserGuard") {
                    onCall { call ->
                        val pageConfig = call.buildLinkSharePageConfig()
                        val hasConsent = call.hasLinkShareHttpsConsent(pageConfig)
                        if (call.request.httpMethod == HttpMethod.Get &&
                            shouldRedirectDirectHttpsBrowserRequest(
                                scheme = call.request.origin.scheme,
                                path = call.request.path(),
                                isApiRequest = call.isApiRequest(),
                                hasConsent = hasConsent
                            ) &&
                            pageConfig.httpsAvailable
                        ) {
                            val redirectUrl = pageConfig.httpBaseUrl + appendDirectHttpsMarker(call.request.uri)
                            call.respondRedirect(redirectUrl)
                            return@onCall
                        }
                    }
                })

                install(createRouteScopedPlugin("DeviceCheck") {
                    onCall { call ->
                        val rawDevice = call.getClientDeviceInfo()
                        if (rawDevice == null) {
                            LogKit.w("链接分享设备信息无效，缺少 User-Agent")
                            call.respond(HttpStatusCode.Forbidden)
                            return@onCall
                        }
                        val clientId = call.resolveLinkShareClientId()
                        call.appendLinkShareCookie(
                            name = LINK_SHARE_CLIENT_COOKIE,
                            value = clientId,
                            maxAge = LINK_SHARE_CLIENT_COOKIE_MAX_AGE_SECONDS
                        )
                        val device = rawDevice.copy(id = clientId)

                        if (fileShareState.isRejectedLinkShareDevice(device)) {
                            LogKit.w("链接分享设备请求被拒绝：$device")
                            if (call.isApiRequest()) {
                                call.respond(HttpStatusCode.Forbidden, "访问请求已被拒绝")
                            } else {
                                val pageAssets = getPageAssets()
                                call.respondHtml(status = HttpStatusCode.Forbidden) {
                                    HtmlTemplates.requestRejectedPage(assets = pageAssets)(this)
                                }
                            }
                            return@onCall
                        }

                        call.attributes.put(LINK_SHARE_DEVICE_KEY, device)
                    }
                })

                install(createRouteScopedPlugin("LinkShareAuth") {
                    onCall { call ->
                        val clientRequest = call.attributes.getOrNull(LINK_SHARE_DEVICE_KEY) ?: return@onCall
                        if (call.request.path() == LINK_SHARE_AUTH_PATH) {
                            return@onCall
                        }
                        val fingerprint = call.buildLinkShareTokenFingerprint()

                        val redeemedTicket = fileShareState.consumeLinkShareTicket(
                            call.request.queryParameters[LINK_SHARE_TICKET_QUERY]
                        )
                        if (redeemedTicket != null) {
                            val session = fileShareState.issueLinkShareSession(
                                clientId = clientRequest.id,
                                fingerprint = fingerprint,
                                allowHidden = redeemedTicket.allowHidden,
                                files = redeemedTicket.files
                            )
                            call.appendLinkShareSessionCookie(session.token)
                            fileShareState.removePendingLinkShareDevice(clientRequest.id)
                            LogKit.i("链接分享 ticket 已兑换: clientId=${clientRequest.id}")
                            call.respondRedirect(call.cleanLinkShareTicketRedirect())
                            return@onCall
                        }

                        val session = call.resolveLinkShareSession(clientRequest.id, fingerprint)
                        if (session != null) {
                            call.attributes.put(LINK_SHARE_AUTHORIZATION_KEY, session.authorization())
                            call.attributes.put(LINK_SHARE_SESSION_TOKEN_KEY, session.token)
                            fileShareState.removePendingLinkShareDevice(clientRequest.id)
                            return@onCall
                        }

                        val approvedFiles = fileShareState.authorizedLinkShareDevices[clientRequest]
                        if (approvedFiles != null) {
                            val approvedSession = fileShareState.issueLinkShareSession(
                                clientId = clientRequest.id,
                                fingerprint = fingerprint,
                                allowHidden = approvedFiles.first,
                                files = approvedFiles.second
                            )
                            call.appendLinkShareSessionCookie(approvedSession.token)
                            call.attributes.put(LINK_SHARE_AUTHORIZATION_KEY, approvedSession.authorization())
                            call.attributes.put(LINK_SHARE_SESSION_TOKEN_KEY, approvedSession.token)
                            fileShareState.removePendingLinkShareDevice(clientRequest.id)
                            LogKit.i("链接分享已批准并签发会话: clientId=${clientRequest.id}")
                            return@onCall
                        }

                        if (fileShareState.autoApprove.value) {
                            val defaults = fileShareState.resolveLinkShareDefaults()
                            val autoSession = fileShareState.issueLinkShareSession(
                                clientId = clientRequest.id,
                                fingerprint = fingerprint,
                                allowHidden = defaults.allowHidden,
                                files = defaults.files
                            )
                            call.appendLinkShareSessionCookie(autoSession.token)
                            call.attributes.put(LINK_SHARE_AUTHORIZATION_KEY, autoSession.authorization())
                            call.attributes.put(LINK_SHARE_SESSION_TOKEN_KEY, autoSession.token)
                            LogKit.i("自动批准链接分享并签发会话: clientId=${clientRequest.id}")
                            return@onCall
                        }

                        if (fileShareState.connectPassword.value.isNotEmpty()) {
                            if (call.isApiRequest()) {
                                LogKit.w("链接分享未认证(API)")
                                call.respond(HttpStatusCode.Unauthorized, "请输入正确密码！")
                            } else {
                                LogKit.w("链接分享未认证(HTML)")
                                call.respondPasswordPage("请输入正确密码！")
                            }
                            return@onCall
                        }

                        if (!fileShareState.pendingLinkShareDevices.contains(clientRequest)) {
                            fileShareState.addPendingLinkShareDevice(clientRequest)
                            LogKit.d("加入待授权列表: $clientRequest")
                        }
                    }
                })

                post(LINK_SHARE_AUTH_PATH) {
                    call.handleLinkSharePasswordAuth()
                }

                get("/api/share/upload-check") {
                    call.handleShareUploadCheck()
                }

                post("/api/share/upload") {
                    call.handleShareUpload()
                }

                get("/") {
                    val clientRequest = call.attributes.getOrNull(LINK_SHARE_DEVICE_KEY) ?: call.getClientDeviceInfo()!!
                    LogKit.i("链接分享请求 GET / 来自设备: id=${clientRequest.id}, name=${clientRequest.name}, type=${clientRequest.type}")
                    fileShareState.deviceRequestLog.getOrPut(clientRequest) { DeviceRequestLogUtils(clientRequest) }
                        .addPath("/")

                    val sharedFileInfo = call.attributes.getOrNull(LINK_SHARE_AUTHORIZATION_KEY)
                    val files = sharedFileInfo?.files?.let { fileShareState.filterShareableFiles(it) } ?: listOf()
                    if (files.isEmpty() && fileShareState.connectPassword.value.isEmpty()) {
                        if (call.isApiRequest()) {
                            LogKit.d("文件准备中(API)")
                            return@get call.respond(HttpStatusCode.Unauthorized, "文件准备中")
                        }
                        LogKit.d("文件准备中(HTML)")
                        val pageAssets = getPageAssets()
                        return@get call.respondHtml {
                            HtmlTemplates.waitingPage(assets = pageAssets)(this)
                        }
                    }

                    val visibleFiles = files.filter { file ->
                        val searchMatch =
                            file.name.contains(call.request.queryParameters["search"] ?: "")
                        val visibilityMatch =
                            if (sharedFileInfo?.allowHidden == true) true else !file.isHidden
                        searchMatch && visibilityMatch
                    }
                    if (!call.isApiRequest() && call.request.queryParameters["search"].isNullOrEmpty() && visibleFiles.size == 1) {
                        val sharedRoot = visibleFiles.first()
                        if (sharedRoot.isDirectory) {
                            LogKit.d("单目录分享，打开目录: ${sharedRoot.path}")
                            return@get call.respondRedirect("/${sharedRoot.name}".urlPath())
                        }

                        val shareDisk = fileShareState.resolveLinkShareDisk(sharedRoot)
                        if (shareDisk != null && fileShareState.isLinkShareFileAllowed(sharedRoot)) {
                            LogKit.i("单文件分享，直接下载: ${sharedRoot.path}")
                            call.downloadSharedFile(sharedRoot, shareDisk, sharedRoot, sharedRoot.path)
                            return@get
                        }
                    }

                    LogKit.d("根目录列表: count=${visibleFiles.size}")
                    call.respondByRequestType(
                        call.request.queryParameters["search"],
                        visibleFiles
                            .map { file -> file.withCopy(path = "/${file.name}".urlPath()) }
                            .sortedWith(
                                compareByDescending<FileSimpleInfo> { item ->  item.isDirectory }
                                    .then(NaturalOrderComparator())
                            ),
                    )
                }

                get("/{...}") {
                    val clientRequest = call.attributes.getOrNull(LINK_SHARE_DEVICE_KEY) ?: call.getClientDeviceInfo()!!
                    val urlPath = call.request.path().decodeURLPart()
                    LogKit.i("链接分享请求 GET $urlPath 来自设备: id=${clientRequest.id}, name=${clientRequest.name}, type=${clientRequest.type}")
                    fileShareState.deviceRequestLog.getOrPut(clientRequest) { DeviceRequestLogUtils(clientRequest) }
                        .addPath(urlPath)

                    val authorizedFiles = call.attributes.getOrNull(LINK_SHARE_AUTHORIZATION_KEY)
                    if (authorizedFiles == null) {
                        LogKit.w("具体路径未授权访问，重定向到根目录: $urlPath")
                        if (call.isApiRequest()) {
                            return@get call.respond(HttpStatusCode.Forbidden, "未授权访问")
                        }
                        return@get call.respondRedirect("/")
                    }

                    val rawParentFileSimpleInfo = authorizedFiles.files.find { item -> urlPath.matchesSharedRoot(item) }
                    if (rawParentFileSimpleInfo != null && !fileShareState.isLinkShareFileAllowed(rawParentFileSimpleInfo)) {
                        LogKit.w("无权分享该磁盘文件: $urlPath")
                        return@get call.respondShareForbidden("无权分享该路径")
                    }

                    val files = fileShareState.filterShareableFiles(authorizedFiles.files)
                    val parentFileSimpleInfo = files.find { item -> urlPath.matchesSharedRoot(item) }
                    if (parentFileSimpleInfo == null) {
                        LogKit.w("共享路径不存在，重定向到根目录: $urlPath")
                        if (call.isApiRequest()) {
                            return@get call.respond(HttpStatusCode.NotFound, "路径不存在")
                        }
                        return@get call.respondRedirect("/")
                    }
                    val shareDisk = fileShareState.resolveLinkShareDisk(parentFileSimpleInfo)
                    if (!fileShareState.isLinkShareFileAllowed(parentFileSimpleInfo) || shareDisk == null) {
                        LogKit.w("链接分享磁盘不可用或无权限: $urlPath")
                        return@get call.respondShareForbidden("无权分享该路径")
                    }

                    val pathSegments = urlPath.parsePath()
                    val relativeSegments = resolveSharedRelativeSegments(parentFileSimpleInfo, pathSegments)
                        ?: return@get call.respond(HttpStatusCode.BadRequest, "路径无效")
                    val path = buildSharedPath(parentFileSimpleInfo.path, relativeSegments, shareDisk.pathSeparator)
                    val fileSimpleInfoResult = getSharedFileInfo(
                        root = parentFileSimpleInfo,
                        disk = shareDisk,
                        path = path,
                        relativeSegments = relativeSegments
                    ).getOrNull()

                    // 如果文件信息结果为空，则重定向到根目录
                    if (fileSimpleInfoResult == null) {
                        if (shareDisk is Local && path.startsWith("content://")) {
                            LogKit.i("下载文件(内容Uri): $path")
                            call.downloadFile(path)
                            return@get
                        }
                        if (call.isApiRequest()) {
                            LogKit.w("API 请求文件不存在: $path")
                            return@get call.respond(HttpStatusCode.NotFound, "文件不存在")
                        }
                        LogKit.w("HTML 请求文件不存在，重定向到根目录: $path")
                        return@get call.respondRedirect("/")
                    }

                    // 检查路径中的每个段落，判断是否包含隐藏文件
                    if (!authorizedFiles.allowHidden && containsHiddenSharedPath(
                            root = parentFileSimpleInfo,
                            disk = shareDisk,
                            relativeSegments = relativeSegments
                        )
                    ) {
                        if (call.isApiRequest()) {
                            LogKit.w("无权访问隐藏文件: $urlPath")
                            return@get call.respond(HttpStatusCode.Forbidden, "无权访问隐藏文件")
                        } else {
                            return@get call.respond(HttpStatusCode.Forbidden, "无权访问隐藏文件")
                        }
                    }

                    // 下载文件
                    if (!fileSimpleInfoResult.isDirectory) {
                        LogKit.i("下载文件: ${fileSimpleInfoResult.path}")
                        call.downloadSharedFile(parentFileSimpleInfo, shareDisk, fileSimpleInfoResult, path)
                        return@get
                    }

                    val fileSimpleInfos = getSharedFileList(parentFileSimpleInfo, shareDisk, path)
                        .getOrDefault(listOf())
                        .filter { file ->
                            val searchMatch = file.name.contains(call.request.queryParameters["search"] ?: "")
                            val visibilityMatch = if (authorizedFiles.allowHidden) true else !file.isHidden
                            searchMatch && visibilityMatch
                        }
                        .map { file -> file.withCopy(path = "$urlPath/${file.name}".urlPath()) }
                        .sortedWith(
                            compareByDescending<FileSimpleInfo> { item ->  item.isDirectory }
                                .then(NaturalOrderComparator())
                        )

                    LogKit.d("目录浏览: path=$path")
                    call.respondByRequestType(
                        call.request.queryParameters["search"],
                        fileSimpleInfos
                    )
                }
            }
        }
    }

    private suspend fun ApplicationCall.handleLinkSharePasswordAuth() {
        val clientRequest = attributes.getOrNull(LINK_SHARE_DEVICE_KEY)
        if (clientRequest == null) {
            respond(HttpStatusCode.Forbidden, "设备信息无效")
            return
        }

        val form = receiveParameters()
        val redirectTo = sanitizeLinkShareRedirect(form["redirect"])
        val password = form["pwd"].orEmpty()
        if (fileShareState.connectPassword.value.isEmpty() || password != fileShareState.connectPassword.value) {
            LogKit.w("链接分享密码错误")
            respondPasswordPage("请输入正确密码！", redirectTo)
            return
        }

        val defaults = fileShareState.resolveLinkShareDefaults()
        val session = fileShareState.issueLinkShareSession(
            clientId = clientRequest.id,
            fingerprint = buildLinkShareTokenFingerprint(),
            allowHidden = defaults.allowHidden,
            files = defaults.files
        )
        appendLinkShareSessionCookie(session.token)
        fileShareState.removePendingLinkShareDevice(clientRequest.id)
        LogKit.d("链接分享密码验证通过并签发会话: clientId=${clientRequest.id}")
        respondRedirect(redirectTo)
    }

    private suspend fun ApplicationCall.respondPasswordPage(error: String?, redirectPath: String = request.path()) {
        response.headers.append(HttpHeaders.CacheControl, "no-store")
        val pageAssets = getPageAssets()
        respondHtml(status = HttpStatusCode.Unauthorized) {
            HtmlTemplates.passwordPage(error, redirectPath, assets = pageAssets)(this)
        }
    }

    private fun ApplicationCall.resolveLinkShareClientId(): String {
        val existing = request.cookies[LINK_SHARE_CLIENT_COOKIE]
            ?.takeIf { item -> item.isSafeLinkShareToken() }
        return existing ?: 32.randomString(includeSpecial = false)
    }

    private fun ApplicationCall.resolveLinkShareSession(
        clientId: String,
        fingerprint: ShareTokenFingerprint,
    ): LinkShareSession? {
        val headerToken = request.headers[LINK_SHARE_SESSION_HEADER]?.takeIf { item -> item.isSafeLinkShareToken() }
        val cookieToken = request.cookies[LINK_SHARE_SESSION_COOKIE]?.takeIf { item -> item.isSafeLinkShareToken() }
        return fileShareState.resolveLinkShareSession(
            token = headerToken ?: cookieToken,
            clientId = if (headerToken == null) clientId else null,
            fingerprint = fingerprint
        )
    }

    private fun ApplicationCall.appendLinkShareSessionCookie(token: String) {
        appendLinkShareCookie(
            name = LINK_SHARE_SESSION_COOKIE,
            value = token,
            maxAge = LINK_SHARE_SESSION_COOKIE_MAX_AGE_SECONDS
        )
    }

    private fun ApplicationCall.appendLinkShareCookie(name: String, value: String, maxAge: Int) {
        response.cookies.append(
            Cookie(
                name = name,
                value = value,
                path = "/",
                maxAge = maxAge,
                secure = request.origin.scheme.equals("https", ignoreCase = true),
                httpOnly = true,
                extensions = mapOf("SameSite" to "Lax")
            )
        )
    }

    private fun ApplicationCall.buildLinkShareTokenFingerprint(): ShareTokenFingerprint {
        return ShareTokenFingerprint(
            clientIp = request.origin.remoteHost,
            userAgent = request.headers[HttpHeaders.UserAgent]
        )
    }

    private fun ApplicationCall.cleanLinkShareTicketRedirect(): String {
        return sanitizeLinkShareRedirect(request.path())
    }

    private fun sanitizeLinkShareRedirect(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isBlank() || value.length > 2048) return "/"
        if (!value.startsWith("/") || value.startsWith("//") || value.contains('\\')) return "/"
        if (value.any { item -> item.code < 0x20 }) return "/"
        return value
    }

    private fun String.isSafeLinkShareToken(): Boolean {
        return length in 16..128 && all { item ->
            item in 'a'..'z' || item in 'A'..'Z' || item in '0'..'9' || item == '-' || item == '_'
        }
    }

    private suspend fun ApplicationCall.handleShareUploadCheck() {
        val request = resolveShareUploadRequestOrRespond() ?: return
        val existing = getUploadExistingInfo(request.target.disk, request.destinationPath)
        respondText(
            text = """{"exists":${existing != null},"isDirectory":${existing?.isDirectory == true}}""",
            contentType = ContentType.Application.Json
        )
    }

    private suspend fun ApplicationCall.handleShareUpload() {
        val request = resolveShareUploadRequestOrRespond() ?: return
        val existing = getUploadExistingInfo(request.target.disk, request.destinationPath)
        if (existing != null) {
            if (!request.overwrite) {
                respond(HttpStatusCode.Conflict, "目标已存在")
                return
            }
            val deleteResult = deleteUploadDestination(
                disk = request.target.disk,
                path = request.destinationPath,
                isDirectory = existing.isDirectory
            )
            if (deleteResult.isFailure || !deleteResult.getOrDefault(false)) {
                respond(
                    HttpStatusCode.InternalServerError,
                    deleteResult.exceptionOrNull()?.message ?: "覆盖旧文件失败"
                )
                return
            }
        }

        val writeResult = when (request.item.type) {
            ShareUploadItemType.Directory -> createUploadDirectory(request.target.disk, request.destinationPath)
            ShareUploadItemType.File -> writeUploadFile(request)
        }

        if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
            respond(
                HttpStatusCode.InternalServerError,
                writeResult.exceptionOrNull()?.message ?: "上传失败"
            )
            return
        }

        respondText("""{"success":true}""", ContentType.Application.Json)
    }

    private suspend fun ApplicationCall.resolveShareUploadRequestOrRespond(): ShareUploadRequest? {
        if (!ensureShareUploadApiRequest()) {
            return null
        }
        if (!fileShareState.allowUpload.value) {
            respond(HttpStatusCode.Forbidden, "未允许上传")
            return null
        }

        val clientRequest = attributes.getOrNull(LINK_SHARE_DEVICE_KEY) ?: getClientDeviceInfo()
        if (clientRequest == null) {
            respond(HttpStatusCode.Forbidden, "设备信息无效")
            return null
        }

        val target = resolveShareUploadTarget(clientRequest)
        if (target == null) {
            return null
        }

        val item = resolveShareUploadItem()
        if (item == null) {
            respond(HttpStatusCode.BadRequest, "上传路径无效")
            return null
        }

        val destinationPath = buildSharedPath(
            rootPath = target.path,
            relativeSegments = item.segments,
            separator = target.disk.pathSeparator
        )
        val overwrite = request.queryParameters["overwrite"] == "true"
        val declaredSize = when (item.type) {
            ShareUploadItemType.Directory -> 0L
            ShareUploadItemType.File -> request.queryParameters["size"]?.toLongOrNull()
                ?: request.header(HttpHeaders.ContentLength)?.toLongOrNull()
        }
        if (item.type == ShareUploadItemType.File && (declaredSize == null || declaredSize < 0L)) {
            respond(HttpStatusCode.LengthRequired, "缺少文件大小")
            return null
        }

        return ShareUploadRequest(
            target = target,
            item = item,
            destinationPath = destinationPath,
            overwrite = overwrite,
            declaredSize = declaredSize ?: 0L
        )
    }

    private suspend fun ApplicationCall.resolveShareUploadTarget(clientRequest: Device): ShareUploadTarget? {
        val targetUrlPath = normalizeUploadTargetPath(request.queryParameters["target"])
        if (targetUrlPath == "/") {
            respond(HttpStatusCode.BadRequest, "请进入具体共享目录后上传")
            return null
        }

        val authorizedFiles = attributes.getOrNull(LINK_SHARE_AUTHORIZATION_KEY)
        if (authorizedFiles == null) {
            respond(HttpStatusCode.Forbidden, "未授权访问")
            return null
        }

        val rawParentFileSimpleInfo = authorizedFiles.files.find { item -> targetUrlPath.matchesSharedRoot(item) }
        if (rawParentFileSimpleInfo != null && !fileShareState.isLinkShareFileAllowed(rawParentFileSimpleInfo)) {
            respond(HttpStatusCode.Forbidden, "无权分享该路径")
            return null
        }

        val files = fileShareState.filterShareableFiles(authorizedFiles.files)
        val parentFileSimpleInfo = files.find { item -> targetUrlPath.matchesSharedRoot(item) }
        if (parentFileSimpleInfo == null) {
            respond(HttpStatusCode.NotFound, "路径不存在")
            return null
        }

        val shareDisk = fileShareState.resolveLinkShareDisk(parentFileSimpleInfo)
        if (!fileShareState.isLinkShareFileAllowed(parentFileSimpleInfo) || shareDisk == null) {
            respond(HttpStatusCode.Forbidden, "无权分享该路径")
            return null
        }
        if (!shareDisk.supportsHttpShareUpload()) {
            respond(HttpStatusCode.Forbidden, "当前共享目录不支持网页上传")
            return null
        }

        val pathSegments = targetUrlPath.parsePath()
        val relativeSegments = resolveSharedRelativeSegments(parentFileSimpleInfo, pathSegments)
            ?: run {
                respond(HttpStatusCode.BadRequest, "上传目标路径无效")
                return null
            }
        val path = buildSharedPath(parentFileSimpleInfo.path, relativeSegments, shareDisk.pathSeparator)

        if (!authorizedFiles.allowHidden && containsHiddenSharedPath(
                root = parentFileSimpleInfo,
                disk = shareDisk,
                relativeSegments = relativeSegments
            )
        ) {
            respond(HttpStatusCode.Forbidden, "无权访问隐藏文件")
            return null
        }

        val targetInfo = getSharedFileInfo(
            root = parentFileSimpleInfo,
            disk = shareDisk,
            path = path,
            relativeSegments = relativeSegments
        ).getOrNull()
        if (targetInfo == null || !targetInfo.isDirectory) {
            respond(HttpStatusCode.BadRequest, "上传目标不是目录")
            return null
        }

        return ShareUploadTarget(
            root = parentFileSimpleInfo,
            disk = shareDisk,
            path = path
        )
    }

    private suspend fun ApplicationCall.ensureShareUploadApiRequest(): Boolean {
        if (request.headers["X-API-Request"] != "true") {
            respond(HttpStatusCode.Forbidden, "上传请求缺少 API 标识")
            return false
        }
        val origin = request.headers[HttpHeaders.Origin]
        if (!origin.isNullOrBlank() && !isSameOrigin(origin)) {
            respond(HttpStatusCode.Forbidden, "上传请求来源无效")
            return false
        }
        return true
    }

    private fun ApplicationCall.isSameOrigin(origin: String): Boolean {
        val originUrl = runCatching { Url(origin) }.getOrNull() ?: return false
        val originPort = originUrl.specifiedPort.takeIf { item -> item > 0 } ?: originUrl.protocol.defaultPort
        return originUrl.host.equals(request.host(), ignoreCase = true) && originPort == request.port()
    }

    private fun ApplicationCall.resolveShareUploadItem(): ShareUploadItem? {
        val rawRelativePath = request.queryParameters["relativePath"] ?: return null
        val segments = rawRelativePath
            .replace('\\', '/')
            .trim('/')
            .split('/')
            .filter { item -> item.isNotEmpty() }
        if (segments.isEmpty()) return null
        if (segments.any { item -> item == "." || item == ".." || item.contains('\u0000') }) {
            return null
        }

        val type = when (request.queryParameters["type"]) {
            "directory" -> ShareUploadItemType.Directory
            "file" -> ShareUploadItemType.File
            else -> return null
        }

        return ShareUploadItem(
            type = type,
            relativePath = segments.joinToString("/"),
            segments = segments
        )
    }

    private fun normalizeUploadTargetPath(rawTarget: String?): String {
        val decoded = runCatching {
            (rawTarget ?: "/").decodeURLPart()
        }.getOrDefault(rawTarget ?: "/")
        val prefixed = if (decoded.startsWith("/")) decoded else "/$decoded"
        val trimmed = prefixed.trimEnd('/')
        return trimmed.ifBlank { "/" }
    }

    private fun DiskBase.supportsHttpShareUpload(): Boolean {
        return menuPermission?.write == true && (this is Local || this is Device)
    }

    private suspend fun getUploadExistingInfo(disk: DiskBase, path: String): FileSimpleInfo? {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) { FileUtils.getFile(path).getOrNull() }
            is Device -> disk.files.get(path).getOrNull()
            else -> null
        }
    }

    private suspend fun createUploadDirectory(disk: DiskBase, path: String): Result<Boolean> {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) {
                runCatching {
                    PathUtils.createDirectoryIfNotExists(path)
                    true
                }
            }
            is Device -> disk.files.createFolders(listOf(path)).fold(
                onSuccess = { results -> results.firstOrNull() ?: Result.success(false) },
                onFailure = { error -> Result.failure(error) }
            )
            else -> Result.failure(Exception("当前共享目录不支持网页上传"))
        }
    }

    private suspend fun deleteUploadDestination(
        disk: DiskBase,
        path: String,
        isDirectory: Boolean
    ): Result<Boolean> {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) {
                runCatching {
                    if (isDirectory) {
                        PathUtils.deleteDirectory(path)
                        true
                    } else {
                        FileUtils.deleteFile(path).getOrElse { error -> throw error }
                    }
                }
            }
            is Device -> {
                if (isDirectory) {
                    disk.paths.deleteDirectory(path)
                } else {
                    disk.files.delete(listOf(path)).fold(
                        onSuccess = { results -> results.firstOrNull() ?: Result.success(false) },
                        onFailure = { error -> Result.failure(error) }
                    )
                }
            }
            else -> Result.failure(Exception("当前共享目录不支持网页上传"))
        }
    }

    private suspend fun ApplicationCall.writeUploadFile(request: ShareUploadRequest): Result<Boolean> {
        val parentPath = request.destinationPath.parentUploadPath(request.target.disk.pathSeparator)
        if (parentPath != null) {
            val parentResult = createUploadDirectory(request.target.disk, parentPath)
            if (parentResult.isFailure || !parentResult.getOrDefault(false)) {
                return Result.failure(parentResult.exceptionOrNull() ?: Exception("创建父目录失败"))
            }
        }

        if (request.declaredSize == 0L) {
            return createUploadFile(request.target.disk, request.destinationPath)
        }

        val channel = receiveChannel()
        val buffer = ByteArray(HTTP_SHARE_UPLOAD_CHUNK_SIZE)
        var offset = 0L
        var blockIndex = 0L
        while (true) {
            val read = channel.readAvailable(buffer, 0, buffer.size)
            if (read < 0) break
            if (read == 0) continue
            val bytes = buffer.copyOf(read)
            val writeResult = writeUploadFileChunk(
                disk = request.target.disk,
                path = request.destinationPath,
                fileSize = request.declaredSize,
                bytes = bytes,
                offset = offset,
                blockIndex = blockIndex
            )
            if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                return Result.failure(writeResult.exceptionOrNull() ?: Exception("写入失败"))
            }
            offset += read.toLong()
            blockIndex++
        }

        if (offset != request.declaredSize) {
            return Result.failure(Exception("上传数据长度不匹配"))
        }
        return Result.success(true)
    }

    private suspend fun createUploadFile(disk: DiskBase, path: String): Result<Boolean> {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) { FileUtils.createFile(path) }
            is Device -> disk.files.createFiles(listOf(path)).fold(
                onSuccess = { results -> results.firstOrNull() ?: Result.success(false) },
                onFailure = { error -> Result.failure(error) }
            )
            else -> Result.failure(Exception("当前共享目录不支持网页上传"))
        }
    }

    private suspend fun writeUploadFileChunk(
        disk: DiskBase,
        path: String,
        fileSize: Long,
        bytes: ByteArray,
        offset: Long,
        blockIndex: Long,
    ): Result<Boolean> {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) {
                FileUtils.writeBytes(path, fileSize, bytes, offset)
            }
            is Device -> {
                val client = disk.resolveUploadFileClient()
                    ?: return Result.failure(Exception("目标设备不可写入"))
                client.writeBytes(
                    fileSize = fileSize,
                    blockIndex = blockIndex,
                    blockLength = bytes.size.toLong(),
                    path = path,
                    byteArray = bytes,
                    startOffset = offset
                )
            }
            else -> Result.failure(Exception("当前共享目录不支持网页上传"))
        }
    }

    private fun Device.resolveUploadFileClient(): DeviceFileClient? {
        return fileClient ?: host.values.firstOrNull()?.fileRouteClient
    }

    private fun String.parentUploadPath(separator: String): String? {
        val pathSeparator = separator.ifBlank { "/" }
        val normalized = trimEnd('/', '\\')
        val index = normalized.lastIndexOf(pathSeparator)
        if (index < 0) return null
        if (index == 0 && pathSeparator == "/") return "/"
        return normalized.substring(0, index).ifBlank { pathSeparator }
    }

    /**
     * 处理文件下载请求。
     *
     * @param filePath 文件的完整路径，用于指定需要下载的文件。
     */
    protected abstract suspend fun ApplicationCall.downloadFile(filePath: String)

    /**
     * 根据请求类型响应数据。
     * 如果请求是 API 请求，则返回包含文件信息的 JSON 数据；
     * 如果是普通请求，则返回渲染的 HTML 模板内容。
     */
    protected suspend fun RoutingCall.respondByRequestType(
        search: String?,
        files: List<FileSimpleInfo>
    ) {
        if (isApiRequest()) {
            response.header("Content-Type", "application/json")
            LogKit.d("API 列表响应: count=${files.size}")
            respond(Json.encodeToString(files))
        } else {
            val pageAssets = getPageAssets()
            // Map<类型，Pair<扩展名，内容>>
            val scripts = mapOf(
                "Bash" to Pair("sh", readShellFile("files/share-file/shell/script.sh")),
                "PowerShell" to Pair("ps1", readShellFile("files/share-file/shell/script.ps1")),
                "CMD" to Pair("bat", readShellFile("files/share-file/shell/script.bat"))
            )

            LogKit.d("HTML 列表响应: count=${files.size}")
            val breadcrumbs = buildBreadcrumbs(request.path())
            val allowUpload = fileShareState.allowUpload.value &&
                    normalizeUploadTargetPath(request.path()) != "/"
            respondHtml {
                HtmlTemplates.indexPage(
                    search = search,
                    files = files,
                    scripts = scripts,
                    breadcrumbs = breadcrumbs,
                    allowUpload = allowUpload,
                    linkSharePageConfig = buildLinkSharePageConfig(),
                    assets = pageAssets
                )(this)
            }
        }
    }

    private fun ApplicationCall.buildLinkSharePageConfig(): LinkSharePageConfig {
        val host = request.host()
        val httpPort = configuredHttpPort ?: request.port()
        val httpsPort = configuredHttpsPort
        val fingerprint = if (httpsPort != null) currentDeviceTlsFingerprint() else ""
        val consentKey = if (httpsPort != null) {
            buildLinkShareHttpsConsentKey(
                host = host,
                httpPort = httpPort,
                httpsPort = httpsPort,
                tlsFingerprintSha256 = fingerprint
            )
        } else {
            ""
        }
        return LinkSharePageConfig(
            httpBaseUrl = buildLinkShareBaseUrl("http", host, httpPort),
            httpsBaseUrl = httpsPort?.takeIf { consentKey.isNotBlank() }
                ?.let { port -> buildLinkShareBaseUrl("https", host, port) },
            tlsFingerprintSha256 = fingerprint,
            httpsConsentKey = consentKey,
            directHttpsOpen = request.queryParameters[LINK_SHARE_HTTPS_DIRECT_QUERY] == "1"
        )
    }

    private fun ApplicationCall.hasLinkShareHttpsConsent(pageConfig: LinkSharePageConfig): Boolean {
        val consentKey = pageConfig.httpsConsentKey.takeIf { item -> item.isNotBlank() } ?: return false
        return request.cookies[LINK_SHARE_HTTPS_CONSENT_COOKIE] == consentKey
    }

    private suspend fun getPageAssets(): PageAssets {
        val inlineStyles = runCatching { getSharedStyles() }
            .onFailure { error ->
                LogKit.e("加载共享样式失败: ${error.message}", error)
            }
            .getOrNull()
        val themeConfigCss = runCatching { getThemeConfigCss() }
            .onFailure { error ->
                LogKit.e("生成主题配置样式失败: ${error.message}", error)
            }
            .getOrNull()
        return PageAssets(
            inlineStyles = inlineStyles,
            themeConfigCss = themeConfigCss
        )
    }

    /**
     * 读取指定路径的 shell 文件内容，并动态替换其中的占位符。
     */
    @OptIn(ExperimentalResourceApi::class)
    protected suspend fun RoutingCall.readShellFile(path: String): String {
        val fullUrl = "${request.origin.scheme}://${request.host()}:${request.port()}"
        val paths = request.uri.parsePath()
        val template = loadShellTemplate(path) ?: ""
        return template
            .replace("#API_SERVER#", fullUrl)
            .replace("#USER_AGENT#", request.userAgent() ?: "")
            .replace("#LINK_SHARE_SESSION_HEADER#", LINK_SHARE_SESSION_HEADER)
            .replace(
                "#LINK_SHARE_SESSION_TOKEN#",
                attributes.getOrNull(LINK_SHARE_SESSION_TOKEN_KEY) ?: request.cookies[LINK_SHARE_SESSION_COOKIE].orEmpty()
            )
            .replace("#ROOT_PATH#", if (request.path() == "/") "" else request.path())
            .replace("#TARGET_DIR#", if (paths.isEmpty()) "" else paths.last().decodeURLQueryComponent())
    }

    /**
     * 实现类似FreeMarker的url_path函数功能
     * 对字符串进行URL路径编码，但保留路径分隔符('/')
     *
     * 使用Ktor HTTP库的encodeURLPathPart函数替代传统的URLEncoder
     */
    fun String.urlPath(): String {
        // 如果字符串为空，直接返回
        if (this.isEmpty()) return this

        // 按照'/'分割路径
        val segments = this.split('/')

        // 对每个段进行URL编码，但保留'/'作为分隔符
        val encodedSegments = segments.map { segment ->
            if (segment.isEmpty()) {
                // 空段保持为空（连续的/会产生空段）
                segment
            } else {
                // 使用Ktor的encodeURLPathPart替代URLEncoder
                segment.encodeURLPathPart()
            }
        }

        // 重新组合路径
        return encodedSegments.joinToString("/")
    }

    private fun buildBreadcrumbs(path: String): List<BreadcrumbItem> {
        val normalizedPath = path.trim()
        if (normalizedPath.isEmpty() || normalizedPath == "/") {
            return listOf(BreadcrumbItem("首页"))
        }

        val segments = normalizedPath
            .trimStart('/')
            .trimEnd('/')
            .split('/')
            .filter { item ->  item.isNotEmpty() }

        if (segments.isEmpty()) {
            return listOf(BreadcrumbItem("首页"))
        }

        val breadcrumbs = mutableListOf<BreadcrumbItem>()
        breadcrumbs += BreadcrumbItem(
            "首页",
            "/"
        )

        var cumulative = ""
        segments.forEachIndexed { index, segment ->
            cumulative += "/$segment"
            val isLast = index == segments.lastIndex
            breadcrumbs += BreadcrumbItem(
                label = segment.decodeURLQueryComponent(),
                href = if (isLast) null else cumulative
            )
        }
        return breadcrumbs
    }

    private fun resolveSharedRelativeSegments(
        root: FileSimpleInfo,
        pathSegments: List<String>
    ): List<String>? {
        if (pathSegments.isEmpty()) {
            return emptyList()
        }
        val relativeSegments = if (pathSegments.first() == root.name) {
            pathSegments.drop(1)
        } else {
            pathSegments
        }
        return relativeSegments.takeIf { segments -> segments.isSafeSharedRelativeSegments() }
    }

    private fun String.matchesSharedRoot(root: FileSimpleInfo): Boolean {
        val rootPath = "/${root.name}"
        return this == rootPath || this.startsWith("$rootPath/")
    }

    private fun buildSharedPath(
        rootPath: String,
        relativeSegments: List<String>,
        separator: String,
    ): String {
        require(relativeSegments.isSafeSharedRelativeSegments()) { "Unsafe shared path segments" }
        if (relativeSegments.isEmpty()) {
            return rootPath
        }
        val pathSeparator = separator.ifBlank { "/" }
        val normalizedRootPath = rootPath.trimEnd('/', '\\')
        return normalizedRootPath + pathSeparator + relativeSegments.joinToString(pathSeparator)
    }

    private fun List<String>.isSafeSharedRelativeSegments(): Boolean {
        return none { segment ->
            segment == "." ||
                segment == ".." ||
                segment.contains('\u0000') ||
                segment.contains('/') ||
                segment.contains('\\')
        }
    }

    private suspend fun getSharedFileInfo(
        root: FileSimpleInfo,
        disk: DiskBase,
        path: String,
        relativeSegments: List<String>,
    ): Result<FileSimpleInfo> {
        if (relativeSegments.isEmpty()) {
            if (disk is Share && disk.protocol == ShareProtocol.Remote) {
                return Result.success(root.withSharedProtocol(root))
            }
            return getSharedFileByPath(root, disk, path)
        }
        if (disk is Share && disk.protocol == ShareProtocol.Remote) {
            return findSharedChildInfo(root, disk, relativeSegments)
        }
        return getSharedFileByPath(root, disk, path)
    }

    private suspend fun getSharedFileByPath(
        root: FileSimpleInfo,
        disk: DiskBase,
        path: String,
    ): Result<FileSimpleInfo> {
        val result = when (disk) {
            is Local -> withContext(Dispatchers.Default) { FileUtils.getFile(path) }
            is Device -> disk.files.get(path)
            is Share -> {
                if (disk.protocol == ShareProtocol.System) {
                    withContext(Dispatchers.Default) { FileUtils.getFile(path) }
                } else {
                    Result.failure(Exception("远程共享不支持直接查询文件信息"))
                }
            }

            is NetworkAccess -> disk.getFile(path)
            else -> Result.failure(Exception("当前磁盘不支持链接分享"))
        }
        return result.map { item -> item.withSharedProtocol(root) }
    }

    private suspend fun findSharedChildInfo(
        root: FileSimpleInfo,
        share: Share,
        relativeSegments: List<String>,
    ): Result<FileSimpleInfo> {
        val parentSegments = relativeSegments.dropLast(1)
        val parentPath = buildSharedPath(root.path, parentSegments, share.pathSeparator)
        val childName = relativeSegments.lastOrNull()
            ?: return Result.failure(Exception("路径不存在"))
        return getSharedFileList(root, share, parentPath).mapCatching { children ->
            children.firstOrNull { item -> item.name == childName }
                ?: throw Exception("路径不存在")
        }
    }

    private suspend fun getSharedFileList(
        root: FileSimpleInfo,
        disk: DiskBase,
        path: String,
    ): Result<List<FileSimpleInfo>> {
        val result = when (disk) {
            is Local -> withContext(Dispatchers.Default) { PathUtils.getFileAndFolder(path) }
            is Device -> disk.paths.getList(path)
            is Share -> {
                if (disk.protocol == ShareProtocol.System) {
                    val systemPath = if (path == "/") "content://" else path
                    withContext(Dispatchers.Default) { PathUtils.getFileAndFolder(systemPath) }
                } else {
                    disk.getFileList(path)
                }
            }

            is NetworkAccess -> disk.getList(path)
            else -> Result.failure(Exception("当前磁盘不支持链接分享"))
        }
        return result.map { files -> files.map { item -> item.withSharedProtocol(root) } }
    }

    private suspend fun containsHiddenSharedPath(
        root: FileSimpleInfo,
        disk: DiskBase,
        relativeSegments: List<String>,
    ): Boolean {
        if (root.isHidden) {
            return true
        }
        return relativeSegments.indices.any { index ->
            val segments = relativeSegments.subList(0, index + 1)
            val checkPath = buildSharedPath(root.path, segments, disk.pathSeparator)
            getSharedFileInfo(root, disk, checkPath, segments).getOrNull()?.isHidden == true
        }
    }

    private suspend fun ApplicationCall.respondShareForbidden(message: String) {
        if (isApiRequest()) {
            respond(HttpStatusCode.Forbidden, message)
        } else {
            respond(HttpStatusCode.Forbidden, message)
        }
    }

    private suspend fun ApplicationCall.downloadSharedFile(
        root: FileSimpleInfo,
        disk: DiskBase,
        file: FileSimpleInfo,
        path: String,
    ) {
        when (disk) {
            is Local -> downloadFile(path)
            is Device,
            is Share -> respondSharedByteRangeDownload(disk, file.withSharedProtocol(root), path)
            else -> respond(HttpStatusCode.BadRequest, "当前磁盘不支持链接下载")
        }
    }

    private suspend fun ApplicationCall.respondSharedByteRangeDownload(
        disk: DiskBase,
        file: FileSimpleInfo,
        path: String,
    ) {
        response.header(
            HttpHeaders.ContentDisposition,
            ContentDisposition.Attachment.withParameter(
                ContentDisposition.Parameters.FileName,
                file.name
            ).toString()
        )
        response.header(HttpHeaders.CacheControl, "no-cache, no-store, must-revalidate")
        response.header(HttpHeaders.AcceptRanges, "bytes")

        val fileSize = file.size.coerceAtLeast(0L)
        val range = parseRangeHeader(request.header(HttpHeaders.Range), fileSize)
        if (fileSize == 0L) {
            response.header(HttpHeaders.ContentLength, "0")
            respondBytes(byteArrayOf(), ContentType.Application.OctetStream)
            return
        }

        val start = range?.first ?: 0L
        val endInclusive = range?.last ?: (fileSize - 1)
        val contentLength = endInclusive - start + 1
        if (range != null) {
            response.status(HttpStatusCode.PartialContent)
            response.header(HttpHeaders.ContentRange, "bytes $start-$endInclusive/$fileSize")
        }
        response.header(HttpHeaders.ContentLength, contentLength.toString())
        respondBytesWriter(
            contentType = ContentType.Application.OctetStream,
            contentLength = contentLength
        ) {
            streamSharedFileRange(disk, path, start, endInclusive + 1)
        }
    }

    private suspend fun ByteWriteChannel.streamSharedFileRange(
        disk: DiskBase,
        path: String,
        startOffset: Long,
        endOffset: Long,
    ) = coroutineScope {
        var nextReadOffset = startOffset
        var nextWriteOffset = startOffset
        val pendingReads = mutableMapOf<Long, Deferred<ByteArray>>()

        fun launchRead(offset: Long): Deferred<ByteArray> {
            val nextOffset = minOf(offset + MAX_LENGTH.toLong(), endOffset)
            return async(Dispatchers.Default) {
                val bytes = readSharedFileRange(disk, path, offset, nextOffset)
                    .getOrElse { error -> throw error }
                val expectedSize = (nextOffset - offset).toInt()
                if (bytes.size != expectedSize) {
                    throw Exception(
                        "读取文件范围长度不匹配: expect=$expectedSize, actual=${bytes.size}, range=$offset-$nextOffset"
                    )
                }
                bytes
            }
        }

        fun fillPrefetchWindow() {
            while (
                nextReadOffset < endOffset &&
                pendingReads.size < SHARED_DOWNLOAD_PREFETCH_CHUNKS
            ) {
                val offset = nextReadOffset
                pendingReads[offset] = launchRead(offset)
                nextReadOffset = minOf(offset + MAX_LENGTH.toLong(), endOffset)
            }
        }

        fillPrefetchWindow()
        while (nextWriteOffset < endOffset) {
            val bytes = pendingReads.remove(nextWriteOffset)?.await()
                ?: throw Exception("读取文件范围失败")
            writeFully(bytes)
            nextWriteOffset += bytes.size
            fillPrefetchWindow()
        }
    }

    private suspend fun readSharedFileRange(
        disk: DiskBase,
        path: String,
        startOffset: Long,
        endOffset: Long,
    ): Result<ByteArray> {
        return when (disk) {
            is Device -> disk.files.readBytes(path, startOffset, endOffset)
            is Share -> {
                if (disk.protocol == ShareProtocol.Remote) {
                    disk.readBytes(path, startOffset, endOffset)
                } else {
                    Result.failure(Exception("系统分享应由本地下载处理"))
                }
            }

            else -> Result.failure(Exception("当前磁盘不支持范围读取"))
        }
    }

    private fun parseRangeHeader(rangeHeader: String?, fileSize: Long): LongRange? {
        if (rangeHeader == null || !rangeHeader.startsWith("bytes=") || fileSize <= 0) {
            return null
        }
        val rangeParts = rangeHeader.substring(6).split("-", limit = 2)
        if (rangeParts.size != 2) {
            return null
        }
        val start = rangeParts[0].toLongOrNull() ?: return null
        val end = if (rangeParts[1].isNotEmpty()) {
            rangeParts[1].toLongOrNull() ?: return null
        } else {
            fileSize - 1
        }
        if (start < 0 || end >= fileSize || start > end) {
            return null
        }
        return start..end
    }

    @OptIn(ExperimentalResourceApi::class)
    private suspend fun loadStaticResource(staticPath: String): StaticResource? {
        val bytes = runCatching {
            Res.readBytes("files/share-file/static/$staticPath")
        }.onFailure { error ->
            LogKit.w("静态资源加载失败: $staticPath, ${error.message}")
        }.getOrNull() ?: return null

        val resource = StaticResource(
            bytes = bytes,
            contentType = resolveContentType(staticPath),
            etag = "${staticPath}_${bytes.contentHashCode()}",
            size = bytes.size
        )
        return resource
    }

    @OptIn(ExperimentalResourceApi::class)
    private suspend fun loadShellTemplate(path: String): String? {
        return runCatching {
            Res.readBytes(path).decodeToString()
        }.onFailure { error ->
            LogKit.w("Shell 模板加载失败: $path, ${error.message}")
        }.getOrNull()
    }

    private suspend fun getSharedStyles(): String? {
        val resource = loadStaticResource("styles/shared-styles.css")
        if (resource == null) {
            LogKit.w("共享样式资源未找到: styles/shared-styles.css")
            return null
        }
        return runCatching { resource.bytes.decodeToString() }
            .onFailure { error ->
                LogKit.e("共享样式内容解码失败: ${error.message}", error)
            }
            .getOrNull()
    }

    private suspend fun getThemeConfigCss(): String {
        val colorSchemes = mainState.currentColorSchemes.value
        val lightScheme = colorSchemes?.light ?: getDefaultColorScheme(false)
        val darkScheme = colorSchemes?.dark ?: getDefaultColorScheme(true)
        val key = ThemeConfigCacheKey(
            lightHash = lightScheme.hashCode(),
            darkHash = darkScheme.hashCode()
        )

        themeCssMutex.withLock {
            val cached = cachedThemeCss
            if (cached != null && cached.key == key) {
                return cached.script
            }

            val script = ThemeConfigScriptBuilder.build(
                lightScheme = lightScheme,
                darkScheme = darkScheme
            )
            cachedThemeCss = CachedThemeConfigCss(key, script)
            return script
        }
    }

    private fun buildFaviconResource(): StaticResource {
        val colorSchemes = mainState.currentColorSchemes.value
        val lightScheme = colorSchemes?.light ?: getDefaultColorScheme(false)
        val darkScheme = colorSchemes?.dark ?: getDefaultColorScheme(true)
        val lightPrimary = lightScheme.primary.toHex()
        val darkPrimary = darkScheme.primary.toHex()

        val definition =
            svgIconDefinition(SvgIcon.Folder)
        val svg = if (definition != null) {
            buildString {
                append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"")
                append(definition.viewBox)
                append("\" role=\"img\" aria-hidden=\"true\" focusable=\"false\" width=\"64\" height=\"64\">")
                append("<style>:root{color-scheme:light dark;}path{fill:")
                append(lightPrimary)
                append(";}")
                if (!lightPrimary.equals(darkPrimary, ignoreCase = true)) {
                    append("@media (prefers-color-scheme: dark){path{fill:")
                        .append(darkPrimary)
                        .append(";}}")
                }
                append("</style>")
                definition.paths.forEach { path ->
                    append("<path d=\"")
                    append(path)
                    append("\"/>")
                }
                append("</svg>")
            }
        } else {
            "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 64 64\" role=\"img\" aria-hidden=\"true\" focusable=\"false\" width=\"64\" height=\"64\"><rect width=\"64\" height=\"64\" rx=\"12\" fill=\"$lightPrimary\"/></svg>"
        }

        val bytes = svg.encodeToByteArray()
        val etag = "favicon_${lightPrimary}_${darkPrimary}"
        return StaticResource(
            bytes = bytes,
            contentType = ContentType.Image.SVG,
            etag = etag,
            size = bytes.size
        )
    }

    private fun Color.toHex(): String {
        val argb = toArgb()
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return buildString(7) {
            append('#')
            append(r.toHexComponent())
            append(g.toHexComponent())
            append(b.toHexComponent())
        }
    }

    private fun Int.toHexComponent(): String {
        val hex = toString(16).uppercase()
        return if (hex.length == 1) "0$hex" else hex
    }

    private fun resolveContentType(staticPath: String): ContentType {
        return when {
            staticPath.endsWith(".css") -> ContentType.Text.CSS
            staticPath.endsWith(".js") -> ContentType.Text.JavaScript
            staticPath.endsWith(".png") -> ContentType.Image.PNG
            staticPath.endsWith(".jpg") || staticPath.endsWith(".jpeg") -> ContentType.Image.JPEG
            staticPath.endsWith(".svg") -> ContentType.Image.SVG
            staticPath.endsWith(".ico") -> ContentType.Image.XIcon
            staticPath.endsWith(".woff2") -> ContentType.parse("font/woff2")
            staticPath.endsWith(".woff") -> ContentType.parse("font/woff")
            staticPath.endsWith(".ttf") -> ContentType.parse("font/ttf")
            staticPath.endsWith(".eot") -> ContentType.parse("application/vnd.ms-fontobject")
            else -> ContentType.Application.OctetStream
        }
    }

    private data class ThemeConfigCacheKey(
        val lightHash: Int,
        val darkHash: Int
    )

    private data class CachedThemeConfigCss(
        val key: ThemeConfigCacheKey,
        val script: String
    )
}

data class StaticResource(
    val bytes: ByteArray,
    val contentType: ContentType,
    val etag: String,
    val size: Int
)

private val LINK_SHARE_DEVICE_KEY = AttributeKey<Device>("LinkShareDevice")
private val LINK_SHARE_AUTHORIZATION_KEY = AttributeKey<LinkShareAuthorization>("LinkShareAuthorization")
private val LINK_SHARE_SESSION_TOKEN_KEY = AttributeKey<String>("LinkShareSessionToken")
private const val LINK_SHARE_AUTH_PATH = "/auth"
private const val LINK_SHARE_CLIENT_COOKIE = "FileManagerLinkShareClient"
private const val LINK_SHARE_SESSION_COOKIE = "FileManagerLinkShareSession"
private const val LINK_SHARE_SESSION_HEADER = "X-FileManager-Link-Session"
private const val LINK_SHARE_TICKET_QUERY = "ticket"
private const val LINK_SHARE_CLIENT_COOKIE_MAX_AGE_SECONDS = 12 * 60 * 60
private const val LINK_SHARE_SESSION_COOKIE_MAX_AGE_SECONDS = 12 * 60 * 60
private const val SHARED_DOWNLOAD_PREFETCH_CHUNKS = 4
private const val HTTP_SHARE_UPLOAD_CHUNK_SIZE = MAX_LENGTH

private enum class ShareUploadItemType {
    File,
    Directory
}

private data class ShareUploadItem(
    val type: ShareUploadItemType,
    val relativePath: String,
    val segments: List<String>,
)

private data class ShareUploadTarget(
    val root: FileSimpleInfo,
    val disk: DiskBase,
    val path: String,
)

private data class ShareUploadRequest(
    val target: ShareUploadTarget,
    val item: ShareUploadItem,
    val destinationPath: String,
    val overwrite: Boolean,
    val declaredSize: Long,
)
