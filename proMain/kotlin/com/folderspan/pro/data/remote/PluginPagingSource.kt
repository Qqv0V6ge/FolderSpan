package com.folderspan.pro.data.remote

import strings.AppStrings

import com.folderspan.pro.data.mapper.arrayValue
import com.folderspan.pro.data.mapper.intValue
import com.folderspan.pro.data.mapper.numberString
import com.folderspan.pro.data.mapper.stringValue
import com.folderspan.pro.domain.model.MarketplaceQuery
import com.folderspan.pro.domain.model.PluginCardUi
import com.folderspan.pro.domain.repository.PluginRepository

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.apiDataOrSelf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.*

class PluginPagingSource(
    private val repository: PluginRepository,
    private val query: MarketplaceQuery,
) : PagingSource<Int, PluginCardUi>() {

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, PluginCardUi> {
        val page = params.key ?: 1
        return when (val result = repository.list(query.forPage(page, params.loadSize))) {
            is ApiResult.Success -> {
                val payload = try { result.data.toPluginPagePayload() } catch (_: Exception) {
                    return LoadResult.Error(IllegalStateException(AppStrings.ui_plugin_loading_failed))
                }
                val hasMore = page * params.loadSize < payload.total
                LoadResult.Page(
                    data = payload.items,
                    prevKey = if (page == 1) null else page - 1,
                    nextKey = if (hasMore) page + 1 else null,
                )
            }

            is ApiResult.Failure -> if (result.statusCode == 404) LoadResult.Page(emptyList(), if (page == 1) null else page - 1, null)
            else LoadResult.Error(IllegalStateException(result.message))
        }
    }

    override fun getRefreshKey(state: PagingState<Int, PluginCardUi>): Int? =
        state.anchorPosition?.let { anchorPosition ->
            state.closestPageToPosition(anchorPosition)?.let { page ->
                page.prevKey?.plus(1) ?: page.nextKey?.minus(1)
            }
        }
}

private data class PluginPagePayload(
    val items: List<PluginCardUi>,
    val total: Int,
)

private fun JsonElement.toPluginPagePayload(): PluginPagePayload {
    val data = apiDataOrSelf().jsonObject
    val records = requireNotNull(data["list"]).jsonArray
    val items = records.map { it.toPluginCardUi() }
    val total = requireNotNull(data["total"]).jsonPrimitive.int
    require(total >= items.size)
    return PluginPagePayload(items = items, total = total)
}

private fun JsonElement.toPluginCardUi(): PluginCardUi {
    val obj = jsonObject
    val id = requireNotNull(obj["pluginId"]).jsonPrimitive.content
    require(id.isNotBlank())
    val price = requireNotNull(obj["priceMinor"]).jsonPrimitive.long
    val currency = requireNotNull(obj["currency"]).jsonPrimitive.content
    require(price >= 0 && currency == "CNY")
    return PluginCardUi(
        title = obj.stringValue("name") ?: AppStrings.ui_unnamed_plugin,
        category = obj["categories"]?.jsonArray?.mapNotNull { it.jsonObject.stringValue("name") }?.joinToString(" · ").orEmpty(),
        summary = obj.stringValue("shortDescription").orEmpty(),
        rating = obj["latestStableRating"]?.jsonPrimitive?.content ?: "0",
        ratingCount = obj["latestStableRatingCount"]?.jsonPrimitive?.content ?: "0",
        downloads = obj["latestDownloadCount"]?.jsonPrimitive?.content ?: "0",
        version = obj.stringValue("latestVersionNumber").orEmpty(),
        pluginId = id,
        authorId = obj.stringValue("authorId").orEmpty(),
        status = obj.stringValue("reviewStatus").orEmpty(),
        priceMinor = price, currency = currency,
        isFree = requireNotNull(obj["isFree"]).jsonPrimitive.boolean,
    )
}
