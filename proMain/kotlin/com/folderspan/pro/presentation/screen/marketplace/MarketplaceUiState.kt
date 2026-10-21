package com.folderspan.pro.presentation.screen.marketplace

import com.folderspan.pro.domain.model.*

data class MarketplaceUiState(
    val query: String = "",
    val authorId: String? = null,
    val authorName: String = "",
    val platform: String = "",
    val category: String = "",
    val tag: String = "",
    val minPriceMinor: Long? = null,
    val maxPriceMinor: Long? = null,
    val onlyFree: Boolean = false,
    val onlyPaid: Boolean = false,
    val facets: MarketplaceFacets = MarketplaceFacets(emptyList(), emptyList()),
    val facetsError: String? = null,
    val orderBy: String = "updatedAt",
    val sort: String = "desc",
    val selectedId: String? = null,
    val detail: MarketplaceDetail? = null,
    val versions: List<MarketplaceVersion> = emptyList(),
    val pack: MarketplacePackage? = null,
    val ratings: List<MarketplaceRating> = emptyList(),
    val ratingsTotal: Long = 0,
    val ratingPage: Int = 1,
    val logo: ByteArray? = null,
    val images: List<ByteArray> = emptyList(),
    val installed: Map<String, String> = emptyMap(),
    val signedIn: Boolean = false,
    val accountId: String? = null,
    val unlocked: Boolean = false,
    val loading: Boolean = false,
    val stage: AcquisitionStage = AcquisitionStage.Idle,
    val progress: Float = 0f,
    val error: String? = null,
    val notice: String? = null,
    val payment: MarketplacePayment? = null,
    val mockPaymentAvailable: Boolean = false,
    val report: MarketplaceReportState? = null,
)
data class MarketplaceReportState(
    val pluginId: String,
    val versionId: Long,
    val categories: List<ReportCategory> = emptyList(),
    val loading: Boolean = true,
    val categoriesLoaded: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null,
)
enum class AcquisitionStage { Idle, Ordering, AwaitingPayment, Fulfilling, Ready, Downloading, Installing, Installed }
sealed interface MarketplaceEvent {
    data class QueryChanged(val value: String) : MarketplaceEvent
    data class AuthorChanged(val id: String?, val name: String = "") : MarketplaceEvent
    data class PlatformChanged(val value: String) : MarketplaceEvent
    data class CategoryChanged(val value: String) : MarketplaceEvent
    data class TagChanged(val value: String) : MarketplaceEvent
    data class PriceRangeChanged(val min: Long?, val max: Long?) : MarketplaceEvent
    data object ReloadFacets : MarketplaceEvent
    data class PaidChanged(val value: Boolean) : MarketplaceEvent
    data class FreeChanged(val value: Boolean) : MarketplaceEvent
    data class SortChanged(val field: String, val direction: String) : MarketplaceEvent
    data class Open(val id: String) : MarketplaceEvent
    data class SelectVersion(val versionId: Long) : MarketplaceEvent
    data class Purchase(val channel: String) : MarketplaceEvent
    data class Rate(val score: Int, val comment: String) : MarketplaceEvent
    data object OpenReport : MarketplaceEvent
    data object CloseReport : MarketplaceEvent
    data object ReloadReportCategories : MarketplaceEvent
    data class SubmitReport(val reason: String, val category: String?, val description: String, val contact: String) : MarketplaceEvent
    data object MoreRatings : MarketplaceEvent
    data object RefreshDetail : MarketplaceEvent
    data object Restore : MarketplaceEvent
    data object Install : MarketplaceEvent
    data object Cancel : MarketplaceEvent
    data object Close : MarketplaceEvent
}
