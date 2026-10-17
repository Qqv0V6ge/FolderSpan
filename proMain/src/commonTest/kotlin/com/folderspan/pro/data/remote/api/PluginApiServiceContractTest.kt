package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.cache.ApiCacheKey
import com.folderspan.pro.core.network.cache.ApiCachePolicy
import com.folderspan.pro.core.network.cache.ApiResponseCacheStore
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.dto.CreateRatingRequest
import com.folderspan.pro.data.remote.dto.PluginListQuery
import com.folderspan.pro.data.remote.dto.PluginPackageQuery
import com.folderspan.pro.data.remote.dto.PluginVersionQuery
import com.folderspan.pro.data.remote.dto.PluginVersionRatingQuery
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

class PluginApiServiceContractTest {
    @Test
    fun catalogFiltersUseCurrentSwaggerNamesAndPreserveIntegerPrices() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val client = client(requests)
        try {
            val api = PluginApiService(client, GatewayConfig("https://gateway.test"))
            assertIs<ApiResult.Success<JsonElement>>(api.list(PluginListQuery(
                pluginId = "org.example.archive", platform = "linux", keyword = "中文 & zip",
                authorId = "author", category = listOf("files", "tools"), tag = listOf("zip", "local"),
                isFree = false, securityChecked = true, minPriceMinor = 1001, maxPriceMinor = 9007199254740991L,
                license = "MIT", orderBy = "price", sort = "asc",
            )))
            val request = requests.single()
            assertEquals("/api/v1/plugins/simple", request.url.encodedPath)
            assertEquals(mapOf(
                "page" to "1", "pageSize" to "10", "pluginId" to "org.example.archive", "platform" to "linux",
                "keyword" to "中文 & zip", "authorId" to "author", "category" to "files,tools", "tag" to "zip,local",
                "isFree" to "false", "securityChecked" to "true", "minPriceMinor" to "1001",
                "maxPriceMinor" to "9007199254740991", "license" to "MIT", "orderBy" to "price", "sort" to "asc",
            ), request.url.parameters.entries().associate { it.key to it.value.single() })
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals(marketplaceLocale(), request.headers[HttpHeaders.AcceptLanguage])

            assertIs<ApiResult.Success<JsonElement>>(api.versions("org.example.archive",
                PluginVersionQuery(page = 2, pageSize = 50, platform = "linux", keyword = "stable")))
            assertEquals(setOf("page", "pageSize", "platform", "keyword"), requests.last().url.parameters.names())
            assertFalse("status" in requests.last().url.parameters.names())
        } finally { client.close() }
    }

    @Test
    fun publicAndAuthenticatedOperationsUseTheirDeclaredMethodsAndBodies() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val client = client(requests)
        try {
            val api = PluginApiService(client, GatewayConfig("https://gateway.test"))
            val id = "org.example.archive"
            val cases: List<Pair<String, suspend () -> JsonResult>> = listOf(
                "GET /ping" to { api.ping() },
                "GET /catalog/facets" to { api.facets() },
                "GET /$id" to { api.detail(id, "account") },
                "GET /$id/entitlement" to { api.entitlement(id, "account") },
                "GET /$id/versions/7/package" to { api.packageDescriptor(id, 7, PluginPackageQuery("linux", "1.2.3")) },
                "POST /$id/versions/7/download" to { api.download(id, 7, "linux", "1.2.3", "account") },
                "GET /$id/versions/7/rating" to { api.ratings(id, 7, PluginVersionRatingQuery(
                    minScore = 3, maxScore = 5, startTime = "2026-10-01T00:00:00Z", endTime = "2026-10-16T00:00:00Z",
                    orderBy = "time", sort = "desc")) },
                "POST /$id/versions/7/rating" to { api.rate(id, 7, CreateRatingRequest(5, "好用"), "account") },
            )
            for ((expected, call) in cases) {
                assertIs<ApiResult.Success<JsonElement>>(call())
                val request = requests.last()
                assertEquals(expected, "${request.method.value} ${request.url.encodedPath.removePrefix("/api/v1/plugins")}")
                if (!expected.endsWith("/ping")) assertEquals(marketplaceLocale(), request.headers[HttpHeaders.AcceptLanguage])
            }
            val download = requests.single { it.url.encodedPath.endsWith("/download") }
            assertEquals("Bearer account", download.headers[HttpHeaders.Authorization])
            assertEquals(mapOf("platform" to "linux", "hostVersion" to "1.2.3"),
                download.url.parameters.entries().associate { it.key to it.value.single() })
            val rating = requests.last()
            val body = defaultJson.parseToJsonElement((rating.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals(setOf("score", "comment"), body.keys)
            assertEquals("5", body.getValue("score").jsonPrimitive.content)
            assertEquals("好用", body.getValue("comment").jsonPrimitive.content)
            assertEquals("Bearer account", rating.headers[HttpHeaders.Authorization])
        } finally { client.close() }
    }

    @Test
    fun pluginIdSeparatesCatalogCacheAndAuthenticatedReadsBypassIt() = runTest {
        val keys = mutableListOf<ApiCacheKey>()
        val store = object : ApiResponseCacheStore {
            override suspend fun read(key: ApiCacheKey, namespace: String): JsonElement? = error("Unexpected cache fallback")
            override suspend fun write(key: ApiCacheKey, payload: JsonElement, policy: ApiCachePolicy) { keys += key }
            override suspend fun remove(key: ApiCacheKey, namespace: String) = Unit
        }
        val client = client(mutableListOf())
        try {
            val api = PluginApiService(client, GatewayConfig("https://gateway.test"), store)
            val policy = ApiCachePolicy(ttl = 5.minutes)
            api.list(PluginListQuery(pluginId = "org.example.a"), policy)
            api.list(PluginListQuery(pluginId = "org.example.b"), policy)
            assertEquals(2, keys.map { it.storageKey }.toSet().size)
            api.list(cachePolicy = policy, authToken = "account")
            api.versions("org.example.a", cachePolicy = policy, authToken = "account")
            assertEquals(2, keys.size)
        } finally { client.close() }
    }

    private fun client(requests: MutableList<HttpRequestData>): HttpClient = HttpClient(MockEngine { request ->
        requests += request
        respond("""{"code":0,"data":{},"msg":"ok"}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }) { install(ContentNegotiation) { json(defaultJson) } }
}
