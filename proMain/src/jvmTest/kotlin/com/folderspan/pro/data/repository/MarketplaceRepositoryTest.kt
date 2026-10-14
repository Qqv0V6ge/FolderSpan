package com.folderspan.pro.data.repository

import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.PluginPagingSource
import com.folderspan.pro.data.remote.api.*
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.domain.repository.PluginRepository
import com.russhwolf.settings.MapSettings
import androidx.paging.PagingSource
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlin.time.Clock

class MarketplaceRepositoryTest {
    private fun fixture(): MarketplacePackage {
        val raw = requireNotNull(javaClass.getResource("/marketplace_contract.json")).readText()
        val cases = defaultJson.parseToJsonElement(raw).jsonArray
        assertEquals(setOf("free-published", "paid-published", "pending", "rejected", "delisted"),
            cases.map { it.jsonObject.getValue("name").jsonPrimitive.content }.toSet())
        return defaultJson.decodeFromJsonElement(cases[1].jsonObject.getValue("descriptor"))
    }
    @Test fun priceRangeAndHostRecommendationPreserveExactBoundaries() {
        assertEquals(1001, marketplacePriceMinor("10.01"))
        assertEquals(10, marketplacePriceMinor("0.1"))
        assertEquals(100, marketplacePriceMinor("1."))
        for (value in listOf("-1", "1.001", "1e2", "NaN", "", "9007199254740992")) assertNull(marketplacePriceMinor(value))
        val version = MarketplaceVersion(2, "2.0.0", supportedPlatforms = listOf("linux"), minVersionRequired = "1.0.0", maxVersionRequired = "2.0.0")
        assertTrue(version.supports("linux", "1.0.0"))
        assertTrue(version.supports("linux", "2.0.0"))
        assertFalse(version.supports("android", "1.0.0"))
        assertFalse(version.supports("linux", "1.0.0-beta"))
        assertFalse(version.supports("linux", "2.0.1"))
    }
    @Test fun sharedQuoteUsesExactIntegerPriceAndIdentity() {
        val pack = fixture()
        assertEquals("¥10.01", marketplacePrice(pack.priceMinor, pack.currency))
        assertEquals("org.example.marketplace", pack.pluginId)
        assertFalse(pack.sameArtifact(pack.copy(version = "9.0.0")))
        assertFalse(pack.sameArtifact(pack.copy(publicKey = "other")))
        assertFalse(pack.sameArtifact(pack.copy(sha256 = "0".repeat(64))))
        assertFalse(pack.sameArtifact(pack.copy(permissions = emptyList())))
    }
    @Test fun approvedMediaUsesTheSameFiveMiBBoundAsPublishing() = runTest {
        val bytes = ByteArray(3 * 1024 * 1024) { 7 }
        val client = HttpClient(MockEngine { respond(bytes, HttpStatusCode.OK) })
        try {
            val api = MarketplaceApiService(client, GatewayConfig("https://gateway.test"))
            val response = api.media("/api/v1/plugins/publications/22222222-2222-4222-8222-222222222222/media/33333333-3333-4333-8333-333333333333")
            assertContentEquals(bytes, assertIs<ApiResult.Success<ByteArray>>(response).data)
            assertIs<ApiResult.Failure>(api.media("https://outside.test/image"))
        } finally { client.close() }
    }
    @Test fun downloadBoundsAndEarlyEofAreExplicit() = runTest {
        val progress = mutableListOf<Long>()
        assertContentEquals(byteArrayOf(1, 2), ByteReadChannel(byteArrayOf(1, 2)).readMarketplaceBytes(2) { read, _ -> progress += read })
        assertEquals(listOf(0L, 2L), progress)
        assertFails { ByteReadChannel(byteArrayOf(1, 2, 3)).readMarketplaceBytes(2) { _, _ -> } }
        assertEquals(1, ByteReadChannel(byteArrayOf(1)).readMarketplaceBytes(2) { _, _ -> }.size)
    }
    @Test fun retriesExpiredAuthorizationWithoutForwardingGatewayCredentials() = runTest {
        val pack = fixture().copy(size = 2)
        var authorizations = 0
        val gateway = HttpClient(MockEngine { request ->
            authorizations++
            assertEquals("Bearer private-token", request.headers[HttpHeaders.Authorization])
            assertContains(request.url.encodedPath, "/download")
            respond("""{"code":0,"data":${defaultJson.encodeToString(MarketplaceDownload(pack, "https://objects.test/file?signature=private", Clock.System.now().epochSeconds + 60))}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(defaultJson) } }
        var downloads = 0
        val objects = HttpClient(MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Authorization])
            assertNull(request.headers["X-Signature"])
            assertNull(request.headers["X-User-UUID"])
            downloads++
            if (downloads == 1) respond("", HttpStatusCode.Forbidden)
            else respond(byteArrayOf(1), HttpStatusCode.OK)
        })
        try {
            val repo = DefaultPluginRepository(PluginApiService(gateway, GatewayConfig("https://gateway.test")),
                MarketplaceApiService(gateway, GatewayConfig("https://gateway.test")), objects, MapSettings()) { error("损坏包不能进入安装器") }
            assertIs<ApiResult.Failure>(repo.install(pack, "private-token") { _, _ -> })
            assertEquals(2, authorizations)
            assertEquals(2, downloads)
            val first = repo.purchaseAttempt("account-a", pack.pluginId, pack.quoteId)
            assertEquals(first.orderKey, repo.purchaseAttempt("account-a", pack.pluginId, pack.quoteId).orderKey)
            assertNotEquals(first.orderKey, repo.purchaseAttempt("account-b", pack.pluginId, pack.quoteId).orderKey)
            assertNotEquals(first.orderKey, repo.purchaseAttempt("account-a", pack.pluginId, "new-quote").orderKey)
        } finally { gateway.close(); objects.close() }
    }
    @Test fun unavailableAndMalformedCatalogAreNotSilentlyEmpty() = runTest {
        var result: JsonResult = ApiResult.Failure("empty", statusCode = 404)
        val source = PluginPagingSource(object : PluginRepository {
            override suspend fun list(query: MarketplaceQuery) = result
        }, MarketplaceQuery())
        val params = PagingSource.LoadParams.Refresh<Int>(null, 20, false)
        assertTrue(assertIs<PagingSource.LoadResult.Page<Int, PluginCardUi>>(source.load(params)).data.isEmpty())
        result = ApiResult.Failure("offline", statusCode = 503)
        assertIs<PagingSource.LoadResult.Error<Int, PluginCardUi>>(source.load(params))
        result = ApiResult.Success(Json.parseToJsonElement("""{"code":0,"data":{"wrong":[]}}"""))
        assertIs<PagingSource.LoadResult.Error<Int, PluginCardUi>>(source.load(params))
    }
}
