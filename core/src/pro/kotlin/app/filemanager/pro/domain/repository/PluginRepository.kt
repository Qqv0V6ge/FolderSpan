package app.filemanager.pro.domain.repository

import app.filemanager.pro.domain.model.MarketplaceQuery

import app.filemanager.pro.core.common.ApiResult
import kotlinx.serialization.json.JsonElement

interface PluginRepository {
    suspend fun list(query: MarketplaceQuery): ApiResult<JsonElement>
}
