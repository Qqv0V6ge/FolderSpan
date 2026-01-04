package app.filemanager.service.http.client

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin

actual fun createNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient {
    return HttpClient(Darwin) {
        engine {
            configureSession {
                // 禁用系统代理，避免请求被系统代理改写或劫持
                connectionProxyDictionary = emptyMap<Any?, Any?>()
            }
        }
        config()
    }
}
