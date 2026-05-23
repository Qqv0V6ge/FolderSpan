package app.filemanager.service.http.server

import android.provider.OpenableColumns
import androidx.core.net.toUri
import app.filemanager.androidContext
import app.filemanager.service.http.tls.DeviceTlsIdentity
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.LogKit
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import kotlinx.coroutines.*
import org.slf4j.LoggerFactory
import java.io.File
import java.io.InputStream
import java.net.ServerSocket

/**
 * HttpShareFileServer的Android平台实现类
 *
 * 用于在Android设备上创建HTTP文件共享服务器，允许其他设备通过HTTP协议访问共享文件
 * 此实现使用Ktor的Netty引擎作为HTTP服务器，以同时支持HTTP和HTTPS连接器
 */
actual class HttpShareFileServer private actual constructor(fileShareState: FileShareState) :
    HttpShareFileServerCommon(fileShareState) {
    private val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val schemeSwitchingHttpProxy = HttpPortSchemeSwitchingProxy()
    private val schemeRedirectingTlsProxy = HttpSchemeRedirectingTlsProxy()
    private var serverStartJob: Job? = null

    /**
     * 单例实现，确保整个应用中只有一个HTTP共享服务器实例
     */
    actual companion object {
        /**
         * 使用volatile确保多线程环境下的可见性
         */
        @Volatile
        private var instance: HttpShareFileServer? = null

        /**
         * 获取HttpShareFileServer实例
         * 使用双重检查锁定模式实现单例
         *
         * @param fileShareState 文件共享状态对象
         * @return HttpShareFileServer实例
         */
        actual fun getInstance(fileShareState: FileShareState): HttpShareFileServer {
            return instance ?: synchronized(this) {
                instance ?: HttpShareFileServer(fileShareState).also { item -> instance = item }
            }
        }
    }

    /**
     * 启动HTTP服务器
     *
     * @param port 服务器监听端口，默认为12040
     */
    actual override fun start(port: Int) {
        if (serverStartJob?.isActive == true || isRunning()) {
            LogKit.d("HttpShareFileServer 已在运行，跳过重复启动")
            fileShareState.updateHttpServerRunning(true)
            return
        }

        try {
            val httpsPort = defaultLinkShareHttpsPort(port)
            val internalHttpPort = if (httpsPort != null) {
                allocateInternalServerPort(port, httpsPort)
            } else {
                port
            }
            val internalHttpsPort = httpsPort?.let { publicHttpsPort ->
                allocateInternalServerPort(port, publicHttpsPort, internalHttpPort)
            }
            if (httpsPort != null && internalHttpsPort != null) {
                schemeSwitchingHttpProxy.start(
                    publicHttpPort = port,
                    internalHttpPort = internalHttpPort,
                    internalTlsPort = internalHttpsPort
                )
                schemeRedirectingTlsProxy.start(
                    publicHttpsPort = httpsPort,
                    internalTlsPort = internalHttpsPort,
                    httpPort = port
                )
            }
            configureLinkSharePorts(port, httpsPort)
            LogKit.i(
                "启动 HttpShareFileServer，HTTP端口: $port, HTTPS端口: ${httpsPort ?: "不可用"}, " +
                    "内部HTTP端口: $internalHttpPort, 内部TLS端口: ${internalHttpsPort ?: "不可用"}"
            )
            val engine = embeddedServer(
                Netty,
                applicationEnvironment {
                    log = LoggerFactory.getLogger("ktor.application")
                },
                { envConfig(internalHttpPort, internalHttpsPort, bindHttpLocalhost = httpsPort != null) },
                module = { configureFileSharing() },
            )
            server = engine
            fileShareState.updateHttpServerRunning(true)
            serverStartJob = serverScope.launch {
                try {
                    engine.start(wait = true)
                } catch (_: CancellationException) {
                    // stop() 触发协程取消属于正常流程
                } catch (error: Throwable) {
                    val message = error.toServerStartFailureMessage(port)
                    LogKit.e("HttpShareFileServer 运行失败: $message", error)
                    if (server === engine) {
                        server = null
                    }
                    stopTransportProxies()
                    fileShareState.updateHttpServerRunning(false)
                    if (error.isPortInUseFailure()) {
                        notifyServerPortInUse("简易分享服务", port)
                    } else {
                        notifyServerStartFailure("简易分享服务", port, error)
                    }
                }
            }
            LogKit.i("HttpShareFileServer 启动请求已提交，端口: $port")
        } catch (e: Exception) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e("启动 HttpShareFileServer 失败: $message", e)
            server = null
            serverStartJob = null
            runBlocking { stopTransportProxies() }
            fileShareState.updateHttpServerRunning(false)
            notifyServerStartFailure("简易分享服务", port, e)
        }
    }

    /**
     * 停止HTTP服务器
     *
     * 在协程中执行，确保不阻塞主线程
     */
    actual override suspend fun stop() {
        withContext(Dispatchers.IO) {
            stopTransportProxies()
            try {
                server?.stop(500, 1000) // 优雅关闭，等待500ms，最长1000ms
            } catch (e: Exception) {
                e.printStackTrace()
            }
            try {
                serverStartJob?.cancelAndJoin()
            } catch (e: Exception) {
                LogKit.w("取消 HttpShareFileServer 协程失败: ${e.message}", e)
            } finally {
                serverStartJob = null
                server = null
                fileShareState.updateHttpServerRunning(false)
            }
        }
    }

    /**
     * 检查服务器是否正在运行
     *
     * @return 如果服务器正在运行返回true，否则返回false
     */
    actual override fun isRunning(): Boolean {
        return server != null
    }

    /**
     * 处理文件下载请求，根据文件路径提供文件内容。
     * 支持范围请求以实现分块文件下载。
     *
     * @param filePath 要下载的文件的路径
     */
    override suspend fun ApplicationCall.downloadFile(filePath: String) {
        val target = resolveDownloadTarget(filePath)
        if (target == null) {
            respond(HttpStatusCode.NotFound, "$filePath 不存在")
            return
        }
        respondDownload(
            fileName = target.fileName,
            fileSize = target.fileSize,
            contentType = target.contentType,
            notFoundMessage = "$filePath 不存在",
            inputProvider = target.inputProvider
        )
    }

    private data class DownloadTarget(
        val fileName: String,
        val fileSize: Long,
        val contentType: ContentType,
        val inputProvider: () -> InputStream?
    )

    private fun resolveDownloadTarget(filePath: String): DownloadTarget? {
        if (filePath.startsWith("content://")) {
            val resolver = androidContext().contentResolver
            val uri = filePath.toUri()
            var fileName = uri.lastPathSegment ?: "file"
            var fileSize = -1L
            val mimeType = resolver.getType(uri) ?: "application/octet-stream"
            runCatching {
                resolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIndex != -1) {
                            fileName = cursor.getString(nameIndex) ?: fileName
                        }
                        if (sizeIndex != -1) {
                            fileSize = cursor.getLong(sizeIndex)
                        }
                    }
                }
            }.onFailure { error ->
                LogKit.w("读取内容Uri元数据失败: $filePath, ${error.message}")
            }
            val contentType = runCatching { ContentType.parse(mimeType) }
                .getOrDefault(ContentType.Application.OctetStream)
            return DownloadTarget(
                fileName = fileName,
                fileSize = fileSize,
                contentType = contentType,
                inputProvider = { resolver.openInputStream(uri) }
            )
        }

        val file = File(filePath)
        if (!file.exists()) {
            return null
        }
        return DownloadTarget(
            fileName = file.name,
            fileSize = file.length(),
            contentType = ContentType.Application.OctetStream,
            inputProvider = { file.inputStream() }
        )
    }

    private suspend fun ApplicationCall.respondDownload(
        fileName: String,
        fileSize: Long,
        contentType: ContentType,
        notFoundMessage: String,
        inputProvider: () -> InputStream?
    ) {
        response.header(
            HttpHeaders.ContentDisposition,
            ContentDisposition.Attachment.withParameter(
                ContentDisposition.Parameters.FileName, fileName
            ).toString()
        )
        response.header(HttpHeaders.CacheControl, "no-cache, no-store, must-revalidate")
        response.header(HttpHeaders.AcceptRanges, "bytes")

        val range = parseRangeHeader(request.header(HttpHeaders.Range), fileSize)
        if (range != null) {
            val rangeSize = range.last - range.first + 1
            response.status(HttpStatusCode.PartialContent)
            response.header(HttpHeaders.ContentRange, "bytes ${range.first}-${range.last}/$fileSize")
            response.header(HttpHeaders.ContentLength, rangeSize.toString())
        } else if (fileSize > 0) {
            response.header(HttpHeaders.ContentLength, fileSize.toString())
        }

        val input = runCatching { inputProvider() }
            .onFailure { error ->
                LogKit.w("打开下载流失败: ${error.message}")
            }
            .getOrNull()
        if (input == null) {
            respond(HttpStatusCode.NotFound, notFoundMessage)
            return
        }
        respondOutputStream(contentType = contentType) {
            input.use { stream ->
                if (range != null) {
                    stream.skipFully(range.first)
                    var bytesRemaining = range.last - range.first + 1
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (bytesRemaining > 0) {
                        val bytesToRead = minOf(buffer.size.toLong(), bytesRemaining).toInt()
                        val bytesRead = stream.read(buffer, 0, bytesToRead)
                        if (bytesRead <= 0) break
                        write(buffer, 0, bytesRead)
                        bytesRemaining -= bytesRead
                    }
                } else {
                    stream.copyTo(this)
                }
            }
        }
    }

    private fun parseRangeHeader(rangeHeader: String?, fileSize: Long): LongRange? {
        if (rangeHeader == null || !rangeHeader.startsWith("bytes=") || fileSize <= 0) return null
        val rangeValue = rangeHeader.substring(6)
        val rangeParts = rangeValue.split("-", limit = 2)
        if (rangeParts.size != 2) return null
        val start = rangeParts[0].toLongOrNull() ?: return null
        val end = if (rangeParts[1].isNotEmpty()) {
            rangeParts[1].toLongOrNull() ?: return null
        } else {
            fileSize - 1
        }
        if (start < 0 || end >= fileSize || start > end) return null
        return start..end
    }

    private fun InputStream.skipFully(target: Long) {
        var remaining = target
        while (remaining > 0) {
            val skipped = skip(remaining)
            if (skipped <= 0) {
                if (read() == -1) {
                    break
                }
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }

    /**
     * 配置服务器连接参数
     *
     * @param port 要监听的端口
     */
    private fun ApplicationEngine.Configuration.envConfig(
        port: Int,
        httpsPort: Int?,
        bindHttpLocalhost: Boolean,
    ) {
        connector {
            this.port = port
            if (bindHttpLocalhost) {
                this.host = "127.0.0.1"
            }
        }
        if (httpsPort != null) {
            val tlsConfig = DeviceTlsIdentity.createServerKeyStoreConfig()
            sslConnector(
                keyStore = tlsConfig.keyStore,
                keyAlias = tlsConfig.keyAlias,
                keyStorePassword = { tlsConfig.passwordChars() },
                privateKeyPassword = { tlsConfig.passwordChars() }
            ) {
                this.port = httpsPort
                this.host = "127.0.0.1"
                enabledProtocols = listOf("TLSv1.3", "TLSv1.2")
            }
        }
    }

    private suspend fun stopTransportProxies() {
        runCatching { schemeSwitchingHttpProxy.stop() }
        runCatching { schemeRedirectingTlsProxy.stop() }
    }

    private fun allocateInternalServerPort(vararg reservedPorts: Int): Int {
        var candidate: Int
        do {
            candidate = ServerSocket(0).use { socket -> socket.localPort }
        } while (reservedPorts.contains(candidate))
        return candidate
    }

    /**
     * 配置文件共享功能
     *
     * 安装必要的Ktor插件并设置路由
     */
    private fun Application.configureFileSharing() {
//        TODO IOS 不支持
//        install(Compression) {
//            gzip {
//                priority = 1.0
//            }
//            deflate {
//                priority = 10.0
//                minimumSize(1024)
//            }
//        }

        // 使用共享的路由配置
        configureRoutes()
    }
}
