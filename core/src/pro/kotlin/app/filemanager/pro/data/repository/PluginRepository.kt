package app.filemanager.pro.data.repository

import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.data.remote.api.PluginApiService
import app.filemanager.pro.data.remote.dto.PluginListQuery
import app.filemanager.pro.domain.model.MarketplaceQuery
import app.filemanager.pro.domain.repository.PluginRepository

class DefaultPluginRepository(
    private val pluginApiService: PluginApiService,
) : PluginRepository {
    override suspend fun list(query: MarketplaceQuery): JsonResult =
        pluginApiService.list(
            PluginListQuery(
                page = query.page,
                pageSize = query.pageSize,
                keyword = query.keyword,
                isFree = query.isFree,
                securityChecked = query.securityChecked,
                authorId = query.authorId,
                category = query.category,
                tag = query.tag,
                minPrice = query.minPrice,
                maxPrice = query.maxPrice,
                status = query.status,
                license = query.license,
                orderBy = query.orderBy,
                sort = query.sort,
            ),
        )
}
