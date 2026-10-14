package com.folderspan.pro.presentation.screen.marketplace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.*
import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.data.remote.PluginPagingSource
import com.folderspan.pro.domain.repository.MarketplaceRepository
import com.folderspan.pro.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import strings.AppStrings

class MarketplaceViewModel(private val repository: MarketplaceRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(MarketplaceUiState())
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    private var polling: Job? = null
    private var visible = true

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val plugins = state.map {
        MarketplaceQuery(platform = it.platform.takeIf(String::isNotBlank), keyword = it.query.takeIf(String::isNotBlank), category = it.category.takeIf(String::isNotBlank)?.split(","),
            tag = it.tag.takeIf(String::isNotBlank)?.split(","), isFree = when { it.onlyFree -> true; it.onlyPaid -> false; else -> null },
            minPriceMinor = it.minPriceMinor, maxPriceMinor = it.maxPriceMinor, orderBy = it.orderBy, sort = it.sort)
    }.distinctUntilChanged().debounce(250.milliseconds).flatMapLatest { query ->
        Pager(PagingConfig(pageSize = 20, initialLoadSize = 20, prefetchDistance = 5, enablePlaceholders = false)) {
            PluginPagingSource(repository, query)
        }.flow
    }.cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            repository.installedVersions.catch { mutableState.update { it.copy(error = AppStrings.marketplace_host_unavailable) } }
                .collect { versions -> mutableState.update { it.copy(installed = versions) } }
        }
        viewModelScope.launch {
            SessionManager.session.collect { session ->
                val id = state.value.selectedId
                operation?.cancel(); polling?.cancel()
                mutableState.update { it.copy(signedIn = session != null, accountId = session?.userUuid, unlocked = false, payment = null,
                    detail = null, pack = null, ratings = emptyList(), images = emptyList(), error = null, notice = null,
                    loading = false, stage = AcquisitionStage.Idle) }
                if (id != null) open(id)
            }
        }
    }
    fun onEvent(event: MarketplaceEvent) {
        when (event) {
            is MarketplaceEvent.QueryChanged -> mutableState.update { it.copy(query = event.value) }
            is MarketplaceEvent.PlatformChanged -> mutableState.update { it.copy(platform = event.value) }
            is MarketplaceEvent.CategoryChanged -> mutableState.update { it.copy(category = event.value) }
            is MarketplaceEvent.TagChanged -> mutableState.update { it.copy(tag = event.value) }
            MarketplaceEvent.ReloadFacets -> reloadFacets()
            is MarketplaceEvent.PriceRangeChanged -> {
                require(event.min == null || event.min >= 0)
                require(event.max == null || event.max >= 0)
                require(event.min == null || event.max == null || event.min <= event.max)
                mutableState.update { it.copy(minPriceMinor = event.min, maxPriceMinor = event.max) }
            }
            is MarketplaceEvent.PaidChanged -> mutableState.update { it.copy(onlyPaid = event.value, onlyFree = false) }
            is MarketplaceEvent.FreeChanged -> mutableState.update { it.copy(onlyFree = event.value, onlyPaid = false) }
            is MarketplaceEvent.SortChanged -> mutableState.update { it.copy(orderBy = event.field, sort = event.direction) }
            is MarketplaceEvent.Open -> open(event.id)
            is MarketplaceEvent.SelectVersion -> runOperation { loadVersion(event.versionId) }
            is MarketplaceEvent.Purchase -> purchase(event.channel)
            is MarketplaceEvent.Rate -> rate(event.score, event.comment)
            MarketplaceEvent.MoreRatings -> runOperation { loadRatings(state.value.ratingPage + 1) }
            MarketplaceEvent.RefreshDetail -> state.value.selectedId?.let(::open)
            MarketplaceEvent.Restore -> runOperation { restore(); startPolling() }
            MarketplaceEvent.Install -> install()
            MarketplaceEvent.Cancel -> {
                operation?.cancel(); polling?.cancel()
                mutableState.update { it.copy(stage = AcquisitionStage.Idle, loading = false, payment = null, notice = AppStrings.ui_canceled) }
            }
            MarketplaceEvent.Close -> {
                operation?.cancel(); polling?.cancel()
                mutableState.update { it.copy(selectedId = null, detail = null, pack = null, payment = null,
                    images = emptyList(), error = null, notice = null, stage = AcquisitionStage.Idle, loading = false) }
            }
        }
    }
    private var facetsJob: Job? = null
    private fun reloadFacets() {
        facetsJob?.cancel()
        facetsJob = viewModelScope.launch {
            when (val result = repository.facets()) {
                is ApiResult.Success -> mutableState.update { it.copy(facets = result.data, facetsError = null) }
                is ApiResult.Failure -> mutableState.update { it.copy(
                    facets = MarketplaceFacets(emptyList(), emptyList()),
                    facetsError = result.message.takeUnless { result.statusCode == 404 }) }
            }
        }
    }
    private class Failure(val failure: ApiResult.Failure) : Exception()
    private fun <T> ApiResult<T>.value(): T = when (this) {
        is ApiResult.Success -> data
        is ApiResult.Failure -> throw Failure(this)
    }
    private fun runOperation(block: suspend () -> Unit) {
        if (state.value.stage in listOf(AcquisitionStage.Downloading, AcquisitionStage.Installing, AcquisitionStage.Ordering)) return
        operation?.cancel()
        operation = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null, notice = null) }
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Failure) {
                mutableState.update { it.copy(error = failure.failure.message, stage = AcquisitionStage.Idle) }
                if (failure.failure.isUnauthorized()) SessionManager.clear()
            } catch (_: Exception) { mutableState.update { it.copy(error = AppStrings.ui_operation_failed_please_try_again_later, stage = AcquisitionStage.Idle) } }
            finally { mutableState.update { it.copy(loading = false) } }
        }
    }
    private fun open(id: String) {
        polling?.cancel()
        mutableState.update { it.copy(selectedId = id, detail = null, pack = null, versions = emptyList(),
            ratings = emptyList(), images = emptyList(), payment = null, unlocked = false, stage = AcquisitionStage.Idle) }
        runOperation {
            val detail = repository.detail(id, SessionManager.currentToken()).value()
            val versionResult = repository.versions(id)
            val versionData = if (versionResult is ApiResult.Failure && versionResult.statusCode == 404)
                MarketplaceVersions(emptyList(), 0) else versionResult.value()
            val versions = versionData.list
            require(detail.pluginId == id)
            mutableState.update { it.copy(detail = detail, versions = versions, unlocked = detail.unlocked) }
            (versions.firstOrNull { it.versionId == versionData.recommendedVersionId } ?: versions.firstOrNull())
                ?.let { loadVersion(it.versionId) }
            if (versions.isEmpty()) mutableState.update { it.copy(notice = AppStrings.marketplace_no_version) }
            val images = (listOf(detail.logo) + detail.introImages.orEmpty()).filter(String::isNotBlank).take(5)
                .mapNotNull { (repository.media(it) as? ApiResult.Success)?.data }
            mutableState.update { it.copy(images = images) }
        }
    }
    private suspend fun loadVersion(versionId: Long) {
        polling?.cancel()
        val id = requireNotNull(state.value.selectedId)
        mutableState.update { it.copy(pack = null, payment = null, ratings = emptyList(), stage = AcquisitionStage.Idle) }
        val pack = repository.descriptor(id, versionId).value()
        require(pack.pluginId == id && pack.versionId == versionId && pack.priceMinor >= 0 && pack.currency == "CNY")
        mutableState.update { it.copy(pack = pack) }
        loadRatings(1)
    }
    private suspend fun loadRatings(page: Int) {
        val pack = state.value.pack ?: return
        val result = repository.ratings(pack.pluginId, pack.versionId, page)
        if (result is ApiResult.Failure && result.statusCode == 404) {
            if (page == 1) mutableState.update { it.copy(ratings = emptyList(), ratingsTotal = 0, ratingPage = 1) }
            return
        }
        val ratings = result.value()
        mutableState.update { it.copy(ratings = if (page == 1) ratings.list else it.ratings + ratings.list,
            ratingsTotal = ratings.totalCount, ratingPage = page) }
    }
    private fun purchase(channel: String) = runOperation {
        require(channel == "wechat" || channel == "alipay")
        val pack = requireNotNull(state.value.pack)
        val session = requireNotNull(SessionManager.currentSession())
        val account = requireNotNull(session.userUuid)
        if (repository.entitlement(pack.pluginId, session.accessToken).value().unlocked) {
            mutableState.update { it.copy(unlocked = true, stage = AcquisitionStage.Ready) }; return@runOperation
        }
        mutableState.update { it.copy(stage = AcquisitionStage.Ordering) }
        var attempt = repository.purchaseAttempt(account, pack.pluginId, pack.quoteId)
        val order = repository.createOrder(pack, attempt.orderKey, session.accessToken).value()
        if (order.status == "unlocked") {
            mutableState.update { it.copy(unlocked = true, stage = AcquisitionStage.Ready) }; return@runOperation
        }
        attempt = attempt.copy(orderNo = order.orderNo, expiresAt = order.expiresAt)
        repository.savePurchaseAttempt(attempt)
        if (order.status == "paid") {
            mutableState.update { it.copy(stage = AcquisitionStage.Fulfilling) }; startPolling(); return@runOperation
        }
        require(order.quoteId == pack.quoteId && order.amountMinor == pack.priceMinor && order.currency == pack.currency)
        if (order.expiresAt <= Clock.System.now().epochSeconds || order.status !in listOf("pending", "paying")) {
            repository.clearPurchaseAttempt(attempt)
            mutableState.update { it.copy(stage = AcquisitionStage.Idle, notice = AppStrings.marketplace_payment_expired) }
            return@runOperation
        }
        val payment = repository.createPayment(order.orderNo, channel, attempt.paymentKey, session.accessToken).value()
        require(payment.orderNo == order.orderNo && payment.amountMinor == order.amountMinor && payment.currency == order.currency)
        require(payment.action.type == "qr_code" || payment.status == "succeeded")
        repository.savePurchaseAttempt(attempt.copy(paymentNo = payment.paymentNo))
        mutableState.update { it.copy(payment = payment, stage = if (payment.status == "succeeded") AcquisitionStage.Fulfilling else AcquisitionStage.AwaitingPayment) }
        startPolling()
    }
    private suspend fun restore() {
        val pack = state.value.pack ?: return
        val session = SessionManager.currentSession() ?: return
        if (repository.entitlement(pack.pluginId, session.accessToken).value().unlocked) {
            mutableState.update { it.copy(unlocked = true, payment = null, stage = AcquisitionStage.Ready) }; polling?.cancel(); return
        }
        val account = session.userUuid ?: return
        val attempt = repository.purchaseAttempt(account, pack.pluginId, pack.quoteId)
        if (attempt.orderNo.isBlank()) {
            mutableState.update { it.copy(notice = AppStrings.marketplace_no_purchase) }; return
        }
        val order = repository.order(attempt.orderNo, session.accessToken).value()
        if (order.status == "paid") {
            mutableState.update { it.copy(stage = AcquisitionStage.Fulfilling, payment = null) }; return
        }
        if (order.status !in listOf("pending", "paying") || attempt.expiresAt <= Clock.System.now().epochSeconds) {
            repository.clearPurchaseAttempt(attempt);polling?.cancel()
            mutableState.update { it.copy(stage = AcquisitionStage.Idle, payment = null, notice = AppStrings.marketplace_payment_expired) };return
        }
        if (attempt.paymentNo.isNotBlank()) {
            val payment = repository.payment(attempt.paymentNo, session.accessToken).value()
            if (payment.status in listOf("closed", "failed") || (payment.status != "succeeded" && payment.expiresAt <= Clock.System.now().epochSeconds)) {
                repository.clearPurchaseAttempt(attempt)
                polling?.cancel()
                mutableState.update { it.copy(payment = null, stage = AcquisitionStage.Idle, notice = AppStrings.marketplace_payment_expired) }
                return
            }
            mutableState.update { it.copy(payment = payment, stage = if (payment.status == "succeeded") AcquisitionStage.Fulfilling else AcquisitionStage.AwaitingPayment) }
        }
    }
    private fun startPolling() {
        polling?.cancel()
        if (!visible) return
        polling = viewModelScope.launch {
            try {
                while (isActive && state.value.stage in listOf(AcquisitionStage.AwaitingPayment, AcquisitionStage.Fulfilling)) {
                    delay(3000)
                    restore()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Failure) {
                mutableState.update { it.copy(error = failure.failure.message) }
                if (failure.failure.isUnauthorized()) SessionManager.clear()
            } catch (_: Exception) { mutableState.update { it.copy(error = AppStrings.ui_operation_failed_please_try_again_later) } }
        }
    }
    fun foreground(value: Boolean) {
        visible = value
        if (value) {
            if (state.value.selectedId != null && state.value.detail == null) open(state.value.selectedId!!)
            else startPolling()
        } else {
            polling?.cancel(); operation?.cancel()
            mutableState.update { it.copy(loading = false, stage = if (it.stage in listOf(AcquisitionStage.Ordering, AcquisitionStage.Downloading, AcquisitionStage.Installing)) AcquisitionStage.Idle else it.stage) }
        }
    }
    private fun install() = runOperation {
        val pack = requireNotNull(state.value.pack)
        mutableState.update { it.copy(stage = AcquisitionStage.Downloading, progress = 0f) }
        val installed = repository.install(pack, SessionManager.currentToken()) { received, total ->
            mutableState.update { it.copy(progress = received.toFloat() / total,
                stage = if (received == total) AcquisitionStage.Installing else AcquisitionStage.Downloading) }
        }.value()
        mutableState.update { it.copy(stage = if (installed) AcquisitionStage.Installed else AcquisitionStage.Idle,
            notice = if (installed) AppStrings.plugin_install_success else AppStrings.ui_canceled) }
    }
    private fun rate(score: Int, comment: String) = runOperation {
        val pack = requireNotNull(state.value.pack)
        val token = requireNotNull(SessionManager.currentToken())
        require(score in 1..5 && comment.count { !it.isLowSurrogate() } <= 512)
        repository.rate(pack.pluginId, pack.versionId, score, comment, token).value()
        mutableState.update { it.copy(notice = AppStrings.marketplace_review_pending) }
    }
}
