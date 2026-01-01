package app.filemanager.service.http

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

@Suppress("UNUSED_PARAMETER")
actual fun createNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient {
    // JS 引擎默认无代理配置，返回空配置的 HttpClient
    return HttpClient { }
}
