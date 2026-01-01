package app.filemanager.service.http.client

import app.filemanager.service.data.DeviceConnectRequest
import app.filemanager.service.data.DeviceConnectResponse
import app.filemanager.service.data.DeviceThemeRequest
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.http.HttpRouteClientManager
import app.filemanager.utils.CryptoProtoBuf
import app.filemanager.utils.LogKit
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.sse.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

class DeviceRouteClient(
    private val httpClient: HttpClient,
    private val manager: HttpRouteClientManager
) {

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun connectDevice(request: DeviceConnectRequest): Result<DeviceConnectResponse> {
        return try {
            LogKit.i("发起设备连接: id=${request.device.id}, name=${request.device.name}")
            val response = httpClient.post("/api/devices/connect") {
                setBody(CryptoProtoBuf.encode(request))
            }

            if (!response.status.isSuccess()) {
                val text = response.bodyAsText()
                LogKit.w("设备连接请求失败: HTTP ${response.status.value} $text")
                throw Exception(text)
            }

            // 如果服务器没有设置正确的 Content-Type，手动解析
            val responseBody: DeviceConnectResponse = CryptoProtoBuf.decode(response.body())
            LogKit.d("设备连接结果: ${responseBody.connectType}, tokenLen=${responseBody.token.length}")
            Result.success(responseBody)
        } catch (e: Exception) {
            LogKit.e("设备连接异常: ${e.message}", e)
            Result.failure(e)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun getDeviceTheme(isDark: Boolean): Result<DeviceThemeResponse> {
        return try {
            LogKit.i("获取设备主题 (isDark=$isDark)")
            val request = DeviceThemeRequest(isDark = isDark)
            val response = httpClient.post("/api/devices/theme") {
                setBody(CryptoProtoBuf.encode(request))
            }

            if (!response.status.isSuccess()) {
                val text = response.bodyAsText()
                LogKit.w("获取设备主题失败: HTTP ${response.status.value} $text")
                throw Exception(text)
            }

            val responseBody: DeviceThemeResponse = CryptoProtoBuf.decode(response.body())
            Result.success(responseBody)
        } catch (e: Exception) {
            LogKit.e("获取设备主题异常: ${e.message}", e)
            Result.failure(e)
        }
    }

    @OptIn(ExperimentalTime::class, ExperimentalSerializationApi::class)
    suspend fun heartbeat() {
        val start = Clock.System.now().toEpochMilliseconds()
        var connectedOnce = false
        var backoffMs = 1000L
        var lastAttemptTime = start
        var retryCount = 0
        var consecutiveFailures = 0
        val maxRetries = 10  // 最大重试次数

        while (true) {
            try {
                retryCount++
                val connectSignal = CompletableDeferred<Unit>()
                coroutineScope {
                    val job = launch {
                        // 使用传入的 httpClient 进行 SSE 连接
                        // httpClient 已经配置了 URL、token 和基础超时
                        httpClient.sse(
                            urlString = "/api/devices/heartbeat",
                            request = {
                                // 为这个特定请求设置超时
                                timeout {
                                    requestTimeoutMillis = 5_000L  // 5秒请求超时
                                    connectTimeoutMillis = 5_000L  // 5秒连接超时
                                    socketTimeoutMillis = 5_000L   // 5秒 socket 超时
                                }
                            }
                        ) {
                            if (!connectSignal.isCompleted) connectSignal.complete(Unit)

                            incoming.collect { event ->
                                when (event.event?.lowercase()) {
                                    "unauthorized" -> {
                                        LogKit.w("心跳未授权，终止")
                                        throw Exception("unauthorized")
                                    }

                                    "alive" -> {}
                                    "error" -> {
                                        LogKit.w("心跳错误事件")
                                        throw Exception("heartbeat error")
                                    }
                                }
                            }

                            LogKit.w("心跳连接关闭，准备重试")
                            throw Exception("heartbeat closed")
                        }
                    }

                    val connected = withTimeoutOrNull(5_000L) {
                        connectSignal.await(); true
                    } ?: false
                    if (!connected) {
                        job.cancelAndJoin()
                        LogKit.w("心跳连接超时，准备重试")
                        throw Exception("heartbeat connect timeout")
                    }

                    connectedOnce = true
                    consecutiveFailures = 0  // 连接成功，重置连续失败计数
                    backoffMs = 1_000L
                    lastAttemptTime = Clock.System.now().toEpochMilliseconds()
                    job.join()
                    LogKit.w("心跳结束，准备重试")
                    throw Exception("heartbeat ended")
                }
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) throw CancellationException("cancelled")
                if (e is CancellationException) throw e

                consecutiveFailures++
                val now = Clock.System.now().toEpochMilliseconds()

                // 检查最大重试次数
                if (!connectedOnce && retryCount >= maxRetries) {
                    runCatching { manager.disconnect() }
                    LogKit.e("心跳首次连接重试 $retryCount 次后仍失败，停止: ${e.message}")
                    throw Exception("心跳首次连接重试 $retryCount 次后仍失败")
                }

                if (!connectedOnce && now - start >= 60 * 1000L) {
                    runCatching { manager.disconnect() }
                    LogKit.e("心跳首次连接超过 1 分钟仍失败，停止: ${e.message}")
                    throw e
                }

                // 检查连续失败次数
                if (connectedOnce && consecutiveFailures >= 5) {
                    runCatching { manager.disconnect() }
                    LogKit.e("心跳连续失败 $consecutiveFailures 次，停止: ${e.message}")
                    throw Exception("心跳连续失败 $consecutiveFailures 次")
                }

                if (now - lastAttemptTime >= 30_000L) {
                    runCatching { manager.disconnect() }
                    LogKit.e("心跳在 30 秒内多次连接失败，停止: ${e.message}")
                    throw Exception("心跳在 30 秒内多次连接失败")
                }

                delay(backoffMs)
                LogKit.d("心跳重试 (第 $retryCount 次，连续失败 $consecutiveFailures 次)，退避 $backoffMs ms")
                backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
            }
        }
    }
}
