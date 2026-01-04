package app.filemanager.service.http.client

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

actual fun createNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient {
    // Wasm/JS 运行时的代理由浏览器控制，这里不读取系统代理配置
    return HttpClient { config() }
}
