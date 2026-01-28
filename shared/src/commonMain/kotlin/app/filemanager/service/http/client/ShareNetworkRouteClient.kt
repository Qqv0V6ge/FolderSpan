package app.filemanager.service.http.client

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.utils.LogKit
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class ShareNetworkRouteClient(
    private val baseUrl: String,
    private val password: String,
    private val userAgent: String,
    private val httpClient: HttpClient = createNoProxyHttpClient {
        expectSuccess = false
    },
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    internal val requestRegistry = HttpClientRequestRegistry()

    fun disconnect(): Boolean {
        CoroutineScope(Dispatchers.Default).launch {
            runCatching { requestRegistry.cancelAll("链接分享断开") }
        }
        return true
    }

    suspend fun getList(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<FileSimpleInfo>> {
        return requestRegistry.trackResult(requestId, batchId) {
            try {
                val response = httpClient.get {
                    applyRequestDefaults(path)
                    accept(ContentType.Application.Json)
                }
                if (!response.status.isSuccess()) {
                    val text = response.bodyAsText()
                    LogKit.w("链接分享列表失败: HTTP ${response.status.value} $text")
                    return@trackResult Result.failure(Exception(text))
                }
                val text = response.bodyAsText()
                val list = json.decodeFromString<List<FileSimpleInfo>>(text)
                Result.success(list)
            } catch (e: Exception) {
                LogKit.e("链接分享列表异常: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    suspend fun writeBytes(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
        onChunk: suspend (chunk: ByteArray, offset: Long, contentLength: Long?) -> Result<Unit>,
    ): Result<Boolean> {
        return requestRegistry.trackResult(requestId, batchId) {
            try {
                val response = httpClient.get {
                    applyRequestDefaults(path)
                }
                if (!response.status.isSuccess()) {
                    val text = response.bodyAsText()
                    LogKit.w("链接分享下载失败: HTTP ${response.status.value} $text")
                    return@trackResult Result.failure(Exception(text))
                }
                val channel = response.bodyAsChannel()
                val contentLength = response.contentLength()
                val buffer = ByteArray(HttpRouteClientManager.MAX_LENGTH)
                var offset = 0L
                while (true) {
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read <= 0) break
                    val result = onChunk(buffer.copyOf(read), offset, contentLength)
                    if (result.isFailure) {
                        return@trackResult Result.failure(result.exceptionOrNull() ?: Exception("下载失败"))
                    }
                    offset += read
                }
                Result.success(true)
            } catch (e: Exception) {
                LogKit.e("链接分享下载异常: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    suspend fun cancelBatch(batchId: String, reason: String = "取消请求批次"): Int {
        return requestRegistry.cancelBatch(batchId, reason)
    }

    private fun HttpRequestBuilder.applyRequestDefaults(path: String) {
        val normalizedPath = normalizePath(path)
        url.takeFrom(baseUrl)
        url.encodedPath = normalizedPath
        header("X-API-Request", "true")
        header(HttpHeaders.UserAgent, userAgent)
        if (password.isNotBlank()) {
            parameter("pwd", password)
        }
    }

    private fun normalizePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }
}
