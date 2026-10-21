package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.datastore.*
import com.folderspan.pro.core.network.*
import com.folderspan.pro.data.repository.DefaultAccountManagementRepository
import com.folderspan.pro.domain.model.*
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.serialization.json.*
import kotlin.test.*

class AccountManagementContractTest {
    @Test fun ownPagesUseSignedGatewayRequestsAndKeepUnknownAccountingAmounts() = runTest {
        session()
        val requests = mutableListOf<HttpRequestData>()
        val client = HttpClient(MockEngine { request ->
            requests += request
            val data = when (request.url.encodedPath) {
                "/api/v1/plugins/developer/submissions" -> """{"list":[{"pluginId":"org.example.archive","authorId":"$USER","version":"1.0.0","reviewState":"approved","snapshot":{"name":"Archive"}}],"total":1}"""
                "/api/v1/plugins/org.example.archive" -> """{"pluginId":"org.example.archive","status":"published","latestVersionNumber":"1.0.0","publishedSnapshotId":"$SNAPSHOT"}"""
                "/api/v1/plugins/developer/earnings/summary" -> """{"currency":"CNY","grossMinor":1234,"feeMinor":0,"pendingAccountingCount":1,"payableMinor":0,"settledMinor":0,"settlementCycle":"unconfigured"}"""
                "/api/v1/plugins/developer/earnings" -> """{"list":[{"earningId":"earning-1","sourceOrderId":"order-1","kind":"sale","originalEarningId":"","grossMinor":1234,"feeMinor":null,"netMinor":null,"state":"pending_accounting","reason":"","settlementId":"","currency":"CNY","createdAt":"2026-10-20"}],"total":1}"""
                "/api/v1/plugins/developer/settlements" -> """{"list":[{"settlementId":"settlement-1","amountMinor":1111,"currency":"CNY","paidAt":1792454400,"externalReference":"receipt","earningIds":["earning-1"],"reason":"manual","createdAt":"2026-10-20"}],"total":1}"""
                "/api/v1/orders/orders" -> """{"list":[{"orderNo":"order-1","title":"Archive","amountMinor":1234,"currency":"CNY","status":"paid","createdAt":"2026-10-20","updatedAt":"2026-10-20"}],"total":1}"""
                else -> error("Unexpected route")
            }
            respond("""{"code":0,"data":$data}""", headers = headers())
        }) { installCommonConfig(useProxy = false) }
        try {
            val repository = repository(client)
            val publications = assertIs<ApiResult.Success<AccountManagementData>>(repository.load(AccountManagementSection.Publications, 1, "account")).data.publications
            assertTrue(publications.single().listed)
            assertEquals(SNAPSHOT, publications.single().publishedSnapshotId)
            val earnings = assertIs<ApiResult.Success<AccountManagementData>>(repository.load(AccountManagementSection.Earnings, 1, "account")).data
            assertNull(earnings.earnings.single().feeMinor)
            assertNull(earnings.earnings.single().netMinor)
            assertEquals(1L, earnings.summary?.pendingAccountingCount)
            assertIs<ApiResult.Success<*>>(repository.load(AccountManagementSection.Settlements, 2, "account"))
            assertIs<ApiResult.Success<*>>(repository.load(AccountManagementSection.Orders, 3, "account"))
            assertEquals("3", requests.last().url.parameters["page"])
            assertEquals("20", requests.last().url.parameters["pageSize"])
            requests.forEach {
                assertEquals("Bearer account", it.headers[HttpHeaders.Authorization])
                assertNotNull(it.headers["X-Signature"])
                assertNotNull(it.headers["X-Device-Key"])
                assertNull(it.headers["X-User-UUID"])
            }
        } finally { client.close(); SessionManager.clear() }
    }

