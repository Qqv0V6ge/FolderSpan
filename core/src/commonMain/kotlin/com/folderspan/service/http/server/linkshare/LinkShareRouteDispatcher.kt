package com.folderspan.service.http.server.linkshare

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.localization.ResolvedAppLanguage
import com.folderspan.localization.resolveBrowserLanguage
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.data.main.share.Share
import com.folderspan.data.main.share.ShareProtocol
import com.folderspan.extensions.parsePath
import com.folderspan.extensions.randomString
import com.folderspan.extensions.withSharedProtocol
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.DestinationOperation
import com.folderspan.security.ContainedDestination
import com.folderspan.security.LocalFileStagingTransaction
import com.folderspan.security.NoFollowPolicy
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.HttpHeaderText
import com.folderspan.security.ShellArtifactTarget
import com.folderspan.security.ShellArtifactValueCodec
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.security.checkedTransferEndOffset
import com.folderspan.security.constantTimeTextEquals
import com.folderspan.security.platformDestinationContainment
import com.folderspan.security.parentOrNull
import com.folderspan.security.platformHandleBoundLocalPathAccess
import com.folderspan.security.requireDeclaredTransferBytes
import com.folderspan.security.secureRandomToken
import com.folderspan.service.data.RenameInfo
import com.folderspan.service.file.DeviceFileClient
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import com.folderspan.service.http.server.LinkSharePageConfig
import com.folderspan.service.http.server.buildLinkShareBaseUrl
import com.folderspan.service.http.server.buildLinkShareHttpsConsentKey
import com.folderspan.service.http.server.templates.HtmlTemplates
import com.folderspan.service.http.server.templates.PageAssets
import com.folderspan.service.http.server.templates.ThemeConfigScriptBuilder
import com.folderspan.service.http.server.templates.SvgIcon
import com.folderspan.service.http.server.templates.route.BreadcrumbItem
import com.folderspan.service.http.server.templates.svgIconDefinition
import com.folderspan.service.http.tls.currentDeviceTlsFingerprint
import com.folderspan.service.path.defaultDirectoryListLimiter
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.LinkShareAuthorization
import com.folderspan.ui.state.file.LinkShareSession
import com.folderspan.ui.state.file.LinkShareUploadPermissionRequestResult
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.theme.getDefaultColorScheme
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.NaturalOrderComparator
import com.folderspan.utils.PathUtils
import com.folderspan.utils.parseBrowser
import com.folderspan.utils.parseOperatingSystem
import com.folderspan.shared.generated.resources.Res
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.html.HTML
import kotlinx.html.html
import kotlinx.html.stream.createHTML
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock

interface LinkSharePlatformFileResponder {
    suspend fun downloadLocalFile(
        filePath: String,
        request: LinkShareHttpRequest,
        secureDestination: ContainedDestination? = null,
    ): LinkShareHttpResponse
}

private const val LINK_SHARE_LOCAL_LIST_MAX_CONCURRENT_REQUESTS = 24
private const val MAX_PENDING_UPLOAD_CLEANUP_PATHS = 64
private const val PENDING_UPLOAD_TRANSACTION_TTL_MS = 30L * 60L * 1000L
private val linkShareLocalListLimiter = defaultDirectoryListLimiter(
    maxConcurrency = LINK_SHARE_LOCAL_LIST_MAX_CONCURRENT_REQUESTS,
)

private suspend fun listLocalSharedFiles(path: String): Result<List<FileSimpleInfo>> {
    return linkShareLocalListLimiter.withPermit {
        withContext(Dispatchers.Default) {
            PathUtils.getFileAndFolder(path)
        }
    }
}

