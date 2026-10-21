package com.folderspan.pro.domain.repository

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.domain.model.*
import kotlinx.coroutines.flow.Flow

interface MarketplaceRepository : PluginRepository {
    fun purchaseAttempt(account: String, id: String, quote: String): MarketplacePurchaseAttempt
    fun savePurchaseAttempt(attempt: MarketplacePurchaseAttempt)
    fun clearPurchaseAttempt(attempt: MarketplacePurchaseAttempt)
    suspend fun facets(): ApiResult<MarketplaceFacets>
    val installedVersions: Flow<Map<String, String>>
    suspend fun detail(id: String, token: String?): ApiResult<MarketplaceDetail>
    suspend fun versions(id: String): ApiResult<MarketplaceVersions>
    suspend fun descriptor(id: String, versionId: Long): ApiResult<MarketplacePackage>
    suspend fun ratings(id: String, versionId: Long, page: Int): ApiResult<MarketplaceRatings>
    suspend fun rate(id: String, versionId: Long, score: Int, comment: String, token: String): ApiResult<Unit>
    suspend fun reportCategories(token: String): ApiResult<List<ReportCategory>>
    suspend fun reportPlugin(report: PluginReport, token: String): ApiResult<String>
    suspend fun entitlement(id: String, token: String): ApiResult<MarketplaceEntitlement>
    suspend fun createOrder(pack: MarketplacePackage, key: String, token: String): ApiResult<MarketplaceOrder>
    suspend fun order(number: String, token: String): ApiResult<MarketplaceOrder>
    suspend fun createPayment(order: String, channel: String, key: String, token: String): ApiResult<MarketplacePayment>
    suspend fun payment(number: String, token: String): ApiResult<MarketplacePayment>
    suspend fun install(pack: MarketplacePackage, token: String?, deferExecution: Boolean = false, onProgress: (Long, Long) -> Unit): ApiResult<Boolean>
    suspend fun media(path: String): ApiResult<ByteArray>
}
