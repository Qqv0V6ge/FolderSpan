package com.folderspan

import com.folderspan.plugin.*
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.cache.*
import com.folderspan.pro.data.remote.api.SettingApiService
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class PluginStorageTransportTest {
    private val id = "org.example.storage"
    private val account = AuthSession("token", userUuid = "A")
    private val noCache = object : ApiResponseCacheStore {
        override suspend fun read(key: ApiCacheKey, namespace: String): JsonElement? = error("Sync must not read cache")
        override suspend fun write(key: ApiCacheKey, payload: JsonElement, policy: ApiCachePolicy) = error("Sync must not write cache")
        override suspend fun remove(key: ApiCacheKey, namespace: String) = Unit
    }
    private fun client(engine: MockEngine) = HttpClient(engine) {
        install(ContentNegotiation) { json(Json { encodeDefaults = true }) }
    }

    @Test fun keySyncRequiresAnIndependentChoiceForTheCurrentAccount() {
        val choice = com.folderspan.pro.domain.model.ACCOUNT_TERMS_VERSION + ":A"
        assertNull(PluginKeySyncConsent.authorizedSession(account, null))
        assertNull(PluginKeySyncConsent.authorizedSession(account, "A"))
        assertNull(PluginKeySyncConsent.authorizedSession(account.copy(userUuid = "B"), choice))
        assertNull(PluginKeySyncConsent.authorizedSession(account.copy(managementOnly = true), choice))
        assertNull(PluginKeySyncConsent.authorizedSession(account.copy(consentWithdrawn = true), choice))
        assertSame(account, PluginKeySyncConsent.authorizedSession(account, choice))
    }

    @Test fun allPagesAndJsonValuesUsePluginTargetWithoutCache() = runTest {
        val kv = PluginStorageCoordinator(object : PluginBlobStore {
            override suspend fun get(path: String): ByteArray? = null
            override suspend fun put(path: String, bytes: ByteArray) = Unit
            override suspend fun delete(path: String) = Unit
            override suspend fun list(prefix: String) = emptyList<String>()
        }, backgroundScope, { _, error -> throw error }, { "A" })
        val ticket = assertNotNull(kv.ticket(id))
        val pages = mutableListOf<String>()
        val entry = PluginStorageWire.encode(id, " key🔑 ", PluginStorageRecord(1, value = JsonNull))
        val http = client(MockEngine { request ->
            assertEquals("Bearer token", request.headers[HttpHeaders.Authorization])
            if (request.method == HttpMethod.Get) {
                assertEquals("plugin", request.url.parameters["type"])
                assertEquals(id, request.url.parameters["targetId"])
                assertEquals("1", request.url.parameters["timestamp"])
                assertEquals("100", request.url.parameters["pageSize"])
                pages += requireNotNull(request.url.parameters["page"])
                val data = buildJsonObject {
                    put("total", 2); put("pageSize", 1)
                    putJsonArray("list") { add(buildJsonObject {
                        put("type", "plugin"); put("targetId", id)
                        put("key", if (pages.size == 1) entry.key else PluginStorageWire.key("second"))
                        put("value", entry.value)
                    }) }
                }
                respond(buildJsonObject { put("code", 0); put("data", data) }.toString(), headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                assertEquals(HttpMethod.Post, request.method)
                assertEquals("/api/v1/settings/entries/batch", request.url.encodedPath)
                val item = Json.parseToJsonElement((request.body as TextContent).text).jsonObject.getValue("items").jsonArray.single().jsonObject
                assertEquals(JsonPrimitive("plugin"), item["type"])
                assertEquals(JsonPrimitive(id), item["targetId"])
                assertEquals(entry.value, item["value"])
                respond(buildJsonObject { put("code", 0); putJsonObject("data") {
                    put("total", 1); put("list", JsonArray(listOf(item)))
                } }.toString(), headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        try {
            val transport = PluginStorageTransport(SettingApiService(http, GatewayConfig("https://gateway.test"), noCache)) { account }
            val result = assertIs<PluginStorageTransferResult.Success<List<PluginStorageRemoteEntry>>>(transport.read(id, ticket))
            assertEquals(listOf("1", "2"), pages)
            assertEquals(2, result.data.size)
            assertIs<PluginStorageTransferResult.Success<Unit>>(transport.upload(id, ticket, listOf(entry)))
        } finally { http.close() }
    }

    @Test fun onlyExplicitNotFoundMeansEmptyAndLaterPageFailureReturnsNoPartialList() = runTest {
        val kv = PluginStorageCoordinator(EmptyStore(), backgroundScope, { _, error -> throw error }, { "A" })
        val ticket = assertNotNull(kv.ticket(id))
        for ((code, key, expected) in listOf(Triple(40400, "common.not_found", null), Triple(40100, "common.unauthorized", PluginStorageSyncProblem.Authentication),
            Triple(42900, "setting.quota_exceeded", PluginStorageSyncProblem.Quota), Triple(40400, "other.not_found", PluginStorageSyncProblem.InvalidRemote))) {
            val http = client(MockEngine { respond("""{"code":$code,"messageKey":"$key","msg":"failed"}""", headers = headersOf(HttpHeaders.ContentType, "application/json")) })
            try {
                val result = PluginStorageTransport(SettingApiService(http, GatewayConfig("https://gateway.test"), noCache)) { account }.read(id, ticket)
                if (expected == null) assertTrue(assertIs<PluginStorageTransferResult.Success<List<PluginStorageRemoteEntry>>>(result).data.isEmpty())
                else assertEquals(expected, assertIs<PluginStorageTransferResult.Failure>(result).problem)
            } finally { http.close() }
        }
        var calls = 0
        val http = client(MockEngine {
            calls++
            if (calls == 1) respond("""{"code":0,"data":{"list":[{"type":"plugin","targetId":"$id","key":"one","value":null}],"pageSize":1,"total":2}}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
            else respond("""{"code":50300,"msg":"unavailable"}""", HttpStatusCode.ServiceUnavailable, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val transport = PluginStorageTransport(SettingApiService(http, GatewayConfig("https://gateway.test"), noCache)) { account }
            assertEquals(PluginStorageSyncProblem.Network, assertIs<PluginStorageTransferResult.Failure>(transport.read(id, ticket)).problem)
            assertEquals(2, calls)
            val disabled = PluginStorageTransport(SettingApiService(http, GatewayConfig("https://gateway.test"), noCache)) {
                PluginKeySyncConsent.authorizedSession(account, null)
            }
            assertIs<PluginStorageTransferResult.Failure>(disabled.read(id, ticket))
            assertIs<PluginStorageTransferResult.Failure>(disabled.upload(id, ticket,
                listOf(PluginStorageWire.encode(id, "key", PluginStorageRecord(1, value = JsonNull)))))
            assertEquals(2, calls)
            val switched = PluginStorageTransport(SettingApiService(http, GatewayConfig("https://gateway.test"), noCache)) { account.copy(userUuid = "B") }
            assertEquals(PluginStorageSyncProblem.Authentication, assertIs<PluginStorageTransferResult.Failure>(switched.upload(id, ticket,
                listOf(PluginStorageWire.encode(id, "key", PluginStorageRecord(1, value = JsonNull))))).problem)
            assertEquals(2, calls)
        } finally { http.close() }
    }

    private class EmptyStore : PluginBlobStore {
        override suspend fun get(path: String): ByteArray? = null
        override suspend fun put(path: String, bytes: ByteArray) = Unit
        override suspend fun delete(path: String) = Unit
        override suspend fun list(prefix: String) = emptyList<String>()
    }

    @Test fun malformedItemsDoNotHideValidKeysAndPartialUploadIsNotAcknowledged() = runTest {
        val kv = PluginStorageCoordinator(EmptyStore(), backgroundScope, { _, error -> throw error }, { "A" })
        val ticket = assertNotNull(kv.ticket(id))
        val entry = PluginStorageWire.encode(id, "good", PluginStorageRecord(1, value = JsonPrimitive(1)))
        val item = buildJsonObject { put("type", entry.type); put("targetId", entry.targetId); put("key", entry.key); put("value", entry.value) }
        val http = client(MockEngine { request ->
            val payload = if (request.method == HttpMethod.Get) buildJsonObject {
                put("total", 2); put("list", JsonArray(listOf(JsonPrimitive(42), item)))
            } else buildJsonObject { put("total", 1); put("list", JsonArray(emptyList())) }
            respond(buildJsonObject { put("code", 0); put("data", payload) }.toString(), headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val transport = PluginStorageTransport(SettingApiService(http, GatewayConfig("https://gateway.test"), noCache)) { account }
            val read = assertIs<PluginStorageTransferResult.Success<List<PluginStorageRemoteEntry>>>(transport.read(id, ticket))
            assertEquals(PluginStorageSyncProblem.InvalidRemote, kv.merge(id, ticket, read.data))
            assertEquals(JsonPrimitive(1), kv.get(id, "good"))
            assertEquals(PluginStorageSyncProblem.InvalidRemote,
                assertIs<PluginStorageTransferResult.Failure>(transport.upload(id, ticket, listOf(entry))).problem)
        } finally { http.close() }
    }
}