    @Test fun unpublishingRequiresCurrentSnapshotAndRetriesWithThePersistedIdentity() = runTest {
        session()
        val bodies = mutableListOf<JsonObject>()
        val client = HttpClient(MockEngine { request ->
            assertEquals("/api/v1/plugins/developer/plugins/org.example.archive/unpublish", request.url.encodedPath)
            bodies += Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            if (bodies.size == 1) throw kotlinx.io.IOException("response lost")
            respond("""{"code":0,"data":{}}""", headers = headers())
        }) { installCommonConfig(useProxy = false) }
        val settings = MapSettings()
        val publication = AccountPublication("org.example.archive", "Archive", "1.0.0", "approved", SNAPSHOT, true, true)
        try {
            assertIs<ApiResult.Failure>(repository(client, settings).unpublish(publication.copy(listingKnown = false), "account"))
            assertTrue(bodies.isEmpty())
            assertIs<ApiResult.Failure>(repository(client, settings).unpublish(publication, "account"))
            assertIs<ApiResult.Success<*>>(repository(client, settings).unpublish(publication, "account"))
            assertEquals(bodies[0], bodies[1])
            assertEquals(setOf("publishedSnapshotId", "reason", "requestId"), bodies[0].keys)
            assertEquals(SNAPSHOT, bodies[0].getValue("publishedSnapshotId").jsonPrimitive.content)
            assertTrue(validAccountOperationId(bodies[0].getValue("requestId").jsonPrimitive.content))
            SessionManager.update(AuthSession("new", userUuid = "other", userEmail = "same@example.test"))
            assertIs<ApiResult.Failure>(repository(client, settings).unpublish(publication, "account"))
            assertEquals(2, bodies.size)
        } finally { client.close(); SessionManager.clear() }
    }

    @Test fun onlyTheExplicitEmptyListContractBecomesEmpty() = runTest {
        session()
        var key = "common.not_found"
        val client = HttpClient(MockEngine {
            respond("""{"code":40400,"messageKey":"$key","msg":"missing"}""", HttpStatusCode.NotFound, headers())
        }) { installCommonConfig(useProxy = false) }
        try {
            assertEquals(0L, assertIs<ApiResult.Success<AccountManagementData>>(repository(client).load(AccountManagementSection.Orders, 1, "account")).data.total)
            key = "user.account_deletion.unconfirmed"
            assertIs<ApiResult.Failure>(repository(client).load(AccountManagementSection.Orders, 1, "account"))
        } finally { client.close(); SessionManager.clear() }
    }

    @Test fun minorUnitsAreFormattedExactlyWithoutFloatingPointOrMissingAsZero() {
        assertEquals("unknown", formatAccountAmount(null, "CNY", "unknown"))
        assertEquals("CNY -0.01", formatAccountAmount(-1, "CNY", "unknown"))
        assertEquals("CNY 90071992547409.91", formatAccountAmount(9007199254740991, "CNY", "unknown"))
    }

    @Test fun aSnapshotConflictIsReportedAndNeverRetriedAsAnotherOperation() = runTest {
        session()
        val bodies = mutableListOf<JsonObject>()
        val client = HttpClient(MockEngine { request ->
            bodies += Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            respond("""{"code":40900,"messageKey":"plugin.publication_conflict","msg":"changed"}""", HttpStatusCode.Conflict, headers())
        }) { installCommonConfig(useProxy = false) }
        try {
            val publication = AccountPublication("org.example.archive", "Archive", "1.0.0", "approved", SNAPSHOT, true, true)
            val repository = repository(client)
            assertIs<ApiResult.Failure>(repository.unpublish(publication, "account")).also { assertEquals(409, it.statusCode) }
            assertEquals(1, bodies.size)
            assertIs<ApiResult.Failure>(repository.unpublish(publication.copy(listed = false), "account"))
            assertEquals(1, bodies.size)
        } finally { client.close(); SessionManager.clear() }
    }

    @Test fun anInFlightHistoryResponseCannotPopulateTheNextAccount() = runTest {
        session()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val client = HttpClient(MockEngine {
            started.complete(Unit); release.await()
            respond("""{"code":0,"data":{"list":[],"total":0}}""", headers = headers())
        }) { installCommonConfig(useProxy = false) }
        try {
            val repository = repository(client)
            val loading = async { repository.load(AccountManagementSection.Orders, 1, "account") }
            started.await()
            SessionManager.update(AuthSession("new", userUuid = "other", userEmail = "same@example.test"))
            release.complete(Unit)
            assertIs<ApiResult.Failure>(loading.await())
        } finally { client.close(); SessionManager.clear() }
    }

    private fun repository(client: HttpClient, settings: MapSettings = MapSettings()) = DefaultAccountManagementRepository(
        PluginDeveloperApiService(client, GatewayConfig("https://gateway.test")), PluginApiService(client, GatewayConfig("https://gateway.test")),
        MarketplaceApiService(client, GatewayConfig("https://gateway.test")), settings, "https://gateway.test")
    private fun session() {
        SessionManager.initialize(InMemoryAuthSessionStore())
        SessionManager.update(AuthSession("account", userUuid = USER, userEmail = "same@example.test"))
    }
    private fun headers() = headersOf(HttpHeaders.ContentType, "application/json")
    companion object {
        private const val USER = "11111111-1111-4111-8111-111111111111"
        private const val SNAPSHOT = "22222222-2222-4222-8222-222222222222"
    }
}
