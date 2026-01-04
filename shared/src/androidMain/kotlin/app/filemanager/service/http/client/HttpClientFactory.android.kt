package app.filemanager.service.http.client

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Android 平台实现：使用 OkHttp 引擎并禁用代理（Proxy.NO_PROXY），
 * 避免请求被系统/网络设置的代理劫持或改变路由。
 */
actual fun createNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(OkHttp) {
        engine {
            // 在 Android 上禁用系统或环境代理
            config {
                proxy(Proxy.NO_PROXY)
                // 提升并发连接与队列能力
                dispatcher(Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 64
                })
                // 扩大连接池以减少连接重建
                connectionPool(ConnectionPool(64, 5, TimeUnit.MINUTES))
                // 合理的超时设置（可按需调整）
                connectTimeout(30, TimeUnit.SECONDS)
                readTimeout(5, TimeUnit.MINUTES)
                writeTimeout(5, TimeUnit.MINUTES)
                retryOnConnectionFailure(true)
            }
        }
        @Suppress("UNCHECKED_CAST")
        this.config()
    }
