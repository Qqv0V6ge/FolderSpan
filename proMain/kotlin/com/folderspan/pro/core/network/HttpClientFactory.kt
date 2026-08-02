package com.folderspan.pro.core.network

import io.ktor.client.*
import io.ktor.client.engine.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.header
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.util.*
import kotlinx.serialization.json.Json

internal const val PRO_API_DEVICE_TYPE_HEADER = "X-Device-Type"
internal const val PRO_API_DEVICE_KEY_HEADER = "X-Device-Key"
internal const val PRO_API_DEVICE_NAME_HEADER = "X-Device-Name"
internal const val PRO_API_HOST_HEADER_VALUE = "127.0.0.1:8888"

fun httpClient(): HttpClient = HttpClient {
    installCommonConfig()
}

internal val defaultJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
    encodeDefaults = true
}

internal fun <T : HttpClientEngineConfig> HttpClientConfig<T>.installCommonConfig(
    requestSigningConfig: RequestSigningConfig = RequestSigningConfig(),
    deviceIdentity: DeviceIdentity = runtimeDeviceIdentity(),
) {
    followRedirects = false
    runtimeHttpProxyConfig()
        ?.takeIf { isExplicitHttpProxySupported() }
        ?.let { proxyConfig ->
            engine {
                proxy = ProxyBuilder.http(proxyConfig.url)
            }
        }
    install(ContentNegotiation) {
        json(defaultJson)
    }
    requestSigningConfig.secret
        ?.trim()
        ?.takeIf { secret -> secret.isNotEmpty() }
        ?.let { signingSecret ->
            install(RequestSigningPlugin) {
                appKey = requestSigningConfig.appKey
                secret = signingSecret
                timestampProvider = requestSigningConfig.timestampProvider
                nonceProvider = requestSigningConfig.nonceProvider
            }
    }
    defaultRequest {
        header(HttpHeaders.ContentType, ContentType.Application.Json)
        header(HttpHeaders.Accept, ContentType.Application.Json)
        header(HttpHeaders.Host, PRO_API_HOST_HEADER_VALUE)
        header(PRO_API_APP_KEY_HEADER, requestSigningConfig.appKey)
        header(PRO_API_DEVICE_TYPE_HEADER, deviceIdentity.type)
        header(PRO_API_DEVICE_KEY_HEADER, deviceIdentity.key)
        header(PRO_API_DEVICE_NAME_HEADER, deviceIdentity.name)
    }
}

private fun isExplicitHttpProxySupported(): Boolean =
    !PlatformUtils.IS_JS && !PlatformUtils.IS_WASM_JS