class LinkShareRouteDispatcher(
    private val fileShareState: FileShareState,
    private val platformFileResponder: LinkSharePlatformFileResponder,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val maxDeclaredUploadBytes: Long = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
) : KoinComponent {
    private val mainState: MainState by inject()
    private val themeCssMutex = Mutex()
    private var cachedThemeCss: CachedThemeConfigCss? = null
    private val uploadCleanupMutex = Mutex()
    private val cancellableUploadPaths = linkedMapOf<String, PendingShareUpload>()
    private val passwordAttemptLimiter = LinkSharePasswordAttemptLimiter()
    private var configuredHttpPort: Int? = null
    private var configuredHttpsPort: Int? = null

    init {
        require(maxDeclaredUploadBytes > 0L)
    }

    private val router = LinkShareHttpRouter.build {
        exact("GET", "/favicon.ico") { exchange -> handleFavicon(exchange) }
        prefix("GET", "/static") { exchange -> handleStatic(exchange) }
        exact("POST", LINK_SHARE_AUTH_PATH) { exchange -> handlePasswordAuth(exchange) }
        exact("GET", "/api/share/upload-check") { exchange -> handleShareUploadCheck(exchange) }
        exact("POST", "/api/share/upload-permission/request") { exchange -> handleShareUploadPermissionRequest(exchange) }
        exact("POST", "/api/share/upload") { exchange -> handleShareUpload(exchange) }
        exact("POST", "/api/share/upload-cancel") { exchange -> handleShareUploadCancel(exchange) }
        root("GET") { exchange -> handleRoot(exchange) }
        fallback("GET") { exchange -> handleSharedPath(exchange) }
    }

    fun configurePorts(httpPort: Int, httpsPort: Int?) {
        configuredHttpPort = httpPort.takeIf { item -> item in 1..65535 }
        configuredHttpsPort = httpsPort?.takeIf { item -> item in 1..65535 }
    }

    suspend fun dispatch(request: LinkShareHttpRequest): LinkShareHttpResponse {
        if (!request.scheme.equals("https", ignoreCase = true)) {
            return LinkShareHttpResponse.text(
                statusCode = 426,
                text = "HTTPS Required",
                headers = listOf(
                    LinkShareHttpHeader("Connection", "close"),
                    LinkShareHttpHeader("Cache-Control", "no-store"),
                    LinkShareHttpHeader("Upgrade", "TLS/1.2, HTTP/1.1"),
                ),
            )
        }
        if (request.queryParameters.keys.any { it.equals("pwd", ignoreCase = true) }) {
            return LinkShareHttpResponse.text(
                statusCode = 400,
                text = "Legacy credential URL rejected",
                headers = listOf(
                    LinkShareHttpHeader("Cache-Control", "no-store"),
                    LinkShareHttpHeader("Referrer-Policy", "no-referrer"),
                ),
            )
        }
        val corsPreflight = LinkShareHttpHeaderPolicies.corsPreflightResponse(request)
        if (corsPreflight != null) {
            return corsPreflight.withCommonHeaders(request)
        }

        return try {
            val pageConfig = request.buildLinkSharePageConfig()
            val exchange = LinkShareHttpExchange(request)
            if (requiresLinkShareDeviceGuard(request)) {
                val guardResponse = prepareLinkShareAccess(exchange, pageConfig)
                if (guardResponse != null) {
                    return guardResponse.withExchangeCookies(exchange).withCommonHeaders(request)
                }
            }
            router.dispatch(exchange).withExchangeCookies(exchange).withCommonHeaders(request)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            LogKit.e("链接分享请求处理异常: ${error.message}", error)
            LinkShareHttpResponse.text(500, "服务处理异常").withCommonHeaders(request)
        }
    }

    private fun requiresLinkShareDeviceGuard(request: LinkShareHttpRequest): Boolean {
        return request.path != "/favicon.ico" && !request.path.startsWith("/static/")
    }

    private suspend fun prepareLinkShareAccess(
        exchange: LinkShareHttpExchange,
        pageConfig: LinkSharePageConfig,
    ): LinkShareHttpResponse? {
        val request = exchange.request
        val rawDevice = request.getClientDeviceInfo()
        if (rawDevice == null) {
            LogKit.w("链接分享设备信息无效，缺少 User-Agent")
            return LinkShareHttpResponse.bytes(statusCode = 403)
        }

        val clientId = request.resolveLinkShareClientId()
        val device = rawDevice.copy(id = clientId)
        exchange.put(LINK_SHARE_DEVICE_KEY, device)
        exchange.put(LINK_SHARE_PENDING_COOKIE_KEY, linkShareCookie(
            request = request,
            name = LINK_SHARE_CLIENT_COOKIE,
            value = clientId,
            maxAge = LINK_SHARE_CLIENT_COOKIE_MAX_AGE_SECONDS
        ))

        if (fileShareState.isRejectedLinkShareDevice(device)) {
            LogKit.w("链接分享设备请求被拒绝：$device")
            return if (request.isApiRequest()) {
                LinkShareHttpResponse.text(403, "访问请求已被拒绝")
            } else {
                val pageAssets = getPageAssets()
                htmlResponse(403) {
                    HtmlTemplates.requestRejectedPage(assets = pageAssets)(this)
                }
            }
        }

        if (request.path == LINK_SHARE_AUTH_PATH) {
            return null
        }

        val fingerprint = request.buildLinkShareTokenFingerprint()
        val passwordHeader = request.header(LINK_SHARE_PASSWORD_HEADER)
        if (passwordHeader != null) {
            beginPasswordAttemptOrResponse(request)?.let { response -> return response }
            val configuredPassword = fileShareState.connectPassword.value
            if (
                configuredPassword.isEmpty() ||
                !constantTimeTextEquals(passwordHeader, configuredPassword)
            ) {
                LogKit.w("链接分享密码头认证失败")
                return LinkShareHttpResponse.text(401, "请输入正确密码！")
            }
            passwordAttemptLimiter.recordSuccess(request.remoteHost)
            val defaults = fileShareState.resolveLinkShareDefaults()
            val passwordSession = fileShareState.issueLinkShareSession(
                clientId = device.id,
                fingerprint = fingerprint,
                allowHidden = defaults.allowHidden,
                allowUpload = defaults.allowUpload,
                files = defaults.files,
            )
            fileShareState.authorizeLinkShareDevice(
                device = device,
                allowHidden = defaults.allowHidden,
                allowUpload = defaults.allowUpload,
                files = defaults.files,
                revokeExistingSessions = false,
            )
            exchange.put(LINK_SHARE_AUTHORIZATION_KEY, passwordSession.authorization())
            exchange.put(LINK_SHARE_SESSION_TOKEN_KEY, passwordSession.token)
            exchange.put(
                LINK_SHARE_PENDING_SESSION_COOKIE_KEY,
                linkShareSessionCookie(request, passwordSession.token),
            )
            fileShareState.removePendingLinkShareDevice(device.id)
            return null
        }
        val redeemedTicket = fileShareState.consumeLinkShareTicket(request.query(LINK_SHARE_TICKET_QUERY))
        if (redeemedTicket != null) {
            val session = fileShareState.issueLinkShareSession(
                clientId = device.id,
                fingerprint = fingerprint,
                allowHidden = redeemedTicket.allowHidden,
                allowUpload = redeemedTicket.allowUpload,
                files = redeemedTicket.files
            )
            fileShareState.authorizeLinkShareDevice(
                device = device,
                access = redeemedTicket.access,
                revokeExistingSessions = false
            )
            exchange.put(LINK_SHARE_PENDING_SESSION_COOKIE_KEY, linkShareSessionCookie(request, session.token))
            fileShareState.removePendingLinkShareDevice(device.id)
            LogKit.i("链接分享 ticket 已兑换: clientId=${device.id}")
            return LinkShareHttpResponse.redirect(sanitizeLinkShareRedirect(request.path))
        }

        val session = request.resolveLinkShareSession(device.id, fingerprint)
        if (session != null) {
            fileShareState.authorizeLinkShareDevice(
                device = device,
                access = session.access,
                revokeExistingSessions = false,
                clearUploadRequestState = false
            )
            exchange.put(LINK_SHARE_AUTHORIZATION_KEY, session.authorization())
            exchange.put(LINK_SHARE_SESSION_TOKEN_KEY, session.token)
            fileShareState.removePendingLinkShareDevice(device.id)
            return null
        }

        val approvedFiles = fileShareState.getAuthorizedLinkShareDevice(device.id)
        if (approvedFiles != null) {
            val approvedSession = fileShareState.issueLinkShareSession(
                clientId = device.id,
                fingerprint = fingerprint,
                allowHidden = approvedFiles.allowHidden,
                allowUpload = approvedFiles.allowUpload,
                files = approvedFiles.files
            )
            exchange.put(LINK_SHARE_PENDING_SESSION_COOKIE_KEY, linkShareSessionCookie(request, approvedSession.token))
            exchange.put(LINK_SHARE_AUTHORIZATION_KEY, approvedSession.authorization())
            exchange.put(LINK_SHARE_SESSION_TOKEN_KEY, approvedSession.token)
            fileShareState.removePendingLinkShareDevice(device.id)
            LogKit.i("链接分享已批准并签发会话: clientId=${device.id}")
            return null
        }

        if (fileShareState.autoApprove.value) {
            val defaults = fileShareState.resolveLinkShareDefaults()
            val autoSession = fileShareState.issueLinkShareSession(
                clientId = device.id,
                fingerprint = fingerprint,
                allowHidden = defaults.allowHidden,
                allowUpload = defaults.allowUpload,
                files = defaults.files
            )
            fileShareState.authorizeLinkShareDevice(
                device = device,
                allowHidden = defaults.allowHidden,
                allowUpload = defaults.allowUpload,
                files = defaults.files,
                revokeExistingSessions = false
            )
            exchange.put(LINK_SHARE_PENDING_SESSION_COOKIE_KEY, linkShareSessionCookie(request, autoSession.token))
            exchange.put(LINK_SHARE_AUTHORIZATION_KEY, autoSession.authorization())
            exchange.put(LINK_SHARE_SESSION_TOKEN_KEY, autoSession.token)
            LogKit.i("自动批准链接分享并签发会话: clientId=${device.id}")
            return null
        }

        if (fileShareState.connectPassword.value.isNotEmpty()) {
            return if (request.isApiRequest()) {
                LogKit.w("链接分享未认证(API)")
                LinkShareHttpResponse.text(401, "请输入正确密码！")
            } else {
                LogKit.w("链接分享未认证(HTML)")
                respondPasswordPage("请输入正确密码！", request.path)
            }
        }

        if (!fileShareState.pendingLinkShareDevices.contains(device)) {
            fileShareState.addPendingLinkShareDevice(device)
            LogKit.d("加入待授权列表: $device")
        }
        return null
    }

    private suspend fun handlePasswordAuth(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
        val request = exchange.request
        val clientRequest = exchange.getOrNull(LINK_SHARE_DEVICE_KEY)
            ?: return LinkShareHttpResponse.text(403, "设备信息无效")
        val bodyLimit = NetworkSecurityDefaults.networkWork.maxPreAuthBodyBytes
        if ((request.body.contentLength ?: request.body.remainingBytes ?: 0L) > bodyLimit) {
            request.body.discard()
            return LinkShareHttpResponse.text(413, "认证请求体过大")
        }
        beginPasswordAttemptOrResponse(request)?.let { response ->
            request.body.discard()
            return response
        }
        val bodyText = try {
            request.readBodyText(maxBytes = bodyLimit)
        } catch (_: SecurityBoundaryException) {
            request.body.discard()
            return LinkShareHttpResponse.text(413, "认证请求体过大")
        }
        val form = parseLinkShareQueryParameters(bodyText)
        val redirectTo = sanitizeLinkShareRedirect(form["redirect"]?.firstOrNull())
        val password = form["pwd"]?.firstOrNull().orEmpty()
        if (
            fileShareState.connectPassword.value.isEmpty() ||
            !constantTimeTextEquals(password, fileShareState.connectPassword.value)
        ) {
            LogKit.w("链接分享密码错误")
            return respondPasswordPage("请输入正确密码！", redirectTo)
        }

        passwordAttemptLimiter.recordSuccess(request.remoteHost)
        val defaults = fileShareState.resolveLinkShareDefaults()
        val session = fileShareState.issueLinkShareSession(
            clientId = clientRequest.id,
            fingerprint = request.buildLinkShareTokenFingerprint(),
            allowHidden = defaults.allowHidden,
            allowUpload = defaults.allowUpload,
            files = defaults.files
        )
        fileShareState.authorizeLinkShareDevice(
            device = clientRequest,
            allowHidden = defaults.allowHidden,
            allowUpload = defaults.allowUpload,
            files = defaults.files,
            revokeExistingSessions = false
        )
        exchange.put(LINK_SHARE_PENDING_SESSION_COOKIE_KEY, linkShareSessionCookie(request, session.token))
        fileShareState.removePendingLinkShareDevice(clientRequest.id)
        LogKit.d("链接分享密码验证通过并签发会话: clientId=${clientRequest.id}")
        return LinkShareHttpResponse.redirect(redirectTo)
    }

    private suspend fun handleRoot(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
        val request = exchange.request
        val clientRequest = exchange.getOrNull(LINK_SHARE_DEVICE_KEY) ?: request.getClientDeviceInfo()
            ?: return LinkShareHttpResponse.bytes(statusCode = 403)
        LogKit.i("链接分享请求 GET / 来自设备: id=${clientRequest.id}, name=${clientRequest.name}, type=${clientRequest.type}")
        fileShareState.requestLogFor(clientRequest).addPath("/")

        val sharedFileInfo = exchange.getOrNull(LINK_SHARE_AUTHORIZATION_KEY)
        val files = sharedFileInfo?.files?.let { fileShareState.filterShareableFiles(it) } ?: listOf()
        if (files.isEmpty() && fileShareState.connectPassword.value.isEmpty()) {
            if (request.isApiRequest()) {
                LogKit.d("文件准备中(API)")
                return LinkShareHttpResponse.text(401, "文件准备中")
            }
            LogKit.d("文件准备中(HTML)")
            val pageAssets = getPageAssets()
            return htmlResponse {
                HtmlTemplates.waitingPage(assets = pageAssets)(this)
            }
        }

        val search = request.query("search")
        val visibleFiles = files.filter { file ->
            val searchMatch = file.name.contains(search.orEmpty())
            val visibilityMatch = sharedFileInfo?.allowHidden == true || !file.isHidden
            searchMatch && visibilityMatch
        }
        if (visibleFiles.size > NetworkSecurityDefaults.networkWork.maxParsedItems) {
            return LinkShareHttpResponse.text(413, "共享条目数量超过限制")
        }
        if (!request.isApiRequest() && search.isNullOrEmpty() && visibleFiles.size == 1) {
            val sharedRoot = visibleFiles.first()
            if (sharedRoot.isDirectory) {
                LogKit.d("单目录分享，打开目录: ${sharedRoot.path}")
                return LinkShareHttpResponse.redirect("/${sharedRoot.name}".urlPath())
            }

            val shareDisk = fileShareState.resolveLinkShareDisk(sharedRoot)
            if (shareDisk != null && fileShareState.isLinkShareFileAllowed(sharedRoot)) {
                LogKit.i("单文件分享，直接下载: ${sharedRoot.path}")
                return downloadSharedFile(
                    root = sharedRoot,
                    disk = shareDisk,
                    file = sharedRoot,
                    relativeSegments = emptyList(),
                    request = request,
                )
            }
        }

        LogKit.d("根目录列表: count=${visibleFiles.size}")
        return respondByRequestType(
            exchange = exchange,
            search = search,
            files = visibleFiles
                .map { file -> file.withCopy(path = "/${file.name}".urlPath()) }
                .sortedWith(compareByDescending<FileSimpleInfo> { item -> item.isDirectory }.then(NaturalOrderComparator()))
        )
    }

    private suspend fun handleSharedPath(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
        val request = exchange.request
        val clientRequest = exchange.getOrNull(LINK_SHARE_DEVICE_KEY) ?: request.getClientDeviceInfo()
            ?: return LinkShareHttpResponse.bytes(statusCode = 403)
        val urlPath = request.path
        LogKit.i("链接分享请求 GET $urlPath 来自设备: id=${clientRequest.id}, name=${clientRequest.name}, type=${clientRequest.type}")
        fileShareState.requestLogFor(clientRequest).addPath(urlPath)

        val authorizedFiles = exchange.getOrNull(LINK_SHARE_AUTHORIZATION_KEY)
        if (authorizedFiles == null) {
            LogKit.w("具体路径未授权访问，重定向到根目录: $urlPath")
            return if (request.isApiRequest()) {
                LinkShareHttpResponse.text(403, "未授权访问")
            } else {
                LinkShareHttpResponse.redirect("/")
            }
        }

        val rawParentFileSimpleInfo = authorizedFiles.files.find { item -> urlPath.matchesSharedRoot(item) }
        if (rawParentFileSimpleInfo != null && !fileShareState.isLinkShareFileAllowed(rawParentFileSimpleInfo)) {
            LogKit.w("无权分享该磁盘文件: $urlPath")
            return respondShareForbidden("无权分享该路径")
        }

        val files = fileShareState.filterShareableFiles(authorizedFiles.files)
        val parentFileSimpleInfo = files.find { item -> urlPath.matchesSharedRoot(item) }
        if (parentFileSimpleInfo == null) {
            LogKit.w("共享路径不存在，重定向到根目录: $urlPath")
            return if (request.isApiRequest()) {
                LinkShareHttpResponse.text(404, "路径不存在")
            } else {
                LinkShareHttpResponse.redirect("/")
            }
        }
        val shareDisk = fileShareState.resolveLinkShareDisk(parentFileSimpleInfo)
        if (!fileShareState.isLinkShareFileAllowed(parentFileSimpleInfo) || shareDisk == null) {
            LogKit.w("链接分享磁盘不可用或无权限: $urlPath")
            return respondShareForbidden("无权分享该路径")
        }

        val pathSegments = urlPath.parsePath()
        val relativeSegments = resolveSharedRelativeSegments(parentFileSimpleInfo, pathSegments)
            ?: return LinkShareHttpResponse.text(400, "路径无效")
        val path = resolveContainedSharedPath(
            root = parentFileSimpleInfo,
            disk = shareDisk,
            relativeSegments = relativeSegments,
            operation = DestinationOperation.Read,
        ).getOrElse {
            LogKit.w("共享路径越界或包含符号链接: $urlPath")
            return respondShareForbidden("无权访问该路径")
        }
        val fileSimpleInfoResult = getSharedFileInfo(
            root = parentFileSimpleInfo,
            disk = shareDisk,
            path = path,
            relativeSegments = relativeSegments
        ).getOrNull()

        if (fileSimpleInfoResult == null) {
            if (shareDisk is Local && path.startsWith("content://")) {
                LogKit.i("下载文件(内容Uri): $path")
                return platformFileResponder.downloadLocalFile(path, request)
            }
            if (request.isApiRequest()) {
                LogKit.w("API 请求文件不存在: $path")
                return LinkShareHttpResponse.text(404, "文件不存在")
            }
            LogKit.w("HTML 请求文件不存在，重定向到根目录: $path")
            return LinkShareHttpResponse.redirect("/")
        }

        if (!authorizedFiles.allowHidden && containsHiddenSharedPath(
                root = parentFileSimpleInfo,
                disk = shareDisk,
                relativeSegments = relativeSegments
            )
        ) {
            LogKit.w("无权访问隐藏文件: $urlPath")
            return respondHiddenFileForbidden(request)
        }

        if (!fileSimpleInfoResult.isDirectory) {
            LogKit.i("下载文件: ${fileSimpleInfoResult.path}")
            return downloadSharedFile(
                root = parentFileSimpleInfo,
                disk = shareDisk,
                file = fileSimpleInfoResult,
                relativeSegments = relativeSegments,
                request = request,
            )
        }

        val search = request.query("search")
        val fileListResult = getSharedFileList(parentFileSimpleInfo, shareDisk, path)
        val fileSimpleInfos = fileListResult.getOrElse { error ->
            val status = if (error is SecurityBoundaryException) 413 else 500
            return LinkShareHttpResponse.text(status, error.message ?: "目录读取失败")
        }
            .filter { file ->
                val searchMatch = file.name.contains(search.orEmpty())
                val visibilityMatch = authorizedFiles.allowHidden || !file.isHidden
                searchMatch && visibilityMatch
            }
            .map { file -> file.withCopy(path = "$urlPath/${file.name}".urlPath()) }
            .sortedWith(compareByDescending<FileSimpleInfo> { item -> item.isDirectory }.then(NaturalOrderComparator()))

        LogKit.d("目录浏览: path=$path")
        return respondByRequestType(exchange, search, fileSimpleInfos)
    }

    private fun handleFavicon(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
        val favicon = buildFaviconResource()
        val incomingEtag = exchange.request.header("If-None-Match")
        if (incomingEtag != null && incomingEtag == favicon.etag) {
            return LinkShareHttpResponse.bytes(statusCode = 304)
        }
        return LinkShareHttpResponse.bytes(
            bytes = favicon.bytes,
            contentType = favicon.contentType,
            headers = listOf(
                LinkShareHttpHeader("Cache-Control", "public, max-age=86400, immutable"),
                LinkShareHttpHeader("ETag", favicon.etag),
                LinkShareHttpHeader("Content-Length", favicon.bytes.size.toString()),
            ),
        )
    }

    private suspend fun handleStatic(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
        val requestPath = exchange.request.path
        if (!requestPath.startsWith("/static/")) {
            return LinkShareHttpResponse.bytes(statusCode = 404)
        }
        val rawStaticPath = requestPath.removePrefix("/static/")
        if (rawStaticPath.isBlank() || '\\' in rawStaticPath) {
            return LinkShareHttpResponse.bytes(statusCode = 404)
        }
        val staticPath = runCatching {
            UntrustedRelativePath.parse(rawStaticPath).normalized
        }.getOrElse {
            return LinkShareHttpResponse.bytes(statusCode = 404)
        }
        if (staticPath == "theme-config.css") {
            return try {
                LinkShareHttpResponse.text(
                    text = getThemeConfigCss(),
                    contentType = "text/css",
                    headers = LinkShareHttpHeaderPolicies.staticResponseHeaders(staticPath),
                )
            } catch (error: Throwable) {
                LogKit.e("生成主题样式失败: ${error.message}", error)
                LinkShareHttpResponse.bytes(statusCode = 500)
            }
        }

        val resource = loadStaticResource(staticPath) ?: return LinkShareHttpResponse.bytes(statusCode = 404)
        val incomingEtag = exchange.request.header("If-None-Match")
        if (incomingEtag != null && incomingEtag == resource.etag) {
            return LinkShareHttpResponse.bytes(statusCode = 304)
        }
        return LinkShareHttpResponse.bytes(
            bytes = resource.bytes,
            contentType = resource.contentType,
            headers = LinkShareHttpHeaderPolicies.staticResponseHeaders(
                staticPath = staticPath,
                etag = resource.etag,
                contentLength = resource.size.toLong()
            ),
        )
    }

    private suspend fun respondByRequestType(
        exchange: LinkShareHttpExchange,
        search: String?,
        files: List<FileSimpleInfo>,
    ): LinkShareHttpResponse {
        val request = exchange.request
        return if (request.isApiRequest()) {
            LogKit.d("API 列表响应: count=${files.size}")
            LinkShareHttpResponse.text(
                text = Json.encodeToString(files),
                contentType = "application/json",
            )
        } else {
            val pageAssets = getPageAssets()
            val scripts = mapOf(
                "Bash" to Pair("sh", readShellFile(request, "files/share-file/shell/script.sh", exchange)),
                "PowerShell" to Pair("ps1", readShellFile(request, "files/share-file/shell/script.ps1", exchange)),
                "CMD" to Pair("bat", readShellFile(request, "files/share-file/shell/script.bat", exchange))
            )
            LogKit.d("HTML 列表响应: count=${files.size}")
            val breadcrumbs = buildBreadcrumbs(request.path)
            val authorization = exchange.getOrNull(LINK_SHARE_AUTHORIZATION_KEY)
            val normalizedUploadTarget = normalizeUploadTargetPath(request.path)
            val allowUpload = authorization?.allowUpload == true && normalizedUploadTarget != "/"
            val canRequestUpload = authorization?.allowUpload == false && normalizedUploadTarget != "/"
            htmlResponse {
                HtmlTemplates.indexPage(
                    search = search,
                    files = files,
                    scripts = scripts,
                    breadcrumbs = breadcrumbs,
                    allowUpload = allowUpload,
                    canRequestUpload = canRequestUpload,
                    linkSharePageConfig = request.buildLinkSharePageConfig(),
                    assets = pageAssets
                )(this)
            }
        }
    }

    private suspend fun handleShareUploadCheck(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
        val request = resolveShareUploadRequestOrRespond(exchange) ?: return exchange.responseOrForbidden()
        val destinationPath = request.resolveContainedDestination(DestinationOperation.Read)
            .getOrElse { return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接") }
        val localDestination = if (request.target.disk is Local) {
            request.resolveLocalDestination(DestinationOperation.Read)
                .getOrElse { return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接") }
        } else {
            null
        }
        val existing = getUploadExistingInfo(request.target.disk, destinationPath, localDestination)
        return LinkShareHttpResponse.text(
            text = """{"exists":${existing != null},"isDirectory":${existing?.isDirectory == true}}""",
            contentType = "application/json",
        )
    }

    private fun handleShareUploadPermissionRequest(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
        val request = exchange.request
        ensureShareUploadApiRequest(request)?.let { response -> return response }
        val device = exchange.getOrNull(LINK_SHARE_DEVICE_KEY) ?: request.getClientDeviceInfo()
            ?: return LinkShareHttpResponse.text(403, "设备信息无效")
        val authorization = exchange.getOrNull(LINK_SHARE_AUTHORIZATION_KEY)
            ?: return LinkShareHttpResponse.text(403, "未授权访问")
        if (authorization.allowUpload) {
            return LinkShareHttpResponse.text(200, "已允许上传")
        }
        return when (fileShareState.requestLinkShareUploadPermission(device)) {
            LinkShareUploadPermissionRequestResult.Accepted ->
                LinkShareHttpResponse.text(202, "上传权限请求已提交")

            LinkShareUploadPermissionRequestResult.AlreadyPending ->
                LinkShareHttpResponse.text(202, "上传权限请求已在等待处理")

            LinkShareUploadPermissionRequestResult.AlreadyAllowed ->
                LinkShareHttpResponse.text(200, "已允许上传")

            LinkShareUploadPermissionRequestResult.Rejected ->
                LinkShareHttpResponse.text(403, "上传权限请求已被拒绝")

            LinkShareUploadPermissionRequestResult.NotAuthorized ->
                LinkShareHttpResponse.text(403, "未授权访问")
        }
    }

    private suspend fun handleShareUpload(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
        val request = resolveShareUploadRequestOrRespond(exchange) ?: return exchange.responseOrForbidden()
        var destinationPath = request.resolveContainedDestination(DestinationOperation.Write)
            .getOrElse { return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接") }
        val localTargetDestination = if (request.target.disk is Local) {
            request.resolveLocalDestination(
                if (request.item.type == ShareUploadItemType.File) {
                    DestinationOperation.Write
                } else {
                    DestinationOperation.Create
                }
            )
                .getOrElse { return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接") }
                ?: return LinkShareHttpResponse.text(403, "本地上传缺少句柄绑定目标")
        } else {
            null
        }
        val localTransaction = if (request.item.type == ShareUploadItemType.File && request.target.disk is Local) {
            runCatching {
                LocalFileStagingTransaction(
                    finalDestination = requireNotNull(localTargetDestination),
                    expectedBytes = request.declaredSize,
                    token = request.uploadId,
                )
            }.getOrElse { error -> return LinkShareHttpResponse.text(400, error.message ?: "上传事务无效") }
        } else {
            null
        }
        val deviceTransaction = if (request.item.type == ShareUploadItemType.File && request.target.disk is Device) {
            runCatching {
                DeviceUploadStagingTransaction(
                    device = request.target.disk,
                    finalPath = destinationPath,
                    expectedBytes = request.declaredSize,
                    token = request.uploadId,
                )
            }.getOrElse { error -> return LinkShareHttpResponse.text(400, error.message ?: "上传事务无效") }
        } else {
            null
        }
        val existing = getUploadExistingInfo(request.target.disk, destinationPath, localTargetDestination)
        val isChunkContinuation = request.isChunkContinuation()
        val stagingPath = localTransaction?.stagingPath ?: deviceTransaction?.stagingPath
        val existingUpload = if (isChunkContinuation && stagingPath != null) {
            getUploadExistingInfo(
                request.target.disk,
                stagingPath,
                localTransaction?.stagingDestination,
            )
        } else {
            existing
        }
        if (isChunkContinuation && existingUpload == null) {
            return LinkShareHttpResponse.text(409, "上传分片缺少起始文件")
        }
        if (isChunkContinuation && !hasUploadCleanupCandidate(request)) {
            return LinkShareHttpResponse.text(409, "上传分片不属于当前会话")
        }
        if (existing != null) {
            if (request.item.type == ShareUploadItemType.File && existing.isDirectory) {
                return LinkShareHttpResponse.text(409, "目标目录不能被文件覆盖")
            }
            if (isChunkContinuation && existing.isDirectory) {
                return LinkShareHttpResponse.text(409, "目标已存在")
            }
            if (!request.overwrite && !isChunkContinuation) {
                return LinkShareHttpResponse.text(409, "目标已存在")
            }
        }
        val claimedUploadTransaction = request.requiresUploadTransactionClaim()
        if (claimedUploadTransaction && !claimUploadCleanupCandidate(request)) {
            return LinkShareHttpResponse.text(409, "上传目标正由其他会话写入")
        }
        if (!isChunkContinuation && (localTransaction != null || deviceTransaction != null)) {
            val prepared = localTransaction?.prepare() ?: deviceTransaction?.prepare() ?: Result.success(Unit)
            if (prepared.isFailure) {
                if (claimedUploadTransaction) clearUploadCleanupCandidate(request)
                return LinkShareHttpResponse.text(500, prepared.exceptionOrNull()?.message ?: "创建上传暂存文件失败")
            }
        }
        if (existing != null && !isChunkContinuation && localTransaction == null && deviceTransaction == null) {
            val deletePathResult = request.resolveContainedDestination(DestinationOperation.Delete)
            if (deletePathResult.isFailure) {
                if (claimedUploadTransaction) clearUploadCleanupCandidate(request)
                return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接")
            }
            val deleteResult = deleteUploadDestination(
                disk = request.target.disk,
                path = deletePathResult.getOrThrow(),
                isDirectory = existing.isDirectory,
                localDestination = if (request.target.disk is Local) {
                    request.resolveLocalDestination(DestinationOperation.Delete)
                        .getOrElse {
                            if (claimedUploadTransaction) clearUploadCleanupCandidate(request)
                            return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接")
                        }
                } else {
                    null
                },
            )
            if (deleteResult.isFailure || !deleteResult.getOrDefault(false)) {
                if (claimedUploadTransaction) clearUploadCleanupCandidate(request)
                return LinkShareHttpResponse.text(500, deleteResult.exceptionOrNull()?.message ?: "覆盖旧文件失败")
            }
        }

        val writeResult = when (request.item.type) {
            ShareUploadItemType.Directory -> {
                destinationPath = request.resolveContainedDestination(DestinationOperation.Create)
                    .getOrElse { return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接") }
                createUploadDirectory(request.target.disk, destinationPath, localTargetDestination)
            }
            ShareUploadItemType.File -> {
                val writePathResult = request.resolveContainedDestination(DestinationOperation.Write)
                if (writePathResult.isFailure) {
                    if (claimedUploadTransaction) clearUploadCleanupCandidate(request)
                    return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接")
                }
                destinationPath = stagingPath ?: writePathResult.getOrThrow()
                writeUploadFile(
                    uploadRequest = request.copy(destinationPath = destinationPath),
                    httpRequest = exchange.request,
                    localDestination = localTransaction?.stagingDestination,
                )
            }
        }

        if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
            localTransaction?.rollback()
            deviceTransaction?.rollback()
            if (claimedUploadTransaction || stagingPath != null) clearUploadCleanupCandidate(request)
            return LinkShareHttpResponse.text(500, writeResult.exceptionOrNull()?.message ?: "上传失败")
        }

        if (stagingPath != null && request.contentRange?.isLast != false) {
            val committed = localTransaction?.commit() ?: deviceTransaction?.commit() ?: Result.success(true)
            if (committed.isFailure || !committed.getOrDefault(false)) {
                localTransaction?.rollback()
                deviceTransaction?.rollback()
                clearUploadCleanupCandidate(request)
                return LinkShareHttpResponse.text(500, committed.exceptionOrNull()?.message ?: "发布上传文件失败")
            }
        }

        updateUploadCleanupState(request)
        return LinkShareHttpResponse.text(text = """{"success":true}""", contentType = "application/json")
    }

    private inner class DeviceUploadStagingTransaction(
        private val device: Device,
        private val finalPath: String,
        private val expectedBytes: Long,
        token: String,
    ) {
        private val separator = device.pathSeparator.ifBlank { "/" }
        private val separatorIndex = finalPath.lastIndexOf(separator)
        private val parentPath = when {
            separatorIndex < 0 -> separator
            separatorIndex == 0 -> separator
            else -> finalPath.substring(0, separatorIndex)
        }
        private val finalName = finalPath.substring(separatorIndex + separator.length)
        private val stagingName = ".folderspan-upload-$token.part"
        private val backupName = ".folderspan-upload-$token.backup"
        val stagingPath = join(stagingName)
        private val backupPath = join(backupName)
        private var backupActive = false
        private var committed = false

        init {
            require(finalName.isNotBlank() && token.isSafeLinkShareToken()) { "远端上传事务路径无效" }
            requireDeclaredTransferBytes(expectedBytes, maxDeclaredUploadBytes)
        }

        suspend fun prepare(): Result<Unit> = runCatching {
            committed = false
            backupActive = false
            val backupExists = device.paths.exists(backupPath).getOrThrow()
            if (backupExists) {
                val finalExists = device.paths.exists(finalPath).getOrThrow()
                if (finalExists) {
                    deleteRequired(backupPath, "无法清理旧上传备份")
                } else {
                    requireSuccessful(rename(backupName, finalName), "无法恢复旧上传备份")
                }
            }
            if (device.paths.exists(stagingPath).getOrThrow()) {
                deleteRequired(stagingPath, "无法清理旧上传暂存文件")
            }
        }

        suspend fun commit(): Result<Boolean> = runCatching {
            if (committed) return@runCatching true
            val staged = device.files.get(stagingPath).getOrThrow()
            require(!staged.isDirectory && staged.size == expectedBytes) {
                "上传暂存文件长度与声明不一致"
            }
            if (device.paths.exists(finalPath).getOrThrow()) {
                requireSuccessful(rename(finalName, backupName), "无法保护原上传目标")
                backupActive = true
            }
            val activated = rename(stagingName, finalName)
            if (activated.isFailure || !activated.getOrDefault(false)) {
                restoreBackup()
                throw activated.exceptionOrNull() ?: IllegalStateException("无法发布完整上传文件")
            }
            committed = true
            if (backupActive) {
                deleteRequired(backupPath, "无法清理上传备份")
                backupActive = false
            }
            true
        }.onFailure {
            if (!committed) rollback()
        }

        suspend fun rollback() {
            if (!committed) deleteBestEffort(stagingPath)
            if (backupActive) restoreBackup()
        }

        private suspend fun restoreBackup() {
            if (!backupActive) return
            val finalExists = device.paths.exists(finalPath).getOrDefault(false)
            if (!finalExists) {
                val restored = rename(backupName, finalName)
                if (restored.isSuccess && restored.getOrDefault(false)) backupActive = false
            }
        }

        private suspend fun rename(oldName: String, newName: String): Result<Boolean> {
            return device.files.rename(listOf(RenameInfo(parentPath, oldName, newName)))
                .mapCatching { results ->
                    val result = results.singleOrNull()
                        ?: throw IllegalStateException("远端重命名未返回唯一结果")
                    if (result.isFailure || !result.getOrDefault(false)) {
                        throw result.exceptionOrNull() ?: IllegalStateException("远端重命名失败")
                    }
                    true
                }
        }

        private suspend fun deleteRequired(path: String, message: String) {
            val result = device.files.delete(listOf(path)).getOrThrow().singleOrNull()
                ?: throw IllegalStateException(message)
            if (result.isFailure || !result.getOrDefault(false)) {
                throw result.exceptionOrNull() ?: IllegalStateException(message)
            }
        }

        private suspend fun deleteBestEffort(path: String) {
            runCatching { device.files.delete(listOf(path)) }
        }

        private fun requireSuccessful(result: Result<Boolean>, message: String) {
            if (result.isFailure || !result.getOrDefault(false)) {
                throw result.exceptionOrNull() ?: IllegalStateException(message)
            }
        }

        private fun join(name: String): String =
            if (parentPath.endsWith(separator)) parentPath + name else parentPath + separator + name
    }

    private suspend fun handleShareUploadCancel(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
        val request = resolveShareUploadRequestOrRespond(exchange) ?: return exchange.responseOrForbidden()
        if (request.item.type != ShareUploadItemType.File) {
            return LinkShareHttpResponse.text(text = """{"success":true}""", contentType = "application/json")
        }
        if (!beginUploadCancellation(request)) {
            return LinkShareHttpResponse.text(text = """{"success":true}""", contentType = "application/json")
        }

        if (request.target.disk is Local) {
            val finalDestination = request.resolveLocalDestination(DestinationOperation.Write)
                .getOrElse {
                    finishUploadCancellation(request, removeTransaction = false)
                    return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接")
                }
                ?: run {
                    finishUploadCancellation(request, removeTransaction = false)
                    return LinkShareHttpResponse.text(403, "本地上传缺少句柄绑定目标")
                }
            val transaction = LocalFileStagingTransaction(
                finalDestination = finalDestination,
                expectedBytes = request.declaredSize,
                token = request.uploadId,
            )
            transaction.rollback()
            finishUploadCancellation(request, removeTransaction = true)
            return LinkShareHttpResponse.text(text = """{"success":true}""", contentType = "application/json")
        }

        if (request.target.disk is Device) {
            val finalPath = request.resolveContainedDestination(DestinationOperation.Write)
                .getOrElse {
                    finishUploadCancellation(request, removeTransaction = false)
                    return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接")
                }
            val transaction = DeviceUploadStagingTransaction(
                device = request.target.disk,
                finalPath = finalPath,
                expectedBytes = request.declaredSize,
                token = request.uploadId,
            )
            transaction.rollback()
            finishUploadCancellation(request, removeTransaction = true)
            return LinkShareHttpResponse.text(text = """{"success":true}""", contentType = "application/json")
        }

        val destinationResult = request.resolveContainedDestination(DestinationOperation.Delete)
        if (destinationResult.isFailure) {
            finishUploadCancellation(request, removeTransaction = false)
            return LinkShareHttpResponse.text(403, "上传目标越界或包含符号链接")
        }
        val destinationPath = destinationResult.getOrThrow()
        val existing = getUploadExistingInfo(request.target.disk, destinationPath)
        if (existing == null) {
            finishUploadCancellation(request, removeTransaction = true)
            return LinkShareHttpResponse.text(text = """{"success":true}""", contentType = "application/json")
        }
        if (existing.isDirectory) {
            finishUploadCancellation(request, removeTransaction = false)
            return LinkShareHttpResponse.text(409, "目标已存在")
        }

        val deleteResult = deleteUploadDestination(
            disk = request.target.disk,
            path = destinationPath,
            isDirectory = false
        )
        if (deleteResult.isFailure || !deleteResult.getOrDefault(false)) {
            finishUploadCancellation(request, removeTransaction = false)
            return LinkShareHttpResponse.text(500, deleteResult.exceptionOrNull()?.message ?: "清理未完成上传失败")
        }
        finishUploadCancellation(request, removeTransaction = true)
        return LinkShareHttpResponse.text(text = """{"success":true}""", contentType = "application/json")
    }

    private suspend fun updateUploadCleanupState(request: ShareUploadRequest) {
        if (request.item.type != ShareUploadItemType.File) return
        if (request.contentRange?.isLast != false) {
            clearUploadCleanupCandidate(request)
        }
    }

    private suspend fun claimUploadCleanupCandidate(request: ShareUploadRequest): Boolean {
        return uploadCleanupMutex.withLock {
            val now = nowMs()
            purgeExpiredUploadTransactionsLocked(now)
            val pathKey = request.uploadPathKey()
            val transactionKey = request.uploadTransactionKey()
            if (cancellableUploadPaths.containsKey(pathKey)) return@withLock false
            if (cancellableUploadPaths.size >= MAX_PENDING_UPLOAD_CLEANUP_PATHS) return@withLock false
            cancellableUploadPaths[pathKey] = PendingShareUpload(
                transactionKey = transactionKey,
                expiresAtMs = uploadTransactionDeadline(now),
            )
            true
        }
    }

    private suspend fun clearUploadCleanupCandidate(request: ShareUploadRequest) {
        uploadCleanupMutex.withLock {
            val pathKey = request.uploadPathKey()
            val currentTransaction = cancellableUploadPaths[pathKey] ?: return@withLock
            if (constantTimeTextEquals(currentTransaction.transactionKey, request.uploadTransactionKey())) {
                cancellableUploadPaths.remove(pathKey)
            }
        }
    }

    private suspend fun hasUploadCleanupCandidate(request: ShareUploadRequest): Boolean {
        return uploadCleanupMutex.withLock {
            val now = nowMs()
            purgeExpiredUploadTransactionsLocked(now)
            val pathKey = request.uploadPathKey()
            val currentTransaction = cancellableUploadPaths[request.uploadPathKey()]
                ?: return@withLock false
            if (
                currentTransaction.cancelling ||
                !constantTimeTextEquals(currentTransaction.transactionKey, request.uploadTransactionKey())
            ) {
                return@withLock false
            }
            cancellableUploadPaths[pathKey] = currentTransaction.copy(
                expiresAtMs = uploadTransactionDeadline(now),
            )
            true
        }
    }

    private suspend fun beginUploadCancellation(request: ShareUploadRequest): Boolean {
        return uploadCleanupMutex.withLock {
            val now = nowMs()
            purgeExpiredUploadTransactionsLocked(now)
            val pathKey = request.uploadPathKey()
            val currentTransaction = cancellableUploadPaths[pathKey]
                ?: return@withLock false
            if (
                currentTransaction.cancelling ||
                !constantTimeTextEquals(currentTransaction.transactionKey, request.uploadTransactionKey())
            ) {
                return@withLock false
            }
            cancellableUploadPaths[pathKey] = currentTransaction.copy(cancelling = true)
            true
        }
    }

    private suspend fun finishUploadCancellation(
        request: ShareUploadRequest,
        removeTransaction: Boolean,
    ) {
        uploadCleanupMutex.withLock {
            val pathKey = request.uploadPathKey()
            val currentTransaction = cancellableUploadPaths[pathKey] ?: return@withLock
            if (!constantTimeTextEquals(currentTransaction.transactionKey, request.uploadTransactionKey())) {
                return@withLock
            }
            if (removeTransaction) {
                cancellableUploadPaths.remove(pathKey)
            } else {
                cancellableUploadPaths[pathKey] = currentTransaction.copy(
                    cancelling = false,
                    expiresAtMs = uploadTransactionDeadline(nowMs()),
                )
            }
        }
    }

    private fun purgeExpiredUploadTransactionsLocked(now: Long) {
        val iterator = cancellableUploadPaths.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.expiresAtMs <= now) {
                iterator.remove()
            }
        }
    }

    private fun uploadTransactionDeadline(now: Long): Long {
        return if (now > Long.MAX_VALUE - PENDING_UPLOAD_TRANSACTION_TTL_MS) {
            Long.MAX_VALUE
        } else {
            now + PENDING_UPLOAD_TRANSACTION_TTL_MS
        }
    }

    private suspend fun resolveShareUploadRequestOrRespond(exchange: LinkShareHttpExchange): ShareUploadRequest? {
        val request = exchange.request
        fun reject(statusCode: Int, message: String): ShareUploadRequest? {
            exchange.put(LINK_SHARE_UPLOAD_REJECTION_KEY, LinkShareHttpResponse.text(statusCode, message))
            return null
        }

        ensureShareUploadApiRequest(request)?.let { response ->
            exchange.put(LINK_SHARE_UPLOAD_REJECTION_KEY, response)
            return null
        }
        val authorization = exchange.getOrNull(LINK_SHARE_AUTHORIZATION_KEY)
        if (authorization?.allowUpload != true) {
            exchange.put(LINK_SHARE_UPLOAD_REJECTION_KEY, LinkShareHttpResponse.text(403, "未允许上传"))
            return null
        }

        val clientRequest = exchange.getOrNull(LINK_SHARE_DEVICE_KEY) ?: request.getClientDeviceInfo()
        if (clientRequest == null) {
            exchange.put(LINK_SHARE_UPLOAD_REJECTION_KEY, LinkShareHttpResponse.text(403, "设备信息无效"))
            return null
        }
        val ownerSessionToken = exchange.getOrNull(LINK_SHARE_SESSION_TOKEN_KEY)
            ?.takeIf { token -> token.isSafeLinkShareToken() }
            ?: return reject(403, "上传会话无效")

        val target = resolveShareUploadTarget(exchange) ?: return null

        val item = resolveShareUploadItem(request)
        if (item == null) {
            exchange.put(LINK_SHARE_UPLOAD_REJECTION_KEY, LinkShareHttpResponse.text(400, "上传路径无效"))
            return null
        }

        val destinationPath = resolveContainedSharedPath(
            root = target.root,
            disk = target.disk,
            relativeSegments = target.relativeSegments + item.segments,
            operation = DestinationOperation.Write,
        ).getOrElse {
            return reject(403, "上传目标越界或包含符号链接")
        }
        val overwrite = request.query("overwrite") == "true"
        val contentLength = request.header("Content-Length")?.toLongOrNull()
            ?: request.body.contentLength
        val contentRange = if (item.type == ShareUploadItemType.File) {
            val rangeHeader = request.header("Content-Range")
            if (rangeHeader.isNullOrBlank()) {
                null
            } else {
                val range = parseUploadContentRange(rangeHeader)
                    ?: return reject(400, "上传分片范围无效")
                if (contentLength == null || contentLength < 0L) {
                    return reject(411, "缺少分片大小")
                }
                if (contentLength != range.length) {
                    return reject(400, "上传分片长度不匹配")
                }
                val querySize = request.query("size")?.toLongOrNull()
                if (querySize != null && querySize != range.totalSize) {
                    return reject(400, "上传文件大小不匹配")
                }
                range
            }
        } else {
            null
        }
        val declaredSize = when (item.type) {
            ShareUploadItemType.Directory -> 0L
            ShareUploadItemType.File -> contentRange?.totalSize
                ?: request.query("size")?.toLongOrNull()
                ?: contentLength
        }
        if (item.type == ShareUploadItemType.File && (declaredSize == null || declaredSize < 0L)) {
            exchange.put(LINK_SHARE_UPLOAD_REJECTION_KEY, LinkShareHttpResponse.text(411, "缺少文件大小"))
            return null
        }
        if (item.type == ShareUploadItemType.File) {
            runCatching {
                requireDeclaredTransferBytes(
                    bytes = declaredSize ?: 0L,
                    maxBytes = maxDeclaredUploadBytes,
                )
            }.getOrElse {
                return reject(413, "上传文件大小超过限制")
            }
        }
        val rawUploadId = request.header(LINK_SHARE_UPLOAD_ID_HEADER)
        val uploadId = rawUploadId?.takeIf { value -> value.isSafeLinkShareToken() }
        if (rawUploadId != null && uploadId == null) {
            return reject(400, "上传事务标识无效")
        }
        val requiresUploadId = item.type == ShareUploadItemType.File && (
            request.path == "/api/share/upload-cancel" ||
                contentRange?.let { range -> !(range.isFirst && range.isLast) } == true
            )
        if (requiresUploadId && uploadId == null) {
            return reject(400, "缺少上传事务标识")
        }
        val resolvedUploadId = uploadId ?: if (item.type == ShareUploadItemType.File) {
            secureRandomToken(18)
        } else {
            ""
        }

        return ShareUploadRequest(
            target = target,
            item = item,
            destinationPath = destinationPath,
            overwrite = overwrite,
            declaredSize = declaredSize ?: 0L,
            contentRange = contentRange,
            ownerSessionToken = ownerSessionToken,
            uploadId = resolvedUploadId,
        )
    }

    private suspend fun resolveShareUploadTarget(exchange: LinkShareHttpExchange): ShareUploadTarget? {
        val request = exchange.request
        val targetUrlPath = normalizeUploadTargetPath(request.query("target"))
        fun reject(statusCode: Int, message: String): ShareUploadTarget? {
            exchange.put(LINK_SHARE_UPLOAD_REJECTION_KEY, LinkShareHttpResponse.text(statusCode, message))
            return null
        }
        if (targetUrlPath == "/") {
            return reject(400, "请进入具体共享目录后上传")
        }

        val authorizedFiles = exchange.getOrNull(LINK_SHARE_AUTHORIZATION_KEY)
            ?: return reject(403, "未授权访问")

        val rawParentFileSimpleInfo = authorizedFiles.files.find { item -> targetUrlPath.matchesSharedRoot(item) }
        if (rawParentFileSimpleInfo != null && !fileShareState.isLinkShareFileAllowed(rawParentFileSimpleInfo)) {
            return reject(403, "无权分享该路径")
        }

        val files = fileShareState.filterShareableFiles(authorizedFiles.files)
        val parentFileSimpleInfo = files.find { item -> targetUrlPath.matchesSharedRoot(item) }
            ?: return reject(404, "路径不存在")

        val shareDisk = fileShareState.resolveLinkShareDisk(parentFileSimpleInfo)
        if (!fileShareState.isLinkShareFileAllowed(parentFileSimpleInfo) || shareDisk == null) {
            return reject(403, "无权分享该路径")
        }
        if (!shareDisk.supportsHttpShareUpload()) {
            return reject(403, "当前共享目录不支持网页上传")
        }

        val pathSegments = targetUrlPath.parsePath()
        val relativeSegments = resolveSharedRelativeSegments(parentFileSimpleInfo, pathSegments)
            ?: return reject(400, "上传目标路径无效")
        val path = resolveContainedSharedPath(
            root = parentFileSimpleInfo,
            disk = shareDisk,
            relativeSegments = relativeSegments,
            operation = DestinationOperation.Read,
        ).getOrElse {
            return reject(403, "上传目标越界或包含符号链接")
        }

        if (!authorizedFiles.allowHidden && containsHiddenSharedPath(
                root = parentFileSimpleInfo,
                disk = shareDisk,
                relativeSegments = relativeSegments
            )
        ) {
            return reject(403, "无权访问隐藏文件")
        }

        val targetInfo = getSharedFileInfo(
            root = parentFileSimpleInfo,
            disk = shareDisk,
            path = path,
            relativeSegments = relativeSegments
        ).getOrNull()
        if (targetInfo == null || !targetInfo.isDirectory) {
            return reject(400, "上传目标不是目录")
        }

        return ShareUploadTarget(parentFileSimpleInfo, shareDisk, path, relativeSegments)
    }

    private fun ensureShareUploadApiRequest(request: LinkShareHttpRequest): LinkShareHttpResponse? {
        if (request.header("X-API-Request") != "true") {
            return LinkShareHttpResponse.text(403, "上传请求缺少 API 标识")
        }
        val origin = request.header("Origin")
        if (!origin.isNullOrBlank() && !LinkShareHttpHeaderPolicies.isSameOrigin(origin, request.host, request.port)) {
            return LinkShareHttpResponse.text(403, "上传请求来源无效")
        }
        return null
    }

    private fun resolveShareUploadItem(request: LinkShareHttpRequest): ShareUploadItem? {
        val rawRelativePath = request.query("relativePath") ?: return null
        val segments = rawRelativePath
            .replace('\\', '/')
            .trim('/')
            .split('/')
            .filter { item -> item.isNotEmpty() }
        if (segments.isEmpty()) return null
        if (segments.any { item -> item == "." || item == ".." || item.contains('\u0000') }) return null
        val type = when (request.query("type")) {
            "directory" -> ShareUploadItemType.Directory
            "file" -> ShareUploadItemType.File
            else -> return null
        }
        return ShareUploadItem(type, segments.joinToString("/"), segments)
    }

    private fun normalizeUploadTargetPath(rawTarget: String?): String {
        val decoded = runCatching {
            decodeLinkShareUrlComponent(rawTarget ?: "/", plusAsSpace = false)
        }.getOrDefault(rawTarget ?: "/")
        val prefixed = if (decoded.startsWith("/")) decoded else "/$decoded"
        val trimmed = prefixed.trimEnd('/')
        return trimmed.ifBlank { "/" }
    }

    private fun DiskBase.supportsHttpShareUpload(): Boolean {
        return menuPermission?.write == true && (this is Local || this is Device)
    }

    private suspend fun getUploadExistingInfo(
        disk: DiskBase,
        path: String,
        localDestination: ContainedDestination? = null,
    ): FileSimpleInfo? {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) {
                localDestination?.let { platformHandleBoundLocalPathAccess().fileInfo(it).getOrNull() }
            }
            is Device -> disk.files.get(path).getOrNull()
            else -> null
        }
    }

    private suspend fun createUploadDirectory(
        disk: DiskBase,
        path: String,
        localDestination: ContainedDestination? = null,
    ): Result<Boolean> {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) {
                localDestination?.let { platformHandleBoundLocalPathAccess().createDirectories(it) }
                    ?: Result.failure(SecurityBoundaryException("HANDLE_BOUND_TARGET_REQUIRED", "本地目录上传缺少句柄绑定目标"))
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
        isDirectory: Boolean,
        localDestination: ContainedDestination? = null,
    ): Result<Boolean> {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) {
                val destination = localDestination
                    ?: return@withContext Result.failure(
                        SecurityBoundaryException("HANDLE_BOUND_TARGET_REQUIRED", "本地上传删除缺少句柄绑定目标")
                    )
                if (isDirectory) {
                    platformHandleBoundLocalPathAccess().deleteDirectory(destination)
                } else {
                    platformHandleBoundLocalPathAccess().deleteFile(destination)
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

    private suspend fun writeUploadFile(
        uploadRequest: ShareUploadRequest,
        httpRequest: LinkShareHttpRequest,
        localDestination: ContainedDestination?,
    ): Result<Boolean> {
        val parentPath = uploadRequest.destinationPath.parentUploadPath(uploadRequest.target.disk.pathSeparator)
        if (parentPath != null) {
            val parentDestination = localDestination?.parentOrNull()
            val parentResult = if (uploadRequest.target.disk is Local && parentDestination == null) {
                Result.success(true)
            } else {
                createUploadDirectory(uploadRequest.target.disk, parentPath, parentDestination)
            }
            if (parentResult.isFailure || !parentResult.getOrDefault(false)) {
                return Result.failure(parentResult.exceptionOrNull() ?: Exception("创建父目录失败"))
            }
        }

        if (uploadRequest.declaredSize == 0L) {
            return createUploadFile(uploadRequest.target.disk, uploadRequest.destinationPath, localDestination)
        }

        uploadRequest.contentRange?.let { range ->
            return writeUploadFileRange(uploadRequest, httpRequest, range, localDestination)
        }

        val buffer = ByteArray(HTTP_SHARE_UPLOAD_CHUNK_SIZE)
        var offset = 0L
        while (true) {
            val read = httpRequest.body.read(buffer, 0, buffer.size)
            if (read < 0) break
            if (read == 0) continue
            val bytes = buffer.copyOf(read)
            val nextOffset = runCatching {
                checkedTransferEndOffset(
                    offset = offset,
                    chunkBytes = read,
                    maxBytes = maxDeclaredUploadBytes,
                )
            }.getOrElse { error ->
                return Result.failure(error)
            }
            if (nextOffset > uploadRequest.declaredSize) {
                return Result.failure(Exception("上传数据长度不匹配"))
            }
            val writeResult = writeUploadFileChunk(
                disk = uploadRequest.target.disk,
                path = uploadRequest.destinationPath,
                fileSize = nextOffset,
                bytes = bytes,
                offset = offset,
                blockIndex = offset / HTTP_SHARE_UPLOAD_CHUNK_SIZE.toLong(),
                localDestination = localDestination,
            )
            if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                return Result.failure(writeResult.exceptionOrNull() ?: Exception("写入失败"))
            }
            offset = nextOffset
        }

        if (offset != uploadRequest.declaredSize) {
            return Result.failure(Exception("上传数据长度不匹配"))
        }
        return Result.success(true)
    }

    private suspend fun writeUploadFileRange(
        uploadRequest: ShareUploadRequest,
        httpRequest: LinkShareHttpRequest,
        range: ShareUploadContentRange,
        localDestination: ContainedDestination?,
    ): Result<Boolean> {
        val buffer = ByteArray(minOf(HTTP_SHARE_UPLOAD_CHUNK_SIZE.toLong(), range.length).toInt())
        var offset = range.start
        var remaining = range.length
        while (remaining > 0) {
            val readLength = minOf(buffer.size.toLong(), remaining).toInt()
            val read = httpRequest.body.read(buffer, 0, readLength)
            if (read < 0) {
                return Result.failure(Exception("上传分片数据长度不匹配"))
            }
            if (read == 0) continue
            val bytes = buffer.copyOf(read)
            val nextOffset = runCatching {
                checkedTransferEndOffset(
                    offset = offset,
                    chunkBytes = read,
                    maxBytes = maxDeclaredUploadBytes,
                )
            }.getOrElse { error ->
                return Result.failure(error)
            }
            if (nextOffset > uploadRequest.declaredSize) {
                return Result.failure(Exception("上传分片数据长度不匹配"))
            }
            val writeResult = writeUploadFileChunk(
                disk = uploadRequest.target.disk,
                path = uploadRequest.destinationPath,
                fileSize = nextOffset,
                bytes = bytes,
                offset = offset,
                blockIndex = offset / HTTP_SHARE_UPLOAD_CHUNK_SIZE.toLong(),
                localDestination = localDestination,
            )
            if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                return Result.failure(writeResult.exceptionOrNull() ?: Exception("写入失败"))
            }
            offset = nextOffset
            remaining -= read.toLong()
        }
        return Result.success(true)
    }

    private suspend fun createUploadFile(
        disk: DiskBase,
        path: String,
        localDestination: ContainedDestination?,
    ): Result<Boolean> {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) {
                localDestination?.let { platformHandleBoundLocalPathAccess().createFile(it) }
                    ?: Result.failure(SecurityBoundaryException("HANDLE_BOUND_TARGET_REQUIRED", "本地文件上传缺少句柄绑定目标"))
            }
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
        localDestination: ContainedDestination?,
    ): Result<Boolean> {
        return when (disk) {
            is Local -> withContext(Dispatchers.Default) {
                val destination = localDestination
                    ?: return@withContext Result.failure(
                        SecurityBoundaryException("HANDLE_BOUND_TARGET_REQUIRED", "本地文件上传缺少句柄绑定目标")
                    )
                platformHandleBoundLocalPathAccess().writeRange(
                    destination = destination,
                    fileSize = fileSize,
                    data = bytes,
                    offset = offset,
                )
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

    private suspend fun downloadSharedFile(
        root: FileSimpleInfo,
        disk: DiskBase,
        file: FileSimpleInfo,
        relativeSegments: List<String>,
        request: LinkShareHttpRequest,
    ): LinkShareHttpResponse {
        if (!fileShareState.isLinkShareFileAllowed(root)) {
            return respondShareForbidden("共享权限已撤销")
        }
        val path = resolveContainedSharedPath(
            root = root,
            disk = disk,
            relativeSegments = relativeSegments,
            operation = DestinationOperation.Read,
        ).getOrElse {
            return respondShareForbidden("下载目标越界或包含符号链接")
        }
        return when (disk) {
            is Local -> {
                val secureDestination = resolveContainedSharedLocalDestination(
                    root = root,
                    disk = disk,
                    relativeSegments = relativeSegments,
                    operation = DestinationOperation.Read,
                ).getOrElse {
                    return respondShareForbidden("下载目标越界或包含符号链接")
                }
                platformFileResponder.downloadLocalFile(path, request, secureDestination)
            }
            is Device,
            is Share -> respondSharedByteRangeDownload(disk, file.withSharedProtocol(root), path, request)
            else -> LinkShareHttpResponse.text(400, "当前磁盘不支持链接下载")
        }
    }

    private suspend fun resolveContainedSharedPath(
        root: FileSimpleInfo,
        disk: DiskBase,
        relativeSegments: List<String>,
        operation: DestinationOperation,
    ): Result<String> = runCatching {
        val untrustedPath = UntrustedRelativePath.fromSegments(relativeSegments)
        val rawPath = buildSharedPath(root.path, untrustedPath.segments, disk.pathSeparator)
        resolveContainedSharedLocalDestination(
            root = root,
            disk = disk,
            relativeSegments = relativeSegments,
            operation = operation,
        ).getOrThrow()?.targetPath ?: rawPath
    }

    private suspend fun resolveContainedSharedLocalDestination(
        root: FileSimpleInfo,
        disk: DiskBase,
        relativeSegments: List<String>,
        operation: DestinationOperation,
    ): Result<ContainedDestination?> = runCatching {
        val untrustedPath = UntrustedRelativePath.fromSegments(relativeSegments)
        val isLocalFilesystem = (disk is Local || (disk is Share && disk.protocol == ShareProtocol.System)) &&
            !root.path.startsWith("content://", ignoreCase = true)
        if (!isLocalFilesystem) return@runCatching null

        val rootPath: String
        val containedRelativePath: UntrustedRelativePath
        if (root.isDirectory) {
            rootPath = root.path
            containedRelativePath = untrustedPath
        } else {
            if (relativeSegments.isNotEmpty()) {
                throw SecurityBoundaryException("DESTINATION_ESCAPE", "File share root cannot have child paths")
            }
            val separator = disk.pathSeparator.ifBlank { "/" }
            val normalized = root.path.trimEnd('/', '\\')
            val index = normalized.lastIndexOf(separator)
            if (index < 0) {
                throw SecurityBoundaryException("INVALID_AUTHORIZED_ROOT", "Shared file has no parent directory")
            }
            rootPath = when {
                index == 0 -> separator
                index == 2 && normalized.getOrNull(1) == ':' -> normalized.substring(0, 3)
                else -> normalized.substring(0, index)
            }
            containedRelativePath = UntrustedRelativePath.fromSegments(
                listOf(normalized.substring(index + separator.length))
            )
        }
        platformDestinationContainment().resolve(
            authorizedRoot = rootPath,
            relativePath = containedRelativePath,
            operation = operation,
            noFollowPolicy = NoFollowPolicy.Required,
        ).getOrThrow()
    }

    private suspend fun ShareUploadRequest.resolveContainedDestination(
        operation: DestinationOperation,
    ): Result<String> = resolveContainedSharedPath(
        root = target.root,
        disk = target.disk,
        relativeSegments = target.relativeSegments + item.segments,
        operation = operation,
    )

    private suspend fun ShareUploadRequest.resolveLocalDestination(
        operation: DestinationOperation,
    ): Result<ContainedDestination?> = resolveContainedSharedLocalDestination(
        root = target.root,
        disk = target.disk,
        relativeSegments = target.relativeSegments + item.segments,
        operation = operation,
    )

    private fun respondSharedByteRangeDownload(
        disk: DiskBase,
        file: FileSimpleInfo,
        path: String,
        request: LinkShareHttpRequest,
    ): LinkShareHttpResponse {
        val headers = mutableListOf(
            LinkShareHttpHeader("Content-Disposition", contentDispositionAttachment(file.name)),
            LinkShareHttpHeader("Cache-Control", "no-cache, no-store, must-revalidate"),
            LinkShareHttpHeader("Accept-Ranges", "bytes"),
        )

        val fileSize = file.size.coerceAtLeast(0L)
        val range = parseRangeHeader(request.header("Range"), fileSize)
        if (fileSize == 0L) {
            headers += LinkShareHttpHeader("Content-Length", "0")
            return LinkShareHttpResponse.bytes(bytes = byteArrayOf(), contentType = "application/octet-stream", headers = headers)
        }

        val start = range?.first ?: 0L
        val endInclusive = range?.last ?: (fileSize - 1)
        val contentLength = endInclusive - start + 1
        var statusCode = 200
        if (range != null) {
            statusCode = 206
            headers += LinkShareHttpHeader("Content-Range", "bytes $start-$endInclusive/$fileSize")
        }
        headers += LinkShareHttpHeader("Content-Length", contentLength.toString())
        return LinkShareHttpResponse.stream(
            statusCode = statusCode,
            contentType = "application/octet-stream",
            contentLength = contentLength,
            headers = headers,
        ) {
            streamSharedFileRange(disk, path, start, endInclusive + 1)
        }
    }

    private suspend fun LinkShareHttpResponseBodyWriter.streamSharedFileRange(
        disk: DiskBase,
        path: String,
        startOffset: Long,
        endOffset: Long,
    ) = coroutineScope {
        var nextReadOffset = startOffset
        var nextWriteOffset = startOffset
        val pendingReads = mutableMapOf<Long, kotlinx.coroutines.Deferred<ByteArray>>()

        fun launchRead(offset: Long) = async(Dispatchers.Default) {
            val nextOffset = minOf(offset + MAX_LENGTH.toLong(), endOffset)
            val bytes = readSharedFileRange(disk, path, offset, nextOffset).getOrElse { error -> throw error }
            val expectedSize = (nextOffset - offset).toInt()
            if (bytes.size != expectedSize) {
                throw Exception("读取文件范围长度不匹配: expect=$expectedSize, actual=${bytes.size}, range=$offset-$nextOffset")
            }
            bytes
        }

        fun fillPrefetchWindow() {
            while (nextReadOffset < endOffset && pendingReads.size < SHARED_DOWNLOAD_PREFETCH_CHUNKS) {
                val offset = nextReadOffset
                pendingReads[offset] = launchRead(offset)
                nextReadOffset = minOf(offset + MAX_LENGTH.toLong(), endOffset)
            }
        }

        fillPrefetchWindow()
        while (nextWriteOffset < endOffset) {
            val bytes = pendingReads.remove(nextWriteOffset)?.await() ?: throw Exception("读取文件范围失败")
            write(bytes)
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
        if (rangeHeader == null || !rangeHeader.startsWith("bytes=") || fileSize <= 0) return null
        val rangeParts = rangeHeader.substring(6).split("-", limit = 2)
        if (rangeParts.size != 2) return null
        val start = rangeParts[0].toLongOrNull() ?: return null
        val end = if (rangeParts[1].isNotEmpty()) rangeParts[1].toLongOrNull() ?: return null else fileSize - 1
        if (start < 0 || end >= fileSize || start > end) return null
        return start..end
    }

    private fun parseUploadContentRange(rangeHeader: String): ShareUploadContentRange? {
        val value = rangeHeader.trim()
        if (!value.startsWith("bytes ")) return null
        val rangeAndTotal = value.substringAfter("bytes ").split("/", limit = 2)
        if (rangeAndTotal.size != 2) return null
        val byteRange = rangeAndTotal[0].split("-", limit = 2)
        if (byteRange.size != 2) return null
        val start = byteRange[0].toLongOrNull() ?: return null
        val endInclusive = byteRange[1].toLongOrNull() ?: return null
        val totalSize = rangeAndTotal[1].toLongOrNull() ?: return null
        if (start !in 0L..endInclusive || totalSize <= 0L || endInclusive >= totalSize) return null
        return ShareUploadContentRange(start, endInclusive, totalSize)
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

    private suspend fun getSharedFileByPath(root: FileSimpleInfo, disk: DiskBase, path: String): Result<FileSimpleInfo> {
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

    private suspend fun findSharedChildInfo(root: FileSimpleInfo, share: Share, relativeSegments: List<String>): Result<FileSimpleInfo> {
        val parentSegments = relativeSegments.dropLast(1)
        val parentPath = buildSharedPath(root.path, parentSegments, share.pathSeparator)
        val childName = relativeSegments.lastOrNull() ?: return Result.failure(Exception("路径不存在"))
        return getSharedFileList(root, share, parentPath).mapCatching { children ->
            children.firstOrNull { item -> item.name == childName } ?: throw Exception("路径不存在")
        }
    }

    private suspend fun getSharedFileList(root: FileSimpleInfo, disk: DiskBase, path: String): Result<List<FileSimpleInfo>> {
        val result = when (disk) {
            is Local -> listLocalSharedFiles(path)
            is Device -> disk.paths.getList(path)
            is Share -> {
                if (disk.protocol == ShareProtocol.System) {
                    val systemPath = if (path == "/") "content://" else path
                    listLocalSharedFiles(systemPath)
                } else {
                    disk.getFileList(path)
                }
            }
            is NetworkAccess -> disk.getList(path)
            else -> Result.failure(Exception("当前磁盘不支持链接分享"))
        }
        return result.mapCatching { files ->
            if (files.size > NetworkSecurityDefaults.networkWork.maxParsedItems) {
                throw SecurityBoundaryException(
                    code = "PARSED_ITEMS",
                    message = "链接分享目录条目超过配置上限",
                )
            }
            files.map { item -> item.withSharedProtocol(root) }
        }
    }

    private suspend fun containsHiddenSharedPath(root: FileSimpleInfo, disk: DiskBase, relativeSegments: List<String>): Boolean {
        if (root.isHidden || root.name.isHiddenSharedPathSegment()) return true
        if (relativeSegments.any { segment -> segment.isHiddenSharedPathSegment() }) return true
        return relativeSegments.indices.any { index ->
            val segments = relativeSegments.subList(0, index + 1)
            val checkPath = buildSharedPath(root.path, segments, disk.pathSeparator)
            getSharedFileInfo(root, disk, checkPath, segments).getOrNull()?.isHidden == true
        }
    }

    private fun resolveSharedRelativeSegments(root: FileSimpleInfo, pathSegments: List<String>): List<String>? {
        if (pathSegments.isEmpty()) return emptyList()
        val relativeSegments = if (pathSegments.first() == root.name) pathSegments.drop(1) else pathSegments
        return relativeSegments.takeIf { segments -> segments.isSafeSharedRelativeSegments() }
    }

    private fun String.matchesSharedRoot(root: FileSimpleInfo): Boolean {
        val rootPath = "/${root.name}"
        return this == rootPath || this.startsWith("$rootPath/")
    }

    private fun buildSharedPath(rootPath: String, relativeSegments: List<String>, separator: String): String {
        require(relativeSegments.isSafeSharedRelativeSegments()) { "Unsafe shared path segments" }
        if (relativeSegments.isEmpty()) return rootPath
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

    private fun String.isHiddenSharedPathSegment(): Boolean {
        return startsWith(".") && this != "." && this != ".."
    }

    private fun respondShareForbidden(message: String): LinkShareHttpResponse = LinkShareHttpResponse.text(403, message)

    private fun respondHiddenFileForbidden(request: LinkShareHttpRequest): LinkShareHttpResponse {
        return if (request.isApiRequest()) {
            LinkShareHttpResponse.text(403, "无权访问隐藏文件")
        } else {
            LinkShareHttpResponse.redirect("/")
        }
    }

    private suspend fun getPageAssets(): PageAssets {
        val inlineStyles = runCatching { getSharedStyles() }
            .onFailure { error -> LogKit.e("加载共享样式失败: ${error.message}", error) }
            .getOrNull()
        val themeConfigCss = runCatching { getThemeConfigCss() }
            .onFailure { error -> LogKit.e("生成主题配置样式失败: ${error.message}", error) }
            .getOrNull()
        return PageAssets(inlineStyles = inlineStyles, themeConfigCss = themeConfigCss)
    }

    private suspend fun readShellFile(
        request: LinkShareHttpRequest,
        path: String,
        exchange: LinkShareHttpExchange,
    ): String {
        val safeHost = request.host.takeIf { host ->
            host.length in 1..255 && host.all { char ->
                char.isLetterOrDigit() || char == '.' || char == '-' ||
                    char == ':' || char == '[' || char == ']'
            }
        } ?: "127.0.0.1"
        val fullUrl = buildLinkShareBaseUrl("https", safeHost, request.port)
        val sessionToken = (
            exchange.getOrNull(LINK_SHARE_SESSION_TOKEN_KEY) ?:
                request.cookies[LINK_SHARE_SESSION_COOKIE].orEmpty()
            ).takeIf { token -> token.isSafeLinkShareToken() }.orEmpty()
        val template = loadShellTemplate(path) ?: ""
        val localizedTemplate = if (
            resolveBrowserLanguage(request.header("Accept-Language")) == ResolvedAppLanguage.English
        ) {
            translateShellTemplateToEnglish(template)
        } else {
            template
        }
        return renderLinkShareShellTemplate(
            template = localizedTemplate,
            apiServer = fullUrl,
            sessionToken = sessionToken,
            requestPath = request.path,
            artifactTarget = when {
                path.endsWith(".ps1") -> ShellArtifactTarget.PowerShell
                path.endsWith(".bat") -> ShellArtifactTarget.Cmd
                else -> ShellArtifactTarget.Bash
            },
        )
    }

    private fun translateShellTemplateToEnglish(template: String): String {
        val translations = linkedMapOf(
            "目标目录 (${'$'}TARGET_DIR) 不存在，将自动创建..." to
                "Target directory (${'$'}TARGET_DIR) does not exist. Creating it...",
            "目标目录(${'$'}TARGET_DIR)不存在，将自动创建..." to
                "Target directory (${'$'}TARGET_DIR) does not exist. Creating it...",
            "警告: 当前目录不是空目录，下载操作可能会覆盖现有文件。" to
                "Warning: the current directory is not empty. Existing files may be overwritten.",
            "警告: 目录非空，继续操作可能覆盖文件。" to
                "Warning: the directory is not empty. Existing files may be overwritten.",
            "按回车键继续，或按任意其他键取消操作..." to
                "Press Enter to continue, or type any text then press Enter to cancel...",
            "按回车键继续，按任何其他键取消..." to
                "Press Enter to continue, or type any text then press Enter to cancel...",
            "操作已取消。" to "Operation cancelled.",
            "用户已确认，将继续覆盖下载..." to "Confirmed. Continuing download...",
            "用户已确认，将覆盖文件继续下载..." to "Confirmed. Continuing download...",
            "处理路径:" to "Processing path:",
            "错误: 无法解析路径" to "Error: unable to parse the response for path",
            "创建目录:" to "Creating directory:",
            "错误: 无法创建目录" to "Error: unable to create directory",
            "下载文件:" to "Downloading file:",
            "错误: 无法下载文件" to "Error: unable to download file",
            "开始下载文件和创建目录到当前文件夹..." to
                "Starting recursive download into the current folder...",
            "========== 下载统计 ==========" to "========== Download Summary ==========",
            "总文件夹数:" to "Total directories:",
            "成功创建的文件夹:" to "Created directories:",
            "创建失败的文件夹:" to "Failed directories:",
            "总文件数:" to "Total files:",
            "成功下载的文件:" to "Downloaded files:",
            "下载失败的文件:" to "Failed files:",
            "总成功率:" to "Overall success rate:",
            "完成!" to "Done!",
        )
        return translations.entries.fold(template) { output, (source, target) ->
            output.replace(source, target)
        }
    }

    private fun buildBreadcrumbs(path: String): List<BreadcrumbItem> {
        val normalizedPath = path.trim()
        if (normalizedPath.isEmpty() || normalizedPath == "/") return listOf(BreadcrumbItem("首页"))
        val segments = normalizedPath.trimStart('/').trimEnd('/').split('/').filter { item -> item.isNotEmpty() }
        if (segments.isEmpty()) return listOf(BreadcrumbItem("首页"))
        val breadcrumbs = mutableListOf(BreadcrumbItem("首页", "/"))
        var cumulative = ""
        segments.forEachIndexed { index, segment ->
            cumulative += "/$segment"
            val isLast = index == segments.lastIndex
            breadcrumbs += BreadcrumbItem(
                label = decodeLinkShareUrlComponent(segment, plusAsSpace = true),
                href = if (isLast) null else cumulative
            )
        }
        return breadcrumbs
    }

    private fun LinkShareHttpRequest.buildLinkSharePageConfig(): LinkSharePageConfig {
        val httpPort = configuredHttpPort ?: port
        val httpsPort = configuredHttpsPort
        val fingerprint = if (httpsPort != null) currentDeviceTlsFingerprint() else ""
        val consentKey = if (httpsPort != null) {
            buildLinkShareHttpsConsentKey(host, httpPort, fingerprint)
        } else {
            ""
        }
        return LinkSharePageConfig(
            httpBaseUrl = buildLinkShareBaseUrl("http", host, httpPort),
            httpsBaseUrl = httpsPort?.takeIf { consentKey.isNotBlank() }?.let { port -> buildLinkShareBaseUrl("https", host, port) },
            tlsFingerprintSha256 = fingerprint,
            httpsConsentKey = consentKey
        )
    }

    private fun LinkShareHttpRequest.getClientDeviceInfo(): Device? {
        val clientIp = remoteHost
        val userAgent = header("User-Agent") ?: return null
        val browser = parseBrowser(userAgent)
        val os = parseOperatingSystem(userAgent)
        val deviceType = when {
            userAgent.contains("Android", ignoreCase = true) -> DeviceType.Android
            userAgent.contains("iPhone", ignoreCase = true) ||
                userAgent.contains("iPad", ignoreCase = true) -> DeviceType.IOS
            (userAgent.contains("ktor", ignoreCase = true) || userAgent.contains("okhttp", ignoreCase = true)) &&
                !userAgent.contains("Android", ignoreCase = true) -> DeviceType.JVM
            else -> DeviceType.JS
        }
        val displayBrowser = browser.takeIf { item -> item.isNotBlank() && item != "Unknown Browser" }
        val displayOs = os.takeIf { item -> item.isNotBlank() && item != "Unknown OS" }
        val composedName = buildString {
            if (!displayBrowser.isNullOrBlank()) append(displayBrowser)
            if (!displayOs.isNullOrBlank()) {
                if (isNotEmpty()) append(" - ")
                append(displayOs)
            }
        }.ifBlank { "Unknown" }
        return Device(clientIp.orEmpty(), composedName, "/", mutableMapOf(), deviceType, "")
    }

    private fun LinkShareHttpRequest.resolveLinkShareClientId(): String {
        val existing = cookies[LINK_SHARE_CLIENT_COOKIE]?.takeIf { item -> item.isSafeLinkShareToken() }
        return existing ?: 32.randomString(includeSpecial = false)
    }

    private fun LinkShareHttpRequest.resolveLinkShareSession(
        clientId: String,
        fingerprint: ShareTokenFingerprint,
    ): LinkShareSession? {
        val headerToken = header(LINK_SHARE_SESSION_HEADER)?.takeIf { item -> item.isSafeLinkShareToken() }
        val cookieToken = cookies[LINK_SHARE_SESSION_COOKIE]?.takeIf { item -> item.isSafeLinkShareToken() }
        return fileShareState.resolveLinkShareSession(
            token = headerToken ?: cookieToken,
            clientId = if (headerToken == null) clientId else null,
            fingerprint = fingerprint
        )
    }

    private fun LinkShareHttpRequest.buildLinkShareTokenFingerprint(): ShareTokenFingerprint {
        return ShareTokenFingerprint(clientIp = remoteHost, userAgent = header("User-Agent"))
    }

    private fun linkShareSessionCookie(request: LinkShareHttpRequest, token: String): LinkShareHttpCookie {
        return linkShareCookie(request, LINK_SHARE_SESSION_COOKIE, token, LINK_SHARE_SESSION_COOKIE_MAX_AGE_SECONDS)
    }

    private fun linkShareCookie(
        request: LinkShareHttpRequest,
        name: String,
        value: String,
        maxAge: Int,
    ): LinkShareHttpCookie {
        return LinkShareHttpCookie(
            name = name,
            value = value,
            path = "/",
            maxAgeSeconds = maxAge,
            secure = request.scheme.equals("https", ignoreCase = true),
            httpOnly = true,
            sameSite = "Lax"
        )
    }

    private suspend fun respondPasswordPage(error: String?, redirectPath: String = "/"): LinkShareHttpResponse {
        val pageAssets = getPageAssets()
        return htmlResponse(401, listOf(LinkShareHttpHeader("Cache-Control", "no-store"))) {
            HtmlTemplates.passwordPage(error, redirectPath, assets = pageAssets)(this)
        }
    }

    private suspend fun beginPasswordAttemptOrResponse(
        request: LinkShareHttpRequest,
    ): LinkShareHttpResponse? {
        val decision = passwordAttemptLimiter.tryBeginAttempt(request.remoteHost)
        if (decision is LinkSharePasswordAttemptDecision.Allowed) return null
        decision as LinkSharePasswordAttemptDecision.Rejected
        val retryAfterSeconds = (
            decision.retryAfterMs / 1000L +
                if (decision.retryAfterMs % 1000L == 0L) 0L else 1L
        ).coerceAtLeast(1L)
        LogKit.w(
            "链接分享密码尝试受限: source=${request.remoteHost?.take(128) ?: "<unknown>"}, " +
                "reason=${decision.reason}, retryAfterMs=${decision.retryAfterMs}"
        )
        return LinkShareHttpResponse.text(
            statusCode = 429,
            text = "密码尝试过多，请稍后重试",
            headers = listOf(
                LinkShareHttpHeader("Cache-Control", "no-store"),
                LinkShareHttpHeader("Retry-After", retryAfterSeconds.toString()),
            ),
        )
    }

    private fun htmlResponse(
        statusCode: Int = 200,
        headers: List<LinkShareHttpHeader> = emptyList(),
        body: HTML.() -> Unit,
    ): LinkShareHttpResponse {
        val html = createHTML().html { body() }
        return LinkShareHttpResponse.text(statusCode, html, "text/html; charset=UTF-8", headers)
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

    private suspend fun loadStaticResource(staticPath: String): StaticResource? {
        val bytes = readLinkShareResourceBytes(
            resourcePath = "files/share-file/static/$staticPath",
            logName = "静态资源",
            displayPath = staticPath
        ) ?: return null
        return StaticResource(
            bytes = bytes,
            contentType = LinkShareHttpHeaderPolicies.contentTypeForPath(staticPath),
            etag = "${staticPath}_${bytes.contentHashCode()}",
            size = bytes.size
        )
    }

    private suspend fun loadShellTemplate(path: String): String? {
        return readLinkShareResourceBytes(
            resourcePath = path,
            logName = "Shell 模板",
            displayPath = path
        )?.decodeToString()
    }

    private suspend fun readLinkShareResourceBytes(
        resourcePath: String,
        logName: String,
        displayPath: String,
    ): ByteArray? {
        val bundledError = runCatching { Res.readBytes(resourcePath) }
            .onSuccess { bytes -> return bytes }
            .exceptionOrNull()

        val developmentBytes = readDevelopmentResourceBytes(resourcePath)
        if (developmentBytes != null) {
            val reason = bundledError?.message?.takeIf { message -> message.isNotBlank() }
            LogKit.i(
                when (reason) {
                    null -> "$logName 已使用源码资源回退: $displayPath"
                    else -> "$logName 已使用源码资源回退: $displayPath, $reason"
                }
            )
            return developmentBytes
        }

        if (bundledError != null) {
            LogKit.w("$logName 加载失败: $displayPath, ${bundledError.message}")
        }
        return null
    }

    private fun readDevelopmentResourceBytes(resourcePath: String): ByteArray? {
        if (resourcePath.startsWith('/') || '\\' in resourcePath) return null
        val normalizedPath = runCatching {
            UntrustedRelativePath.parse(resourcePath).normalized
        }.getOrNull() ?: return null
        if (!normalizedPath.startsWith("files/share-file/")) return null

        var root: String? = PathUtils.getAppPath().trimEnd('/', '\\')
        repeat(DEVELOPMENT_RESOURCE_ROOT_SEARCH_DEPTH) {
            val currentRoot = root?.takeIf { item -> item.isNotBlank() } ?: return null
            val candidate = "$currentRoot/core/src/commonMain/composeResources/$normalizedPath"
            val bytes = runCatching {
                FileUtils.readFile(candidate).getOrNull()
            }.getOrNull()
            if (bytes != null) return bytes
            root = currentRoot.parentPath()
        }
        return null
    }

    private fun String.parentPath(): String? {
        val normalized = trimEnd('/', '\\')
        val separatorIndex = maxOf(normalized.lastIndexOf('/'), normalized.lastIndexOf('\\'))
        return when {
            separatorIndex <= 0 -> null
            else -> normalized.substring(0, separatorIndex)
        }
    }

    private suspend fun getSharedStyles(): String? {
        val resource = loadStaticResource("styles/shared-styles.css")
        if (resource == null) {
            LogKit.w("共享样式资源未找到: styles/shared-styles.css")
            return null
        }
        return runCatching { resource.bytes.decodeToString() }
            .onFailure { error -> LogKit.e("共享样式内容解码失败: ${error.message}", error) }
            .getOrNull()
    }

    private suspend fun getThemeConfigCss(): String {
        val colorSchemes = mainState.currentColorSchemes.value
        val lightScheme = colorSchemes?.light ?: getDefaultColorScheme(false)
        val darkScheme = colorSchemes?.dark ?: getDefaultColorScheme(true)
        val key = ThemeConfigCacheKey(lightHash = lightScheme.hashCode(), darkHash = darkScheme.hashCode())
        themeCssMutex.withLock {
            val cached = cachedThemeCss
            if (cached != null && cached.key == key) return cached.script
            val script = ThemeConfigScriptBuilder.build(lightScheme = lightScheme, darkScheme = darkScheme)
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
        val definition = svgIconDefinition(SvgIcon.Folder)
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
        return StaticResource(
            bytes = bytes,
            contentType = "image/svg+xml",
            etag = "favicon_${lightPrimary}_${darkPrimary}",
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

    private suspend fun LinkShareHttpRequest.readBodyText(
        maxBytes: Long = NetworkSecurityDefaults.networkWork.maxBufferedBodyBytes,
    ): String {
        if (body is LinkShareHttpRequestBody.Bytes) {
            val bytes = body.copyBytes()
            if (bytes.size.toLong() > maxBytes) {
                throw SecurityBoundaryException("BODY_BYTES", "Buffered request body exceeds its route limit")
            }
            return bytes.decodeToString()
        }
        val bytes = mutableListOf<Byte>()
        val buffer = ByteArray(8 * 1024)
        var totalBytes = 0L
        while (true) {
            val read = body.read(buffer, 0, buffer.size)
            if (read < 0) break
            if (read == 0) continue
            totalBytes += read
            if (totalBytes > maxBytes) {
                throw SecurityBoundaryException("BODY_BYTES", "Streamed request body exceeds its route limit")
            }
            repeat(read) { index -> bytes += buffer[index] }
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun LinkShareHttpResponse.withCommonHeaders(request: LinkShareHttpRequest): LinkShareHttpResponse {
        val existing = headers.toMutableList()
        val headerNames = existing.map { item -> item.name.lowercase() }.toMutableSet()
        fun addIfAbsent(header: LinkShareHttpHeader) {
            if (header.name.lowercase() !in headerNames) {
                existing += header
                headerNames += header.name.lowercase()
            }
        }
        LinkShareHttpHeaderPolicies.securityHeaders(request.path).forEach(::addIfAbsent)
        LinkShareHttpHeaderPolicies.corsHeaders(request).forEach(::addIfAbsent)
        return copy(headers = existing)
    }

    private fun LinkShareHttpExchange.responseOrForbidden(): LinkShareHttpResponse {
        return getOrNull(LINK_SHARE_UPLOAD_REJECTION_KEY) ?: LinkShareHttpResponse.bytes(statusCode = 403)
    }

    private data class ThemeConfigCacheKey(val lightHash: Int, val darkHash: Int)
    private data class CachedThemeConfigCss(val key: ThemeConfigCacheKey, val script: String)
}

private fun LinkShareHttpResponse.withExchangeCookies(exchange: LinkShareHttpExchange): LinkShareHttpResponse {
    val cookies = listOfNotNull(
        exchange.getOrNull(LINK_SHARE_PENDING_COOKIE_KEY),
        exchange.getOrNull(LINK_SHARE_PENDING_SESSION_COOKIE_KEY),
    )
    if (cookies.isEmpty()) return this
    return copy(headers = headers + cookies.map { cookie -> LinkShareHttpHeader("Set-Cookie", cookie.toHeaderValue()) })
}

private fun String.urlPath(): String {
    if (isEmpty()) return this
    return split('/').joinToString("/") { segment ->
        if (segment.isEmpty()) "" else encodeUrlPathPart(segment)
    }
}

private fun encodeUrlPathPart(value: String): String {
    val bytes = value.encodeToByteArray()
    return buildString {
        bytes.forEach { byte ->
            val unsigned = byte.toInt() and 0xFF
            val char = unsigned.toChar()
            if (
                char in 'A'..'Z' ||
                char in 'a'..'z' ||
                char in '0'..'9' ||
                char == '-' ||
                char == '_' ||
                char == '.' ||
                char == '~'
            ) {
                append(char)
            } else {
                append('%')
                append(unsigned.toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}

internal fun renderLinkShareShellTemplate(
    template: String,
    apiServer: String,
    sessionToken: String,
    requestPath: String,
    artifactTarget: ShellArtifactTarget = ShellArtifactTarget.Bash,
): String {
    val rootPath = if (requestPath == "/") "" else requestPath.urlPath()
    val validatedManifest = mapOf(
        "#API_SERVER#" to apiServer.requireGeneratedScriptValue(
            name = "API_SERVER",
            maxLength = 512,
            allowedPunctuation = ".-:/[]",
        ),
        "#USER_AGENT#" to "FolderSpan-LinkShare-Script",
        "#LINK_SHARE_SESSION_HEADER#" to LINK_SHARE_SESSION_HEADER,
        "#LINK_SHARE_SESSION_TOKEN#" to sessionToken.requireGeneratedScriptValue(
            name = "LINK_SHARE_SESSION_TOKEN",
            maxLength = 128,
            allowedPunctuation = "-_",
            allowEmpty = true,
        ),
        "#ROOT_PATH#" to rootPath.requireGeneratedScriptValue(
            name = "ROOT_PATH",
            maxLength = 16 * 1024,
            allowedPunctuation = "/%-_.~",
            allowEmpty = true,
        ),
        "#TARGET_DIR#" to "FolderSpanDownload",
    )
    return validatedManifest.entries.fold(template) { rendered, (placeholder, value) ->
        rendered.replace(
            placeholder,
            ShellArtifactValueCodec.encode(artifactTarget, value),
        )
    }
}

private fun String.requireGeneratedScriptValue(
    name: String,
    maxLength: Int,
    allowedPunctuation: String,
    allowEmpty: Boolean = false,
): String {
    if (
        length > maxLength ||
        (!allowEmpty && isEmpty()) ||
        any { char -> !char.isLetterOrDigit() && char !in allowedPunctuation }
    ) {
        throw SecurityBoundaryException(
            code = "INVALID_GENERATED_SCRIPT_VALUE",
            message = "$name is outside the generated-script safe alphabet",
        )
    }
    return this
}

private fun contentDispositionAttachment(fileName: String): String {
    return HttpHeaderText.contentDispositionAttachment(fileName)
}

data class StaticResource(
    val bytes: ByteArray,
    val contentType: String,
    val etag: String,
    val size: Int,
)

private val LINK_SHARE_DEVICE_KEY = LinkShareHttpAttributeKey<Device>("LinkShareDevice")
private val LINK_SHARE_AUTHORIZATION_KEY = LinkShareHttpAttributeKey<LinkShareAuthorization>("LinkShareAuthorization")
private val LINK_SHARE_SESSION_TOKEN_KEY = LinkShareHttpAttributeKey<String>("LinkShareSessionToken")
private val LINK_SHARE_PENDING_COOKIE_KEY = LinkShareHttpAttributeKey<LinkShareHttpCookie>("LinkSharePendingCookie")
private val LINK_SHARE_PENDING_SESSION_COOKIE_KEY = LinkShareHttpAttributeKey<LinkShareHttpCookie>("LinkSharePendingSessionCookie")
private val LINK_SHARE_UPLOAD_REJECTION_KEY = LinkShareHttpAttributeKey<LinkShareHttpResponse>("LinkShareUploadRejection")

private const val LINK_SHARE_AUTH_PATH = "/auth"
private const val LINK_SHARE_CLIENT_COOKIE = "FolderSpanLinkShareClient"
private const val LINK_SHARE_SESSION_COOKIE = "FolderSpanLinkShareSession"
private const val LINK_SHARE_SESSION_HEADER = "X-FolderSpan-Link-Session"
private const val LINK_SHARE_TICKET_QUERY = "ticket"
private const val LINK_SHARE_CLIENT_COOKIE_MAX_AGE_SECONDS = 12 * 60 * 60
private const val LINK_SHARE_SESSION_COOKIE_MAX_AGE_SECONDS = 12 * 60 * 60
private const val SHARED_DOWNLOAD_PREFETCH_CHUNKS = 4
private const val HTTP_SHARE_UPLOAD_CHUNK_SIZE = MAX_LENGTH
private const val DEVELOPMENT_RESOURCE_ROOT_SEARCH_DEPTH = 6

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
    val relativeSegments: List<String>,
)

private data class ShareUploadRequest(
    val target: ShareUploadTarget,
    val item: ShareUploadItem,
    val destinationPath: String,
    val overwrite: Boolean,
    val declaredSize: Long,
    val contentRange: ShareUploadContentRange?,
    val ownerSessionToken: String,
    val uploadId: String,
) {
    fun isChunkContinuation(): Boolean {
        return item.type == ShareUploadItemType.File && contentRange?.isFirst == false
    }

    fun requiresUploadTransactionClaim(): Boolean {
        return item.type == ShareUploadItemType.File && !isChunkContinuation()
    }

    fun uploadPathKey(): String {
        return "${target.path}\u0000$destinationPath"
    }

    fun uploadTransactionKey(): String {
        require(uploadId.isNotBlank()) { "上传事务标识不能为空" }
        return "$ownerSessionToken\u0000$uploadId\u0000${uploadPathKey()}\u0000$declaredSize"
    }
}

private data class PendingShareUpload(
    val transactionKey: String,
    val expiresAtMs: Long,
    val cancelling: Boolean = false,
)

private data class ShareUploadContentRange(
    val start: Long,
    val endInclusive: Long,
    val totalSize: Long,
) {
    val length: Long
        get() = endInclusive - start + 1

    val isFirst: Boolean
        get() = start == 0L

    val isLast: Boolean
        get() = endInclusive + 1 == totalSize
}
