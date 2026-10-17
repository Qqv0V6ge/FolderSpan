package com.folderspan.pro.data.remote

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.api.MarketplaceApiService
import com.folderspan.pro.data.remote.api.PluginApiService
import com.folderspan.pro.data.repository.DefaultPluginRepository
import com.folderspan.pro.domain.model.MarketplaceFacets
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MarketplaceFacetsParsingTest {
    @Test
    fun nullFacetListsDoNotHideTheAvailableCategoriesOrTags() = runTest {
        val item = """[{"slug":"files","name":"文件"}]"""
        for ((categories, tags) in listOf(item to "null", "null" to item, "null" to "null")) {
            val result = assertIs<ApiResult.Success<MarketplaceFacets>>(facets(categories, tags)).data
            assertEquals(if (categories == "null") emptyList() else listOf("files"), result.categories.map { it.slug })
            assertEquals(if (tags == "null") emptyList() else listOf("files"), result.tags.map { it.slug })
        }
    }

    @Test
    fun invalidFacetTypesStillReportFailure() = runTest {
        assertIs<ApiResult.Failure>(facets("{}", "null"))
        assertIs<ApiResult.Failure>(facets("null", "false"))
    }

    private suspend fun facets(categories: String, tags: String): ApiResult<MarketplaceFacets> {
        val client = HttpClient(MockEngine { request ->
            assertTrue(request.url.encodedPath.endsWith("/catalog/facets"))
            respond("""{"code":0,"msg":"OK","data":{"categories":$categories,"tags":$tags}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(defaultJson) } }
        try {
            val config = GatewayConfig("https://gateway.test")
            return DefaultPluginRepository(PluginApiService(client, config), MarketplaceApiService(client, config),
                client, MapSettings()) { error("Reading facets must not access the installed plugin repository") }.facets()
        } finally { client.close() }
    }
}
