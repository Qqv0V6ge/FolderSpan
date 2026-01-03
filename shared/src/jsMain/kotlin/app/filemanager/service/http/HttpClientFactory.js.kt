package app.filemanager.service.http

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

@Suppress("UNUSED_PARAMETER")
actual fun createNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient {
    // JS 运行时的代理由浏览器/JS 环境控制，这里不读取系统代理配置
    return HttpClient { }
}
