package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.network.*
import com.folderspan.pro.core.network.cache.*
import com.folderspan.pro.data.remote.dto.SettingListQuery
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes

class SettingPaginationTest {
    @Test fun pageParametersAreSignedAndPartOfTheCacheKeyWhileDefaultsStayOmitted() = runTest {
        val keys = mutableSetOf<ApiCacheKey>()
        val cache = object : ApiResponseCacheStore {
            override suspend fun read(key: ApiCacheKey, namespace: String): JsonElement? = null
            override suspend fun write(key: ApiCacheKey, payload: JsonElement, policy: ApiCachePolicy) { keys += key }
            override suspend fun remove(key: ApiCacheKey, namespace: String) = Unit
        }
        var calls = 0
        val http = HttpClient(MockEngine { request ->
            calls++
            val query = request.url.parameters.entries().flatMap { (key, values) -> values.map { key to it } }
            assertEquals(RequestSigner.sign("GET", "/api/v1/settings/entries", query, byteArrayOf(), "1000", "nonce", "token").signature,
                request.headers["X-Signature"])
            if (calls == 3) { assertNull(request.url.parameters["page"]); assertNull(request.url.parameters["pageSize"]) }
            else { assertEquals("$calls", request.url.parameters["page"]); assertEquals("100", request.url.parameters["pageSize"]) }
            respond("""{"code":0,"data":{"list":[],"total":0}}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { installCommonConfig(RequestSigningConfig(timestampProvider = { "1000" }, nonceProvider = { "nonce" }), useProxy = false) }
        try {
            val api = SettingApiService(http, GatewayConfig("https://gateway.test"), cache)
            for (page in 1..2) assertIs<ApiResult.Success<*>>(api.listSettings(SettingListQuery("plugin", "org.example.test", 1, page, 100), "token", ApiCachePolicy(1.minutes)))
            assertEquals(2, keys.size)
            assertIs<ApiResult.Success<*>>(api.listSettings(SettingListQuery("device", "device-id", 100), "token"))
        } finally { http.close() }
    }
}
