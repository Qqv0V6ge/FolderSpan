package app.filemanager.pro.data.remote.api

import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.core.network.GatewayConfig
import app.filemanager.pro.core.network.cache.ApiCachePolicy
import app.filemanager.pro.core.network.cache.ApiResponseCacheStore
import app.filemanager.pro.core.network.cache.FileApiResponseCacheStore
import app.filemanager.pro.data.remote.dto.CreateRatingRequest
import app.filemanager.pro.data.remote.dto.PluginListQuery
import app.filemanager.pro.data.remote.dto.PluginVersionQuery
import app.filemanager.pro.data.remote.dto.PluginVersionRatingQuery
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody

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
                )
            },
        ) {
            client.get(url) {
                applyListQuery(query)
            }
        }
    }

    suspend fun detail(
        pluginId: String,
        authToken: String? = null,
        unlockToken: String? = null,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.plugin("/$pluginId")
        val queryParameters = listOfNotNull(unlockToken?.let { "token" to it })
        return jsonCall(
            cachePolicy = cachePolicy,
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    queryParameters = queryParameters,
                    userScope = authToken,
                )
            },
        ) {
            client.get(url) {
                authToken?.let { auth(it) }
                unlockToken?.let { parameter("token", it) }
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
                )
            },
        ) {
            client.get(url) {
                applyVersionQuery(query)
            }
        }
    }

    suspend fun versionRating(
        pluginId: String,
        versionId: Long,
        query: PluginVersionRatingQuery = PluginVersionRatingQuery(),
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.plugin("/$pluginId/versions/$versionId/rating")
        val queryParameters = query.toCachePairs()
        return jsonCall(
            cachePolicy = cachePolicy,
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    queryParameters = queryParameters,
                )
            },
        ) {
            client.get(url) {
                applyRatingQuery(query)
            }
        }
    }

    suspend fun createRating(
        pluginId: String,
        versionId: Long,
        token: String,
        request: CreateRatingRequest,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.plugin("/$pluginId/versions/$versionId/rating")
        val body = cacheBody(CreateRatingRequest.serializer(), request)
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
                setBody(request)
            }
        }
    }

    private fun HttpRequestBuilder.applyListQuery(query: PluginListQuery) {
        query.page?.let { parameter("page", it) }
        query.pageSize?.let { parameter("pageSize", it) }
        query.keyword?.let { parameter("keyword", it) }
        query.isFree?.let { parameter("isFree", it) }
        query.securityChecked?.let { parameter("securityChecked", it) }
        query.authorId?.let { parameter("authorId", it) }
        query.category?.takeIf { it.isNotEmpty() }?.let { parameter("category", it.joinToString(",")) }
        query.tag?.takeIf { it.isNotEmpty() }?.let { parameter("tag", it.joinToString(",")) }
        query.minPrice?.let { parameter("minPrice", it) }
        query.maxPrice?.let { parameter("maxPrice", it) }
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

    private fun HttpRequestBuilder.applyRatingQuery(query: PluginVersionRatingQuery) {
        query.page?.let { parameter("page", it) }
        query.pageSize?.let { parameter("pageSize", it) }
        query.minScore?.let { parameter("minScore", it) }
        query.maxScore?.let { parameter("maxScore", it) }
        query.startTime?.let { parameter("startTime", it) }
        query.endTime?.let { parameter("endTime", it) }
        query.orderBy?.let { parameter("orderBy", it) }
        query.sort?.let { parameter("sort", it) }
    }

    private fun PluginListQuery.toCachePairs(): List<Pair<String, String>> = buildList {
        page?.let { add("page" to it.toString()) }
        pageSize?.let { add("pageSize" to it.toString()) }
        keyword?.let { add("keyword" to it) }
        isFree?.let { add("isFree" to it.toString()) }
        securityChecked?.let { add("securityChecked" to it.toString()) }
        authorId?.let { add("authorId" to it) }
        category?.takeIf { it.isNotEmpty() }?.let { add("category" to it.joinToString(",")) }
        tag?.takeIf { it.isNotEmpty() }?.let { add("tag" to it.joinToString(",")) }
        minPrice?.let { add("minPrice" to it.toString()) }
        maxPrice?.let { add("maxPrice" to it.toString()) }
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

    private fun PluginVersionRatingQuery.toCachePairs(): List<Pair<String, String>> = buildList {
        page?.let { add("page" to it.toString()) }
        pageSize?.let { add("pageSize" to it.toString()) }
        minScore?.let { add("minScore" to it.toString()) }
        maxScore?.let { add("maxScore" to it.toString()) }
        startTime?.let { add("startTime" to it) }
        endTime?.let { add("endTime" to it) }
        orderBy?.let { add("orderBy" to it) }
        sort?.let { add("sort" to it) }
    }

    private fun ApiCachePolicy.withoutFallback(): ApiCachePolicy =
        if (allowFallback) copy(allowFallback = false) else this
}
