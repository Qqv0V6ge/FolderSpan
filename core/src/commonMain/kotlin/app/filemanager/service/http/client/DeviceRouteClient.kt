package app.filemanager.service.http.client

import app.filemanager.service.data.*
import app.filemanager.utils.LogKit
import app.filemanager.utils.ProtoBufCodec
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime

private const val DEVICE_HEARTBEAT_INITIAL_MAX_RETRIES = 20
private const val DEVICE_HEARTBEAT_INITIAL_STALE_DISCONNECT_MS = 120_000L
private const val DEVICE_HEARTBEAT_INTERVAL_MS = 3_000L
private const val DEVICE_HEARTBEAT_TIMEOUT_MS = 30_000L
private const val DEVICE_HEARTBEAT_CONNECTED_FAILURE_LIMIT = 5
private const val DEVICE_HEARTBEAT_STALE_DISCONNECT_MS = 120_000L

class DeviceRouteClient(
    private val httpClient: HttpClient,
    private val manager: HttpRouteClientManager
) {

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun connectDevice(
        request: DeviceConnectRequest,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<DeviceConnectResponse> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("发起设备连接: id=${request.device.id}, name=${request.device.name}")
            val response = httpClient.post("/api/devices/connect") {
                setFileManagerRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("设备连接请求失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            // 如果服务器没有设置正确的 Content-Type，手动解析
            val responseBody = decodeHttpSuccessBody<DeviceConnectResponse>(response.fileManagerBodyBytes())
            LogKit.d("设备连接结果: ${responseBody.connectType}, tokenLen=${responseBody.token.length}")
            Result.success(responseBody)
            } catch (e: Exception) {
            LogKit.e("设备连接异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun getDeviceTheme(
        isDark: Boolean,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<DeviceThemeResponse> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("获取设备主题 (isDark=$isDark)")
            val request = DeviceThemeRequest(isDark = isDark)
            val response = httpClient.post("/api/devices/theme") {
                setFileManagerRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("获取设备主题失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val responseBody = decodeHttpSuccessBody<DeviceThemeResponse>(response.fileManagerBodyBytes())
            Result.success(responseBody)
            } catch (e: Exception) {
            LogKit.e("获取设备主题异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    @OptIn(ExperimentalTime::class, ExperimentalSerializationApi::class)
    suspend fun heartbeat() {
        val start = Clock.System.now().toEpochMilliseconds()
        var connectedOnce = false
        var backoffMs = 1000L
        var lastSuccessTime = start
        var retryCount = 0
        var consecutiveFailures = 0

        while (true) {
            try {
                retryCount++
                val request = DeviceHeartbeatRequest(
                    clientTimeMillis = Clock.System.now().toEpochMilliseconds()
                )
                val response = httpClient.post("/api/devices/heartbeat") {
                    timeout {
                        requestTimeoutMillis = DEVICE_HEARTBEAT_TIMEOUT_MS
                        connectTimeoutMillis = DEVICE_HEARTBEAT_TIMEOUT_MS
                        socketTimeoutMillis = DEVICE_HEARTBEAT_TIMEOUT_MS
                    }
                    setFileManagerRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
                }

                if (!response.status.isSuccess()) {
                    val error = readHttpResponseException(response)
                    LogKit.w("心跳请求失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                decodeHttpSuccessBody<DeviceHeartbeatResponse>(response.fileManagerBodyBytes())
                connectedOnce = true
                consecutiveFailures = 0  // 心跳成功，重置连续失败计数
                backoffMs = 1_000L
                lastSuccessTime = Clock.System.now().toEpochMilliseconds()
                delay(DEVICE_HEARTBEAT_INTERVAL_MS.milliseconds)
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) throw CancellationException("cancelled")
                if (e is CancellationException) throw e

                consecutiveFailures++
                val now = Clock.System.now().toEpochMilliseconds()

                // 检查最大重试次数
                if (!connectedOnce && retryCount >= DEVICE_HEARTBEAT_INITIAL_MAX_RETRIES) {
                    runCatching { manager.disconnect(notifyCancel = false) }
                    LogKit.e("心跳首次连接重试 $retryCount 次后仍失败，停止: ${e.message}")
                    throw Exception("心跳首次连接重试 $retryCount 次后仍失败")
                }

                if (!connectedOnce && now - start >= DEVICE_HEARTBEAT_INITIAL_STALE_DISCONNECT_MS) {
                    runCatching { manager.disconnect(notifyCancel = false) }
                    LogKit.e(
                        "心跳首次连接超过 ${DEVICE_HEARTBEAT_INITIAL_STALE_DISCONNECT_MS / 1000} 秒仍失败，停止: ${e.message}"
                    )
                    throw e
                }

                // 检查连续失败次数
                if (connectedOnce && consecutiveFailures >= DEVICE_HEARTBEAT_CONNECTED_FAILURE_LIMIT) {
                    runCatching { manager.disconnect(notifyCancel = false) }
                    LogKit.e("心跳连续失败 $consecutiveFailures 次，停止: ${e.message}")
                    throw Exception("心跳连续失败 $consecutiveFailures 次")
                }

                if (now - lastSuccessTime >= DEVICE_HEARTBEAT_STALE_DISCONNECT_MS) {
                    runCatching { manager.disconnect(notifyCancel = false) }
                    LogKit.e("心跳在 ${DEVICE_HEARTBEAT_STALE_DISCONNECT_MS / 1000} 秒内多次连接失败，停止: ${e.message}")
                    throw Exception("心跳在 ${DEVICE_HEARTBEAT_STALE_DISCONNECT_MS / 1000} 秒内多次连接失败")
                }

                LogKit.d(
                    "心跳重试 (第 $retryCount 次，连续失败 $consecutiveFailures 次)，" +
                        "退避 $backoffMs ms，原因: ${e.message.orEmpty()}"
                )
                delay(backoffMs.milliseconds)
                backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
            }
        }
    }
}
