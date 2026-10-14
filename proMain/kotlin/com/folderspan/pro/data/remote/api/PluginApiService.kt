package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.cache.ApiCachePolicy
import com.folderspan.pro.core.network.cache.ApiResponseCacheStore
import com.folderspan.pro.core.network.cache.FileApiResponseCacheStore
import com.folderspan.pro.data.remote.dto.PluginListQuery
import com.folderspan.pro.data.remote.dto.PluginVersionQuery
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders

/**
 * plugin-api wrapper for requests defined under http/plugin-api.
 */
class PluginApiService(
    client: HttpClient,
    config: GatewayConfig = GatewayConfig(),
    cacheStore: ApiResponseCacheStore = FileApiResponseCacheStore(),
) : BaseApiService(client, config, cacheStore) {

    suspend fun ping(cachePolicy: ApiCachePolicy? = null): JsonResult {
        val url = routes.plugin("/ping")
        return jsonCall(
            cachePolicy = cachePolicy,
            cacheKey = cachePolicy?.let { cacheKey(method = "GET", url = url) },
        ) {
            client.get(url)
        }
    }

    suspend fun list(
        query: PluginListQuery = PluginListQuery(),
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.pluginSimple()
        val queryParameters = query.toCachePairs()
        return jsonCall(
            cachePolicy = cachePolicy,
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    queryParameters = queryParameters,
                    userScope = "locale:" + marketplaceLocale(),
                )
            },
        ) {
            client.get(url) {
                header(HttpHeaders.AcceptLanguage, marketplaceLocale())
                applyListQuery(query)
            }
        }
    }

    suspend fun detail(
        pluginId: String,
        authToken: String? = null,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.plugin("/$pluginId")
        return jsonCall {
            client.get(url) {
                authToken?.let { auth(it) }
                header(HttpHeaders.AcceptLanguage, marketplaceLocale())
            }
        }
    }

    suspend fun versions(
        pluginId: String,
        query: PluginVersionQuery = PluginVersionQuery(),
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.plugin("/$pluginId/versions")
        val queryParameters = query.toCachePairs()
        return jsonCall(
            cachePolicy = cachePolicy,
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    queryParameters = queryParameters,
                    userScope = "locale:" + marketplaceLocale(),
                )
            },
        ) {
            client.get(url) {
                header(HttpHeaders.AcceptLanguage, marketplaceLocale())
                applyVersionQuery(query)
            }
        }
    }

    private fun HttpRequestBuilder.applyListQuery(query: PluginListQuery) {
        query.platform?.let { parameter("platform", it) }
        query.page?.let { parameter("page", it) }
        query.pageSize?.let { parameter("pageSize", it) }
        query.keyword?.let { parameter("keyword", it) }
        query.isFree?.let { parameter("isFree", it) }
        query.securityChecked?.let { parameter("securityChecked", it) }
        query.authorId?.let { parameter("authorId", it) }
        query.category?.takeIf { it.isNotEmpty() }?.let { parameter("category", it.joinToString(",")) }
        query.tag?.takeIf { it.isNotEmpty() }?.let { parameter("tag", it.joinToString(",")) }
        query.minPriceMinor?.let { parameter("minPriceMinor", it) }
        query.maxPriceMinor?.let { parameter("maxPriceMinor", it) }
        query.status?.let { parameter("status", it) }
        query.license?.let { parameter("license", it) }
        query.orderBy?.let { parameter("orderBy", it) }
        query.sort?.let { parameter("sort", it) }
    }

    private fun HttpRequestBuilder.applyVersionQuery(query: PluginVersionQuery) {
        query.page?.let { parameter("page", it) }
        query.pageSize?.let { parameter("pageSize", it) }
        query.status?.let { parameter("status", it) }
        query.platform?.let { parameter("platform", it) }
        query.keyword?.let { parameter("keyword", it) }
    }

    private fun PluginListQuery.toCachePairs(): List<Pair<String, String>> = buildList {
        platform?.let { add("platform" to it) }
        page?.let { add("page" to it.toString()) }
        pageSize?.let { add("pageSize" to it.toString()) }
        keyword?.let { add("keyword" to it) }
        isFree?.let { add("isFree" to it.toString()) }
        securityChecked?.let { add("securityChecked" to it.toString()) }
        authorId?.let { add("authorId" to it) }
        category?.takeIf { it.isNotEmpty() }?.let { add("category" to it.joinToString(",")) }
        tag?.takeIf { it.isNotEmpty() }?.let { add("tag" to it.joinToString(",")) }
        minPriceMinor?.let { add("minPriceMinor" to it.toString()) }
        maxPriceMinor?.let { add("maxPriceMinor" to it.toString()) }
        status?.let { add("status" to it) }
        license?.let { add("license" to it) }
        orderBy?.let { add("orderBy" to it) }
        sort?.let { add("sort" to it) }
    }

    private fun PluginVersionQuery.toCachePairs(): List<Pair<String, String>> = buildList {
        page?.let { add("page" to it.toString()) }
        pageSize?.let { add("pageSize" to it.toString()) }
        status?.let { add("status" to it) }
        platform?.let { add("platform" to it) }
        keyword?.let { add("keyword" to it) }
    }

}
