package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.cache.ApiCachePolicy
import com.folderspan.pro.core.network.cache.ApiResponseCacheStore
import com.folderspan.pro.core.network.cache.FileApiResponseCacheStore
import com.folderspan.pro.data.remote.dto.CreateRatingRequest
import com.folderspan.pro.data.remote.dto.PluginListQuery
import com.folderspan.pro.data.remote.dto.PluginPackageQuery
import com.folderspan.pro.data.remote.dto.PluginVersionQuery
import com.folderspan.pro.data.remote.dto.PluginVersionRatingQuery
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType

/**
 * Public plugin catalog and acquisition endpoints under /api/v1/plugins.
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
        authToken: String? = null,
    ): JsonResult {
        val url = routes.pluginSimple()
        val queryParameters = query.toCachePairs()
        return jsonCall(
            cachePolicy = cachePolicy.takeIf { authToken == null },
            cacheKey = cachePolicy?.takeIf { authToken == null }?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    queryParameters = queryParameters,
                    userScope = "locale:" + marketplaceLocale(),
                )
            },
        ) {
            client.get(url) {
                authToken?.let { auth(it) }
                header(HttpHeaders.AcceptLanguage, marketplaceLocale())
                applyListQuery(query)
            }
        }
    }

    suspend fun detail(
        pluginId: String,
        authToken: String? = null,
    ): JsonResult {
        val url = routes.plugin("/${pluginId.pluginPathSegment()}")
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
        authToken: String? = null,
    ): JsonResult {
        val url = routes.plugin("/${pluginId.pluginPathSegment()}/versions")
        val queryParameters = query.toCachePairs()
        return jsonCall(
            cachePolicy = cachePolicy.takeIf { authToken == null },
            cacheKey = cachePolicy?.takeIf { authToken == null }?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    queryParameters = queryParameters,
                    userScope = "locale:" + marketplaceLocale(),
                )
            },
        ) {
            client.get(url) {
                authToken?.let { auth(it) }
                header(HttpHeaders.AcceptLanguage, marketplaceLocale())
                applyVersionQuery(query)
            }
        }
    }

    suspend fun facets(authToken: String? = null): JsonResult = jsonCall {
        client.get(routes.plugin("/catalog/facets")) { pluginHeaders(authToken) }
    }

    suspend fun entitlement(pluginId: String, authToken: String): JsonResult = jsonCall {
        client.get(routes.plugin("/${pluginId.pluginPathSegment()}/entitlement")) { pluginHeaders(authToken) }
    }

    suspend fun packageDescriptor(
        pluginId: String,
        versionId: Long,
        query: PluginPackageQuery = PluginPackageQuery(),
        authToken: String? = null,
    ): JsonResult = jsonCall {
        client.get(routes.plugin(versionPath(pluginId, versionId) + "/package")) {
            pluginHeaders(authToken)
            query.platform?.let { parameter("platform", it) }
            query.hostVersion?.let { parameter("hostVersion", it) }
        }
    }

    suspend fun download(
        pluginId: String,
        versionId: Long,
        platform: String,
        hostVersion: String,
        authToken: String? = null,
    ): JsonResult = jsonCall {
        require(platform.isNotBlank() && hostVersion.isNotBlank())
        client.post(routes.plugin(versionPath(pluginId, versionId) + "/download")) {
            pluginHeaders(authToken)
            parameter("platform", platform)
            parameter("hostVersion", hostVersion)
        }
    }

    suspend fun ratings(
        pluginId: String,
        versionId: Long,
        query: PluginVersionRatingQuery = PluginVersionRatingQuery(),
        authToken: String? = null,
    ): JsonResult = jsonCall {
        client.get(routes.plugin(versionPath(pluginId, versionId) + "/rating")) {
            pluginHeaders(authToken)
            query.page?.let { parameter("page", it) }
            query.pageSize?.let { parameter("pageSize", it) }
            query.minScore?.let { parameter("minScore", it) }
            query.maxScore?.let { parameter("maxScore", it) }
            query.startTime?.let { parameter("startTime", it) }
            query.endTime?.let { parameter("endTime", it) }
            query.orderBy?.let { parameter("orderBy", it) }
            query.sort?.let { parameter("sort", it) }
        }
    }

    suspend fun rate(
        pluginId: String,
        versionId: Long,
        request: CreateRatingRequest,
        authToken: String,
    ): JsonResult = jsonCall {
        client.post(routes.plugin(versionPath(pluginId, versionId) + "/rating")) {
            pluginHeaders(authToken)
            contentType(ContentType.Application.Json)
            setBody(request)
        }
    }

    private fun HttpRequestBuilder.pluginHeaders(authToken: String?) {
        authToken?.let { auth(it) }
        header(HttpHeaders.AcceptLanguage, marketplaceLocale())
    }

    private fun versionPath(pluginId: String, versionId: Long): String {
        require(versionId > 0)
        return "/${pluginId.pluginPathSegment()}/versions/$versionId"
    }

    private fun HttpRequestBuilder.applyListQuery(query: PluginListQuery) {
        query.platform?.let { parameter("platform", it) }
        query.page?.let { parameter("page", it) }
        query.pageSize?.let { parameter("pageSize", it) }
        query.keyword?.let { parameter("keyword", it) }
        query.pluginId?.let { parameter("pluginId", it) }
        query.isFree?.let { parameter("isFree", it) }
        query.securityChecked?.let { parameter("securityChecked", it) }
        query.authorId?.let { parameter("authorId", it) }
        query.category?.takeIf { it.isNotEmpty() }?.let { parameter("category", it.joinToString(",")) }
        query.tag?.takeIf { it.isNotEmpty() }?.let { parameter("tag", it.joinToString(",")) }
        query.minPriceMinor?.let { parameter("minPriceMinor", it) }
        query.maxPriceMinor?.let { parameter("maxPriceMinor", it) }
        query.license?.let { parameter("license", it) }
        query.orderBy?.let { parameter("orderBy", it) }
        query.sort?.let { parameter("sort", it) }
    }

    private fun HttpRequestBuilder.applyVersionQuery(query: PluginVersionQuery) {
        query.page?.let { parameter("page", it) }
        query.pageSize?.let { parameter("pageSize", it) }
        query.platform?.let { parameter("platform", it) }
        query.keyword?.let { parameter("keyword", it) }
    }

    private fun PluginListQuery.toCachePairs(): List<Pair<String, String>> = buildList {
        platform?.let { add("platform" to it) }
        page?.let { add("page" to it.toString()) }
        pageSize?.let { add("pageSize" to it.toString()) }
        keyword?.let { add("keyword" to it) }
        pluginId?.let { add("pluginId" to it) }
        isFree?.let { add("isFree" to it.toString()) }
        securityChecked?.let { add("securityChecked" to it.toString()) }
        authorId?.let { add("authorId" to it) }
        category?.takeIf { it.isNotEmpty() }?.let { add("category" to it.joinToString(",")) }
        tag?.takeIf { it.isNotEmpty() }?.let { add("tag" to it.joinToString(",")) }
        minPriceMinor?.let { add("minPriceMinor" to it.toString()) }
        maxPriceMinor?.let { add("maxPriceMinor" to it.toString()) }
        license?.let { add("license" to it) }
        orderBy?.let { add("orderBy" to it) }
        sort?.let { add("sort" to it) }
    }

    private fun PluginVersionQuery.toCachePairs(): List<Pair<String, String>> = buildList {
        page?.let { add("page" to it.toString()) }
        pageSize?.let { add("pageSize" to it.toString()) }
        platform?.let { add("platform" to it) }
        keyword?.let { add("keyword" to it) }
    }

}
