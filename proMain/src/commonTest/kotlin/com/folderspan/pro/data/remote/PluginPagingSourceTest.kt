package com.folderspan.pro.data.remote

import androidx.paging.PagingSource
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.api.MarketplaceApiService
import com.folderspan.pro.data.remote.api.PluginApiService
import com.folderspan.pro.data.repository.DefaultPluginRepository
import com.folderspan.pro.domain.model.MarketplaceQuery
import com.folderspan.pro.domain.model.PluginCardUi
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PluginPagingSourceTest {
    @Test fun authorAndFiltersArePreservedOnEveryPageAndRetry() = runTest {
        val requests = mutableListOf<Pair<String?, String?>>()
        var fail = true
        val client = HttpClient(MockEngine { request ->
            requests += request.url.parameters["authorId"] to request.url.parameters["page"]
            assertEquals("files", request.url.parameters["category"])
            assertEquals("updatedAt", request.url.parameters["orderBy"])
            if (fail) { fail = false; respond("{}", io.ktor.http.HttpStatusCode.ServiceUnavailable) }
            else respond("""{"code":0,"data":{"list":[],"total":0}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(defaultJson) } }
        try {
            val config = GatewayConfig("https://gateway.test")
            val repo = DefaultPluginRepository(PluginApiService(client, config), MarketplaceApiService(client, config), client, MapSettings()) { error("不安装") }
            val source = PluginPagingSource(repo, MarketplaceQuery(authorId = "author-a", category = listOf("files"), orderBy = "updatedAt"))
            assertIs<PagingSource.LoadResult.Error<Int, PluginCardUi>>(source.load(PagingSource.LoadParams.Refresh(null, 20, false)))
            assertIs<PagingSource.LoadResult.Page<Int, PluginCardUi>>(source.load(PagingSource.LoadParams.Refresh(null, 20, false)))
            source.load(PagingSource.LoadParams.Append(2, 20, false))
            PluginPagingSource(repo, MarketplaceQuery(authorId = "author-b", category = listOf("files"), orderBy = "updatedAt"))
                .load(PagingSource.LoadParams.Refresh(null, 20, false))
            assertEquals<List<Pair<String?, String?>>>(listOf("author-a" to "1", "author-a" to "1", "author-a" to "2", "author-b" to "1"), requests)
        } finally { client.close() }
    }

    @Test
    fun publicationLogoIsPreservedAndNullLogoUsesThePlaceholder() = runTest {
        val logo = "/api/v1/plugins/publications/ba551281-f014-4806-a2c3-ada18c952069/media/37a59af4-bd89-46b0-85ed-c14333fb9b03"
        val page = assertIs<PagingSource.LoadResult.Page<Int, PluginCardUi>>(loadCatalog("null", logo = logo))
        assertEquals(logo, page.data.single().logo)
        val withoutLogo = assertIs<PagingSource.LoadResult.Page<Int, PluginCardUi>>(loadCatalog("null", logo = null))
        assertEquals("", withoutLogo.data.single().logo)
    }

    @Test
    fun publishedPluginWithNullCategoriesAndTagsLoadsThroughRepository() = runTest {
        val result = loadCatalog("null")
        val page = assertIs<PagingSource.LoadResult.Page<Int, PluginCardUi>>(result)
        val plugin = page.data.single()
        assertEquals("org.example.marketplace", plugin.pluginId)
        assertEquals("示例插件", plugin.title)
        assertEquals("", plugin.category)
        assertEquals(1000L, plugin.priceMinor)
        assertEquals("CNY", plugin.currency)
        assertEquals(false, plugin.isFree)
        assertNull(page.prevKey)
        assertNull(page.nextKey)
    }

    @Test
    fun emptyAndPopulatedCategoriesRemainDisplayable() = runTest {
        val empty = assertIs<PagingSource.LoadResult.Page<Int, PluginCardUi>>(loadCatalog("[]"))
        assertEquals("", empty.data.single().category)
        val categorized = assertIs<PagingSource.LoadResult.Page<Int, PluginCardUi>>(loadCatalog("""[
            {"categoryId":1,"name":"文件","slug":"files","isPrimary":true},
            {"categoryId":2,"name":"工具","slug":"tools","isPrimary":false}
        ]"""))
        assertEquals("文件 · 工具", categorized.data.single().category)
    }

    @Test
    fun malformedCategoriesAndNullRequiredFieldsRemainErrors() = runTest {
        assertIs<PagingSource.LoadResult.Error<Int, PluginCardUi>>(loadCatalog("{}"))
        for (field in listOf("pluginId", "priceMinor", "currency", "isFree")) {
            val failure = assertIs<PagingSource.LoadResult.Error<Int, PluginCardUi>>(loadCatalog("null", field))
            assertNotNull(failure.throwable.cause, field)
        }
    }

    private suspend fun loadCatalog(categories: String, invalidField: String? = null, logo: String? = ""): PagingSource.LoadResult<Int, PluginCardUi> {
        // Current Go response: an uncategorized publication contains null categories and tags.
        val response = """{
            "code":0,"msg":"OK","data":{"total":1,"page":1,"pageSize":20,"list":[{
                "pluginId":"org.example.marketplace","name":"示例插件","authorId":"author",
                "shortDescription":"文件工具","currency":"CNY","priceMinor":1000,"isFree":false,
                "logo":${JsonPrimitive(logo)},"securityChecked":false,"reviewStatus":"approved",
                "latestVersionNumber":"1.0.0","latestVersionName":"1.0.0","latestDownloadCount":0,
                "latestStableRating":0,"latestStableRatingCount":0,"categories":$categories,"tags":null
            }]}}
        """
        val client = HttpClient(MockEngine { request ->
            assertEquals("/api/v1/plugins/simple", request.url.encodedPath)
            assertEquals("1", request.url.parameters["page"])
            assertEquals("20", request.url.parameters["pageSize"])
            val payload = if (invalidField == null) response else response.replace(
                when (invalidField) {
                    "pluginId" -> "\"pluginId\":\"org.example.marketplace\""
                    "priceMinor" -> "\"priceMinor\":1000"
                    "currency" -> "\"currency\":\"CNY\""
                    else -> "\"isFree\":false"
                }, "\"$invalidField\":null",
            )
            respond(payload, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(defaultJson) } }
        try {
            val config = GatewayConfig("https://gateway.test")
            val repository = DefaultPluginRepository(PluginApiService(client, config), MarketplaceApiService(client, config),
                client, MapSettings()) { error("Catalog loading must not access the installed plugin repository") }
            return PluginPagingSource(repository, MarketplaceQuery()).load(PagingSource.LoadParams.Refresh(null, 20, false))
        } finally { client.close() }
    }
}
