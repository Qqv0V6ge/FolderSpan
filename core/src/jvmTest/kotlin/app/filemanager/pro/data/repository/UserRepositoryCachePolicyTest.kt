package app.filemanager.pro.data.repository

import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.network.GatewayConfig
import app.filemanager.pro.core.network.cache.ApiCacheKey
import app.filemanager.pro.core.network.cache.ApiCachePolicy
import app.filemanager.pro.core.network.cache.ApiResponseCacheStore
import app.filemanager.pro.data.remote.api.UserApiService
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.days

class UserRepositoryCachePolicyTest {
    @Test
    fun meCachesProfileForThirtyDays() = runTest {
        val cacheStore = RecordingCacheStore()
        val repository = DefaultUserRepository(
            UserApiService(
                client = clientResponding("""{"code":0,"data":{"name":"Alice"}}"""),
                config = GatewayConfig(baseUrl = "https://example.test"),
                cacheStore = cacheStore,
            ),
        )

        val result = repository.me("token-value")

        assertIs<ApiResult.Success<JsonElement>>(result)
        val policy = assertNotNull(cacheStore.lastPolicy)
        assertEquals(30.days, policy.ttl)
    }

    private class RecordingCacheStore : ApiResponseCacheStore {
        var lastPolicy: ApiCachePolicy? = null

        override suspend fun read(key: ApiCacheKey, namespace: String): JsonElement? = null

        override suspend fun write(
            key: ApiCacheKey,
            payload: JsonElement,
            policy: ApiCachePolicy,
        ) {
            lastPolicy = policy
        }

        override suspend fun remove(key: ApiCacheKey, namespace: String) = Unit
    }

    private fun clientResponding(body: String): HttpClient =
        HttpClient(
            MockEngine {
                respond(
                    content = body,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            },
        ) {
            install(ContentNegotiation) {
                json(app.filemanager.pro.core.network.defaultJson)
            }
        }
}
