package app.filemanager.pro.data.remote.api

import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.core.network.GatewayConfig
import app.filemanager.pro.core.network.cache.ApiCachePolicy
import app.filemanager.pro.core.network.cache.ApiResponseCacheStore
import app.filemanager.pro.core.network.cache.FileApiResponseCacheStore
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.json.buildJsonObject

/**
 * order-api wrapper for requests defined under http/order-api.
 */
class OrderApiService(
    client: HttpClient,
    config: GatewayConfig = GatewayConfig(),
    cacheStore: ApiResponseCacheStore = FileApiResponseCacheStore(),
) : BaseApiService(client, config, cacheStore) {

    suspend fun ping(cachePolicy: ApiCachePolicy? = null): JsonResult {
        val url = routes.order("/ping")
        return jsonCall(
            cachePolicy = cachePolicy,
            cacheKey = cachePolicy?.let { cacheKey(method = "GET", url = url) },
        ) {
            client.get(url)
        }
    }

    suspend fun createPluginOrder(
        pluginId: String,
        token: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.order("/plugins/$pluginId/orders")
        val body = cacheBody(buildJsonObject { })
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "POST",
                    url = url,
                    body = body,
                    userScope = token,
                )
            },
        ) {
            client.post(url) {
                auth(token)
                setBody(buildJsonObject { })
            }
        }
    }

    suspend fun getOrder(
        orderNo: String,
        token: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.order("/orders/$orderNo")
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    userScope = token,
                )
            },
        ) {
            client.get(url) {
                auth(token)
            }
        }
    }

    suspend fun payOrder(
        orderNo: String,
        token: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.order("/orders/$orderNo/pay")
        val body = cacheBody(buildJsonObject { })
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "POST",
                    url = url,
                    body = body,
                    userScope = token,
                )
            },
        ) {
            client.post(url) {
                auth(token)
                setBody(buildJsonObject { })
            }
        }
    }

    private fun ApiCachePolicy.withoutFallback(): ApiCachePolicy =
        if (allowFallback) copy(allowFallback = false) else this
}
