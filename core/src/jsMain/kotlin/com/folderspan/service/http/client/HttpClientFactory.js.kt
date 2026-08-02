package com.folderspan.service.http.client

import com.folderspan.security.SecurityBoundaryException
import io.ktor.client.*

actual fun createNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient {
    // JS 运行时的代理由浏览器/JS 环境控制，这里不读取系统代理配置
    return HttpClient { config() }
}

actual fun createPinnedNoProxyHttpClient(
    expectedFingerprintSha256: String,
    config: HttpClientConfig<*>.() -> Unit
): HttpClient {
    throw SecurityBoundaryException(
        code = "BROWSER_TLS_PIN_UNAVAILABLE",
        message = "浏览器运行时无法验证设备证书指纹，已拒绝创建需要证书固定的设备客户端",
    )
}

actual fun createDiscoveryNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient {
    return HttpClient { config() }
}
