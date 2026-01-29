package app.filemanager.service.http.server

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.Device
import app.filemanager.extensions.getClientDeviceInfo
import app.filemanager.extensions.parsePath
import app.filemanager.service.http.plugins.installCORS
import app.filemanager.service.http.plugins.installHttpSecurityHeaders
import app.filemanager.service.http.server.templates.HtmlTemplates
import app.filemanager.service.http.server.templates.PageAssets
import app.filemanager.service.http.server.templates.SvgIcon
import app.filemanager.service.http.server.templates.ThemeConfigScriptBuilder
import app.filemanager.service.http.server.templates.route.BreadcrumbItem
import app.filemanager.service.http.server.websocket.HttpShareWebSocketRoutes
import app.filemanager.ui.state.file.FileShareState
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
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * HttpShareFileServer的通用功能抽象类，包含Android和JVM平台共享的代码
 */
abstract class HttpShareFileServerCommon(protected val fileShareState: FileShareState) :
    HttpShareFileServerInterface,
    KoinComponent {
    protected var server: EmbeddedServer<*, *>? = null
    private val mainState: MainState by inject()
    private val webSocketRoutes by lazy {
        HttpShareWebSocketRoutes(
            fileShareState = fileShareState,
            getPageAssets = ::getPageAssets,
            loadStaticResource = ::loadStaticResource,
            getFaviconResource = ::buildFaviconResource
        )
    }

    private val themeCssMutex = Mutex()
    private var cachedThemeCss: CachedThemeConfigCss? = null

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

    @OptIn(ExperimentalResourceApi::class)
    fun Application.configureRoutes(mode: HttpShareServerMode) {
        installCORS()
        installHttpSecurityHeaders()
        when (mode) {
            HttpShareServerMode.Route -> configureHttpRoutes()
            HttpShareServerMode.WebSocket -> webSocketRoutes.register(this)
        }
    }

    @OptIn(ExperimentalResourceApi::class)
    private fun Application.configureHttpRoutes() {
        routing {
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
                install(createRouteScopedPlugin("DeviceCheck") {
                    onCall { call ->
                        val device = call.getClientDeviceInfo()
                        if (device == null) {
                            LogKit.w("链接分享设备信息无效，缺少 User-Agent")
                            call.respond(HttpStatusCode.Forbidden)
                            return@onCall
                        }

                        if (fileShareState.rejectedLinkShareDevices.contains(device)) {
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

                        // 已授权设备直接跳过后续逻辑，避免重复授权或覆盖状态
                        if (fileShareState.authorizedLinkShareDevices.containsKey(clientRequest)) {
                            return@onCall
                        }

                        if (fileShareState.autoAuthorizeSameDevice.value) {
                            // 若相同 host(id) 已授权，则为当前请求设备自动授权并跳过
                            val sameHostAuthorized = fileShareState.authorizedLinkShareDevices.entries
                                .firstOrNull { item ->  item.key.hasSameHost(clientRequest) }
                            if (sameHostAuthorized != null) {
                                // 不替换原有授权，仅为当前设备复制授权，避免重复认证
                                fileShareState.authorizedLinkShareDevices[clientRequest] = sameHostAuthorized.value
                                LogKit.i("同 host 自动授权: ${clientRequest.id}")
                                // 清理等待列表中可能存在的相同 host 设备
                                val toRemove = fileShareState.pendingLinkShareDevices.filter { item ->  item.hasSameHost(clientRequest) }
                                if (toRemove.isNotEmpty()) {
                                    fileShareState.removePendingLinkShareDevices(toRemove)
                                }
                                return@onCall
                            }
                        }

                        // 自动批准
                        if (fileShareState.autoApprove.value) {
                            fileShareState.authorizedLinkShareDevices[clientRequest] =
                                Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
                            LogKit.i("自动批准链接分享: $clientRequest")
                        }

                        // 添加到待授权列表
                        if (
                            !fileShareState.pendingLinkShareDevices.contains(clientRequest) &&
                            !fileShareState.authorizedLinkShareDevices.containsKey(clientRequest)
                        ) {
                            fileShareState.addPendingLinkShareDevice(clientRequest)
                            LogKit.d("加入待授权列表: $clientRequest")
                        }

                        // 密码验证
                        if (
                            fileShareState.connectPassword.value.isNotEmpty() &&
                            !fileShareState.authorizedLinkShareDevices.containsKey(clientRequest)
                        ) {
                            if (call.request.queryParameters["pwd"] != fileShareState.connectPassword.value) {
                                if (call.isApiRequest()) {
                                    LogKit.w("链接分享密码错误(API)")
                                    call.respond(HttpStatusCode.Unauthorized, "请输入正确密码！")
                                } else {
                                    LogKit.w("链接分享密码错误(HTML)")
                                    val pageAssets = getPageAssets()
                                    call.respondHtml {
                                        HtmlTemplates.passwordPage("请输入正确密码！", assets = pageAssets)(this)
                                    }
                                }
                                return@onCall
                            } else {
                                LogKit.d("链接分享密码验证通过")
                                fileShareState.removePendingLinkShareDevice(clientRequest.id)
                                fileShareState.authorizedLinkShareDevices[clientRequest] =
                                    Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
                            }
                        }
                    }
                })

                get("/") {
                    val clientRequest = call.attributes.getOrNull(LINK_SHARE_DEVICE_KEY) ?: call.getClientDeviceInfo()!!
                    LogKit.i("链接分享请求 GET / 来自设备: id=${clientRequest.id}, name=${clientRequest.name}, type=${clientRequest.type}")
                    fileShareState.deviceRequestLog.getOrPut(clientRequest) { DeviceRequestLogUtils(clientRequest) }
                        .addPath("/")

                    val sharedFileInfo = fileShareState.authorizedLinkShareDevices[clientRequest]
                    val files = sharedFileInfo?.second ?: listOf()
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

                    LogKit.d("根目录列表: count=${files.size}")
                    call.respondByRequestType(
                        call.request.queryParameters["search"],
                        files
                            .filter { file ->
                                val searchMatch =
                                    file.name.contains(call.request.queryParameters["search"] ?: "")
                                val visibilityMatch =
                                    if (sharedFileInfo?.first == true) true else !file.isHidden
                                searchMatch && visibilityMatch
                            }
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
                    LogKit.i("链接分享请求 GET ${urlPath} 来自设备: id=${clientRequest.id}, name=${clientRequest.name}, type=${clientRequest.type}")
                    fileShareState.deviceRequestLog.getOrPut(clientRequest) { DeviceRequestLogUtils(clientRequest) }
                        .addPath(urlPath)

                    val files =
                        fileShareState.authorizedLinkShareDevices[clientRequest] ?: return@get call.respondRedirect(
                            "/",
                            permanent = false
                        )


                    val parentFileSimpleInfo = files.second.find { item ->  urlPath.indexOf("/${item.name}") == 0 }
                    if (parentFileSimpleInfo == null) {
                        if (call.isApiRequest()) {
                            return@get call.respond(HttpStatusCode.NotFound, "路径不存在")
                        } else {
                            return@get call.respondRedirect("/", permanent = false)
                        }
                    }

                    val pathSegments = urlPath.parsePath()
                    val relativeSegments = resolveSharedRelativeSegments(parentFileSimpleInfo, pathSegments)
                    val path = buildSharedPath(parentFileSimpleInfo.path, relativeSegments)
                    val fileSimpleInfoResult = FileUtils.getFile(path).getOrNull()

                    // 如果文件信息结果为空，则重定向到根目录
                    if (fileSimpleInfoResult == null) {
                        if (path.startsWith("content://")) {
                            LogKit.i("下载文件(内容Uri): $path")
                            call.downloadFile(path)
                            return@get
                        }
                        if (call.isApiRequest()) {
                            LogKit.w("API 请求文件不存在: $path")
                            return@get call.respond(HttpStatusCode.NotFound, "文件不存在")
                        } else {
                            LogKit.w("HTML 请求文件不存在，重定向根目录: $path")
                            return@get call.respondRedirect("/", permanent = false)
                        }
                    }

                    // 检查路径中的每个段落，判断是否包含隐藏文件
                    if (files.first == false && buildSharedPathChecks(
                            parentFileSimpleInfo.path,
                            relativeSegments
                        ).any { checkPath ->
                            val fileSimpleInfo = FileUtils.getFile(checkPath).getOrNull()
                            fileSimpleInfo != null && fileSimpleInfo.isHidden == true
                        }
                    ) {
                        if (call.isApiRequest()) {
                            LogKit.w("无权访问隐藏文件: $urlPath")
                            return@get call.respond(HttpStatusCode.Forbidden, "无权访问隐藏文件")
                        } else {
                            return@get call.respondRedirect("/", permanent = false)
                        }
                    }

                    // 下载文件
                    if (!fileSimpleInfoResult.isDirectory) {
                        LogKit.i("下载文件: ${fileSimpleInfoResult.path}")
                        call.downloadFile(fileSimpleInfoResult.path)
                        return@get
                    }

                    val fileSimpleInfos = PathUtils.getFileAndFolder(path).getOrDefault(listOf())
                        .filter { file ->
                            val searchMatch = file.name.contains(call.request.queryParameters["search"] ?: "")
                            val visibilityMatch = if (files.first == true) true else !file.isHidden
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
                "PowerShell" to Pair("ps1", readShellFile("files/share-file/shell/script.ps1"))
            )

            LogKit.d("HTML 列表响应: count=${files.size}")
            val breadcrumbs = buildBreadcrumbs(request.path())
            respondHtml {
                HtmlTemplates.indexPage(
                    search = search,
                    files = files,
                    scripts = scripts,
                    breadcrumbs = breadcrumbs,
                    assets = pageAssets
                )(this)
            }
        }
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
        return _root_ide_package_.app.filemanager.service.http.server.templates.PageAssets(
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
            .replace("#ROOT_PATH#", if (request.path() == "/") "" else request.path())
            .replace("#TARGET_DIR#", if (paths.isEmpty()) "" else paths.last().decodeURLQueryComponent())
    }

    private fun Device.hasSameHost(other: Device): Boolean {
        return id == other.id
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
        breadcrumbs += _root_ide_package_.app.filemanager.service.http.server.templates.route.BreadcrumbItem(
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
    ): List<String> {
        if (pathSegments.isEmpty()) {
            return emptyList()
        }
        return if (pathSegments.first() == root.name) {
            pathSegments.drop(1)
        } else {
            pathSegments
        }
    }

    private fun buildSharedPath(rootPath: String, relativeSegments: List<String>): String {
        if (relativeSegments.isEmpty()) {
            return rootPath
        }
        val separator = PathUtils.getPathSeparator()
        val normalizedRootPath = rootPath.trimEnd('/', '\\')
        return normalizedRootPath + separator + relativeSegments.joinToString(separator)
    }

    private fun buildSharedPathChecks(rootPath: String, relativeSegments: List<String>): List<String> {
        val paths = mutableListOf(rootPath)
        if (relativeSegments.isEmpty()) {
            return paths
        }
        relativeSegments.indices.forEach { index ->
            paths.add(buildSharedPath(rootPath, relativeSegments.subList(0, index + 1)))
        }
        return paths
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
            _root_ide_package_.app.filemanager.service.http.server.templates.svgIconDefinition(SvgIcon.Folder)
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
