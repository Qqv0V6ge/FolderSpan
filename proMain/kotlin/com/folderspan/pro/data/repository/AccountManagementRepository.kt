package com.folderspan.pro.data.repository

import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.RequestSigner
import com.folderspan.pro.data.remote.api.MarketplaceApiService
import com.folderspan.pro.data.remote.api.PluginApiService
import com.folderspan.pro.data.remote.api.PluginDeveloperApiService
import com.folderspan.pro.data.remote.dto.PluginDeveloperListQuery
import com.folderspan.pro.data.remote.dto.UnpublishPluginRequest
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.domain.repository.AccountManagementRepository
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*
import strings.AppStrings
import kotlin.uuid.Uuid

class DefaultAccountManagementRepository(
    private val developer: PluginDeveloperApiService,
    private val plugins: PluginApiService,
    private val marketplace: MarketplaceApiService,
    private val settings: Settings,
    private val origin: String = GatewayConfig().baseUrl.trimEnd('/'),
) : AccountManagementRepository {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun load(section: AccountManagementSection, page: Int, token: String): ApiResult<AccountManagementData> {
        if (page !in 1..100000 || SessionManager.currentToken() != token) return invalid()
        val generation = SessionManager.generation
        val uuid = SessionManager.currentSession()?.userUuid ?: return invalid()
        return try {
            val query = PluginDeveloperListQuery(page, 20)
            val result = when (section) {
                AccountManagementSection.Publications -> {
                    val payload = developer.submissions(token, query).pagePayload()
                    val publications = mutableListOf<AccountPublication>()
                    for (submission in payload.items) {
                        require(submission.string("authorId") == uuid)
                        val id = submission.string("pluginId").also(::requireMarketplacePluginId)
                        if (publications.any { it.pluginId == id }) continue
                        val name = submission.objectValue("snapshot").string("name")
                        val listing = plugins.detail(id, token)
                        val listingData = (listing as? ApiResult.Success)?.data?.apiDataOrSelf() as? JsonObject
                        if (listingData != null) require(listingData.string("pluginId") == id)
                        val snapshot = listingData?.get("publishedSnapshotId")?.takeIf { it != JsonNull }?.jsonPrimitive?.content
                        snapshot?.let { require(validAccountOperationId(it)) }
                        publications += AccountPublication(id, name, listingData?.string("latestVersionNumber") ?: submission.string("version"),
                            submission.string("reviewState"), snapshot, listingData?.string("status") == "published",
                            listingData != null || listing is ApiResult.Failure && listing.isEmptyPage())
                    }
                    AccountManagementData(publications = publications, total = payload.total)
                }
                AccountManagementSection.Earnings -> {
                    val summary = json.decodeFromJsonElement(AccountEarningsSummary.serializer(), developer.earningsSummary(token).value())
                    require(summary.currency == "CNY" && summary.pendingAccountingCount >= 0)
                    val payload = developer.earnings(token, query).pagePayload()
                    val entries = json.decodeFromJsonElement(ListSerializer(AccountEarning.serializer()), JsonArray(payload.items))
                    entries.forEach { require(it.currency == "CNY" && it.earningId.isNotBlank()); money(it.grossMinor); it.feeMinor?.let(::money); it.netMinor?.let(::money) }
                    listOf(summary.grossMinor, summary.feeMinor, summary.payableMinor, summary.settledMinor).forEach(::money)
                    AccountManagementData(earnings = entries, summary = summary, total = payload.total)
                }
                AccountManagementSection.Settlements -> {
                    val payload = developer.settlements(token, page, 20).pagePayload()
                    val entries = json.decodeFromJsonElement(ListSerializer(AccountSettlement.serializer()), JsonArray(payload.items))
                    entries.forEach { require(it.currency == "CNY" && it.settlementId.isNotBlank() && it.paidAt in 0..253402300799L); money(it.amountMinor) }
                    AccountManagementData(settlements = entries, total = payload.total)
                }
                AccountManagementSection.Orders -> {
                    val payload = marketplace.read("/api/v1/orders/orders?page=$page&pageSize=20", token).pagePayload()
                    val entries = json.decodeFromJsonElement(ListSerializer(AccountOrder.serializer()), JsonArray(payload.items))
                    entries.forEach { require(it.orderNo.isNotBlank() && it.currency == "CNY"); money(it.amountMinor) }
                    AccountManagementData(orders = entries, total = payload.total)
                }
            }
            if (SessionManager.generation != generation || SessionManager.currentSession()?.userUuid != uuid) invalid()
            else ApiResult.Success(result)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: RequestFailure) { failure.failure
        } catch (_: Exception) { invalid() }
    }

    override suspend fun unpublish(publication: AccountPublication, token: String): ApiResult<Unit> {
        if (SessionManager.currentToken() != token) return invalid()
        val uuid = SessionManager.currentSession()?.userUuid ?: return invalid()
        val generation = SessionManager.generation
        return try {
            requireMarketplacePluginId(publication.pluginId)
            require(publication.listed && publication.listingKnown && validAccountOperationId(publication.publishedSnapshotId.orEmpty()))
            val key = "account.unpublish." + RequestSigner.sha256Hex("$origin\u0000$uuid\u0000${publication.pluginId}\u0000${publication.publishedSnapshotId}".encodeToByteArray())
            val requestId = settings.getStringOrNull(key) ?: Uuid.random().toString().also { settings.putString(key, it) }
            require(validAccountOperationId(requestId))
            val result = developer.unpublish(publication.pluginId, UnpublishPluginRequest(requireNotNull(publication.publishedSnapshotId), "account-deletion", requestId), token)
            if (SessionManager.generation != generation || SessionManager.currentSession()?.userUuid != uuid) invalid()
            else when (result) {
                is ApiResult.Failure -> result
                is ApiResult.Success -> ApiResult.Success(Unit)
            }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { invalid() }
    }

    private fun ApiResult.Failure.isEmptyPage() = statusCode == 404 && apiCode == 40400 && messageKey == "common.not_found"
    private data class PagePayload(val items: List<JsonObject>, val total: Long)
    private fun JsonResult.pagePayload(): PagePayload {
        if (this is ApiResult.Failure && isEmptyPage()) return PagePayload(emptyList(), 0)
        val data = value() as? JsonObject ?: error("Invalid page")
        val list = data.getValue("list") as? JsonArray ?: error("Invalid list")
        val total = data.getValue("total").jsonPrimitive.long
        require(total in list.size.toLong()..9007199254740991L && list.size <= 20)
        return PagePayload(list.map { it.jsonObject }, total)
    }
    private fun JsonResult.value(): JsonElement = when (this) {
        is ApiResult.Success -> data.apiDataOrSelf()
        is ApiResult.Failure -> throw RequestFailure(this)
    }
    private class RequestFailure(val failure: ApiResult.Failure) : Exception()
    private fun invalid() = ApiResult.Failure(AppStrings.ui_operation_failed_please_try_again_later)
    private fun money(amount: Long) { require(amount in -9007199254740991L..9007199254740991L) }
    private fun JsonObject.string(key: String): String = (getValue(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("Invalid string")
    private fun JsonObject.objectValue(key: String): JsonObject = getValue(key) as? JsonObject ?: error("Invalid object")
}
