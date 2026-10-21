package com.folderspan.pro.data.repository

import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.PluginPagingSource
import com.folderspan.pro.data.remote.api.*
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.domain.repository.PluginRepository
import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.PreferencesSettings
import java.util.prefs.Preferences
import java.util.UUID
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
    @Test fun pluginReportUsesAuthenticatedReportRoutesAndSelectedVersion() = runTest {
        val calls = mutableListOf<String>()
        var malformed = false
        val client = HttpClient(MockEngine { request ->
            assertEquals("Bearer report-token", request.headers[HttpHeaders.Authorization])
            calls += "${request.method.value} ${request.url.encodedPath}"
            val data = if (request.url.encodedPath.endsWith("/categories")) {
                """{"list":[{"key":"illegal","label":"违法内容"}]}"""
            } else {
                val body = defaultJson.parseToJsonElement((request.body as io.ktor.http.content.TextContent).text).jsonObject
                assertEquals("org.example.plugin", body.getValue("pluginId").jsonPrimitive.content)
                assertEquals(7L, body.getValue("versionId").jsonPrimitive.long)
                assertEquals("恶意行为", body.getValue("reason").jsonPrimitive.content)
                assertEquals("illegal", body.getValue("category").jsonPrimitive.content)
                assertFalse("fileId" in body)
                if (malformed) "true" else "\"report-uuid\""
            }
            respond("""{"code":0,"data":$data}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(defaultJson) } }
        try {
            val config = GatewayConfig("https://gateway.test")
            val repo = DefaultPluginRepository(PluginApiService(client, config), MarketplaceApiService(client, config), client, MapSettings()) { error("无安装") }
            assertEquals("illegal", assertIs<ApiResult.Success<List<ReportCategory>>>(repo.reportCategories("report-token")).data.single().key)
            val report = PluginReport("org.example.plugin", 7, "  恶意行为  ", "illegal", "说明", "mail")
            assertEquals("report-uuid", assertIs<ApiResult.Success<String>>(repo.reportPlugin(report, "report-token")).data)
            assertEquals(listOf("GET /api/v1/reports/categories", "POST /api/v1/reports/plugin"), calls)
            assertIs<ApiResult.Failure>(repo.reportPlugin(report.copy(versionId = 0), "report-token"))
            assertIs<ApiResult.Failure>(repo.reportPlugin(report.copy(reason = " "), "report-token"))
            assertEquals(2, calls.size)
            malformed = true
            assertIs<ApiResult.Failure>(repo.reportPlugin(report, "report-token"))
        } finally { client.close() }
    }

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
    @Test fun orderAndPaymentRequestsFollowSwaggerForAllChannels() = runTest {
        val pack = fixture().copy(pluginId = "my_org.plugin_name")
        var channel = "wechat"
        val requests = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            assertEquals("Bearer private-token", request.headers[HttpHeaders.Authorization])
            assertNull(request.headers["X-User-UUID"])
            val path = request.url.encodedPath
            requests += "${request.method.value} $path"
            val payload = when (path) {
                "/api/v1/orders/plugins/${pack.pluginId}/orders" -> {
                    val body = defaultJson.parseToJsonElement((request.body as io.ktor.http.content.TextContent).text).jsonObject
                    assertEquals(setOf("quoteId", "idempotencyKey"), body.keys)
                    assertEquals(pack.quoteId, body.getValue("quoteId").jsonPrimitive.content)
                    assertEquals("order-key", body.getValue("idempotencyKey").jsonPrimitive.content)
                    """{"orderNo":"order-1","status":"pending","amountMinor":1001,"currency":"CNY","quoteId":"${pack.quoteId}","expiresAt":9999999999}"""
                }
                "/api/v1/orders/orders/order-1" -> """{"orderNo":"order-1","status":"pending","amountMinor":1001,"currency":"CNY","userUuid":"account","bizType":"plugin","bizId":"${pack.pluginId}"}"""
                else -> {
                    assertTrue(path in listOf("/api/v1/payments/", "/api/v1/payments/payment-1"))
                    val scene = if (channel == "mock") "app" else "qr"
                    if (request.method == HttpMethod.Post) {
                        val body = defaultJson.parseToJsonElement((request.body as io.ktor.http.content.TextContent).text).jsonObject
                        assertEquals(setOf("orderNo", "channel", "scene", "idempotencyKey"), body.keys)
                        assertEquals("order-1", body.getValue("orderNo").jsonPrimitive.content)
                        assertEquals(channel, body.getValue("channel").jsonPrimitive.content)
                        assertEquals(scene, body.getValue("scene").jsonPrimitive.content)
                        assertEquals("payment-key", body.getValue("idempotencyKey").jsonPrimitive.content)
                    }
                    val action = if (channel == "mock") "simulation" else "qr_code"
                    val value = if (channel == "mock") "" else "pay://test"
                    """{"paymentNo":"payment-1","orderNo":"order-1","status":"processing","amountMinor":1001,"currency":"CNY","expiresAt":9999999999,"channel":"$channel","scene":"$scene","action":{"type":"$action","value":"$value"}}"""
                }
            }
            respond("""{"code":0,"data":$payload}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(defaultJson) } }
        try {
            val config = GatewayConfig("https://gateway.test")
            val repo = DefaultPluginRepository(PluginApiService(client, config), MarketplaceApiService(client, config), client, MapSettings()) { error("无安装") }
            assertEquals("order-1", assertIs<ApiResult.Success<MarketplaceOrder>>(repo.createOrder(pack, "order-key", "private-token")).data.orderNo)
            val order = assertIs<ApiResult.Success<MarketplaceOrder>>(repo.order("order-1", "private-token")).data
            assertEquals("account", order.userUuid)
            assertEquals("plugin", order.bizType)
            assertEquals(pack.pluginId, order.bizId)
            for (method in listOf("wechat", "alipay", "mock")) {
                channel = method
                val payment = assertIs<ApiResult.Success<MarketplacePayment>>(repo.createPayment("order-1", channel, "payment-key", "private-token")).data
                assertEquals(channel, payment.channel)
                assertEquals(if (channel == "mock") "app" else "qr", payment.scene)
                assertEquals(payment, assertIs<ApiResult.Success<MarketplacePayment>>(repo.payment("payment-1", "private-token")).data)
            }
            assertEquals(listOf("POST /api/v1/orders/plugins/${pack.pluginId}/orders", "GET /api/v1/orders/orders/order-1") +
                List(3) { listOf("POST /api/v1/payments/", "GET /api/v1/payments/payment-1") }.flatten(), requests)
        } finally { client.close() }
    }
    @Test fun purchaseRecordsFitRealDesktopPreferencesAndSurviveRepositoryRecreation() {
        val pack = fixture()
        val preferences = Preferences.userRoot().node("folderspan-marketplace-test-${UUID.randomUUID()}")
        val settings = PreferencesSettings(preferences)
        val client = HttpClient(MockEngine { error("无需网络") })
        try {
            val config = GatewayConfig("https://gateway.test")
            fun repository() = DefaultPluginRepository(PluginApiService(client, config), MarketplaceApiService(client, config), client, settings) { error("无安装") }
            val repo = repository()
            val attempt = repo.purchaseAttempt("account", pack.pluginId, pack.quoteId)
            assertTrue(settings.keys.all { it.length <= Preferences.MAX_KEY_LENGTH })
            val saved = attempt.copy(orderNo = "order-1", paymentNo = "payment-1", channel = "mock", scene = "app", amountMinor = pack.priceMinor, currency = "CNY")
            repo.savePurchaseAttempt(saved)
            assertEquals(saved, repository().purchaseAttempt("account", pack.pluginId, pack.quoteId))
            assertEquals(saved, repository().purchaseAttempt("account", pack.pluginId, "new-quote"))
            repo.clearPurchaseAttempt(saved)
            assertNotEquals(saved.orderKey, repository().purchaseAttempt("account", pack.pluginId, pack.quoteId).orderKey)
        } finally {
            client.close()
            preferences.removeNode()
            Preferences.userRoot().flush()
        }
    }
    @Test fun oldPurchaseRecordsKeepDefaultsAndRecoverAcrossQuoteChanges() {
        val pack = fixture()
        val settings = MapSettings()
        val client = HttpClient(MockEngine { error("无需网络") })
        try {
            val config = GatewayConfig("https://gateway.test")
            val repo = DefaultPluginRepository(PluginApiService(client, config), MarketplaceApiService(client, config), client, settings) { error("无安装") }
            val oldJson = """{"account":"account","pluginId":"${pack.pluginId}","quoteId":"${pack.quoteId}","orderKey":"old-key","paymentKey":"old-payment-key","orderNo":"order-1","paymentNo":"payment-1","expiresAt":9999999999}"""
            val key = "marketplace.purchase." + com.folderspan.pro.core.network.RequestSigner.sha256Hex("account/${pack.pluginId}/${pack.quoteId}".encodeToByteArray())
            settings.putString(key, oldJson)
            val old = repo.purchaseAttempt("account", pack.pluginId, "new-quote")
            assertEquals("old-key", old.orderKey)
            assertEquals("", old.channel)
            assertNull(old.amountMinor)
            repo.savePurchaseAttempt(old.copy(channel = "alipay", scene = "qr", amountMinor = 1001, currency = "CNY"))
            assertEquals("alipay", repo.purchaseAttempt("account", pack.pluginId, "new-quote").channel)
            assertFalse(key in settings.keys)
            assertTrue(settings.keys.all { it.length <= Preferences.MAX_KEY_LENGTH })
            repo.clearPurchaseAttempt(old)
            assertNotEquals(old.orderKey, repo.purchaseAttempt("account", pack.pluginId, pack.quoteId).orderKey)
            settings.clear()
            val withoutOrder = defaultJson.decodeFromString<MarketplacePurchaseAttempt>(oldJson).copy(orderNo = "", paymentNo = "", expiresAt = 0)
            settings.putString(key, defaultJson.encodeToString(withoutOrder))
            assertEquals(withoutOrder, repo.purchaseAttempt("account", pack.pluginId, pack.quoteId))
            assertFalse(key in settings.keys)
            assertNotEquals(old.orderKey, repo.purchaseAttempt("another-account", pack.pluginId, "new-quote").orderKey)
        } finally { client.close() }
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
