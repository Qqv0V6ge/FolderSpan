package com.folderspan.pro.presentation.screen.marketplace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.*
import com.folderspan.AppBuildConfig
import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.data.remote.PluginPagingSource
import com.folderspan.pro.domain.repository.MarketplaceRepository
import com.folderspan.pro.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import strings.AppStrings

class MarketplaceViewModel internal constructor(
    private val repository: MarketplaceRepository,
    buildType: String = AppBuildConfig.BUILD_TYPE,
) : ViewModel() {
    private val mutableState = MutableStateFlow(MarketplaceUiState(mockPaymentAvailable = buildType == "debug"))
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    private var polling: Job? = null
    private var reportJob: Job? = null
    private var visible = true

    @OptIn(ExperimentalCoroutinesApi::class)
    val plugins = state.map {
        MarketplaceQuery(authorId = it.authorId, platform = it.platform.takeIf(String::isNotBlank), keyword = it.query.takeIf(String::isNotBlank), category = it.category.takeIf(String::isNotBlank)?.split(","),
            tag = it.tag.takeIf(String::isNotBlank)?.split(","), isFree = when { it.onlyFree -> true; it.onlyPaid -> false; else -> null },
            minPriceMinor = it.minPriceMinor, maxPriceMinor = it.maxPriceMinor, orderBy = it.orderBy, sort = it.sort)
    }.distinctUntilChanged().flatMapLatest { query ->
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
                closeReport(); operation?.cancel(); polling?.cancel()
                mutableState.update { it.copy(signedIn = session != null, accountId = session?.userUuid, unlocked = false, payment = null,
                    detail = null, pack = null, ratings = emptyList(), logo = null, images = emptyList(), error = null, notice = null,
                    loading = false, stage = AcquisitionStage.Idle) }
                if (id != null && visible) open(id)
            }
        }
    }
    fun onEvent(event: MarketplaceEvent) {
        when (event) {
            is MarketplaceEvent.AuthorChanged -> {
                closeReport(); operation?.cancel(); polling?.cancel()
                mutableState.update { it.copy(authorId = event.id?.takeIf(String::isNotBlank), authorName = event.name,
                    selectedId = null, detail = null, pack = null, payment = null, logo = null, images = emptyList(),
                    error = null, notice = null, stage = AcquisitionStage.Idle, loading = false) }
            }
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
            MarketplaceEvent.OpenReport -> openReport()
            MarketplaceEvent.CloseReport -> if (state.value.report?.submitting != true) closeReport()
            MarketplaceEvent.ReloadReportCategories -> loadReportCategories()
            is MarketplaceEvent.SubmitReport -> submitReport(event)
            MarketplaceEvent.MoreRatings -> runOperation { loadRatings(state.value.ratingPage + 1) }
            MarketplaceEvent.RefreshDetail -> state.value.selectedId?.let(::open)
            MarketplaceEvent.Restore -> runOperation { polling?.cancel(); restore(); startPolling() }
            MarketplaceEvent.Install -> install()
            MarketplaceEvent.Cancel -> {
                closeReport(); operation?.cancel(); polling?.cancel()
                mutableState.update { it.copy(stage = AcquisitionStage.Idle, loading = false, payment = null,
                    notice = if (it.stage in listOf(AcquisitionStage.Ordering, AcquisitionStage.AwaitingPayment, AcquisitionStage.Fulfilling))
                        AppStrings.marketplace_waiting_stopped else AppStrings.ui_canceled) }
            }
            MarketplaceEvent.Close -> {
                closeReport(); operation?.cancel(); polling?.cancel()
                mutableState.update { it.copy(selectedId = null, detail = null, pack = null, payment = null,
                    logo = null, images = emptyList(), error = null, notice = null, stage = AcquisitionStage.Idle, loading = false) }
            }
        }
    }
    private var facetsJob: Job? = null
    private fun reloadFacets() {
        facetsJob?.cancel()
        facetsJob = viewModelScope.launch {
            mutableState.update { it.copy(facetsError = null) }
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
        if (operation?.isActive == true) return
        operation?.cancel()
        operation = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null, notice = null) }
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Failure) {
                mutableState.update { it.copy(error = failure.failure.message, payment = null, stage = AcquisitionStage.Idle) }
                if (failure.failure.isUnauthorized()) SessionManager.clear()
            } catch (_: Exception) { mutableState.update { it.copy(error = AppStrings.ui_operation_failed_please_try_again_later, payment = null, stage = AcquisitionStage.Idle) } }
            finally { mutableState.update { it.copy(loading = false) } }
        }
    }
    private fun open(id: String) {
        closeReport(); operation?.cancel(); polling?.cancel()
        mutableState.update { it.copy(selectedId = id, detail = null, pack = null, versions = emptyList(),
            ratings = emptyList(), logo = null, images = emptyList(), payment = null, unlocked = false, stage = AcquisitionStage.Idle) }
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
            val logo = detail.logo.takeIf(String::isNotBlank)?.let { (repository.media(it) as? ApiResult.Success)?.data }
            val images = detail.introImages.orEmpty().filter(String::isNotBlank).take(if (detail.logo.isBlank()) 5 else 4)
                .mapNotNull { (repository.media(it) as? ApiResult.Success)?.data }
            mutableState.update { it.copy(logo = logo, images = images) }
        }
    }
    private suspend fun loadVersion(versionId: Long) {
        closeReport()
        polling?.cancel()
        val id = requireNotNull(state.value.selectedId)
        mutableState.update { it.copy(pack = null, payment = null, ratings = emptyList(), stage = AcquisitionStage.Idle) }
        val pack = repository.descriptor(id, versionId).value()
        require(pack.pluginId == id && pack.versionId == versionId && pack.priceMinor >= 0 && pack.currency == "CNY")
        mutableState.update { it.copy(pack = pack) }
        loadRatings(1)
        restore()
        startPolling()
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
        require(channel in listOf("wechat", "alipay") || (channel == "mock" && state.value.mockPaymentAvailable))
        polling?.cancel()
        continuePurchase(channel)
        startPolling()
    }
    private suspend fun restore() = continuePurchase(null)

    @OptIn(ExperimentalUuidApi::class)
    private suspend fun continuePurchase(requestedChannel: String?) {
        val pack = state.value.pack ?: return
        val session = SessionManager.currentSession() ?: return
        val account = session.userUuid ?: return
        if (repository.entitlement(pack.pluginId, session.accessToken).value().unlocked) {
            mutableState.update { it.copy(unlocked = true, payment = null, stage = AcquisitionStage.Ready) }
            return
        }
        var attempt = repository.purchaseAttempt(account, pack.pluginId, pack.quoteId)
        require(attempt.account == account && attempt.pluginId == pack.pluginId)
        val creatingOrder = attempt.orderNo.isBlank()
        if (creatingOrder && requestedChannel == null && attempt.channel.isBlank()) return
        if (creatingOrder || requestedChannel != null) mutableState.update { it.copy(stage = AcquisitionStage.Ordering, payment = null) }
        if (creatingOrder) {
            require(attempt.quoteId == pack.quoteId || attempt.amountMinor != null)
            val channel = attempt.channel.ifBlank { requireNotNull(requestedChannel) }
            attempt = attempt.copy(
                amountMinor = attempt.amountMinor ?: pack.priceMinor,
                currency = attempt.currency.ifBlank { pack.currency },
                channel = channel,
                scene = attempt.scene.ifBlank { if (channel == "mock") "app" else "qr" },
            )
            require(attempt.channel != "mock" || state.value.mockPaymentAvailable)
            repository.savePurchaseAttempt(attempt)
        }
        val order = if (creatingOrder) repository.createOrder(pack.copy(quoteId = attempt.quoteId), attempt.orderKey, session.accessToken).value()
            else repository.order(attempt.orderNo, session.accessToken).value()
        if (creatingOrder && order.status == "unlocked") {
            require(repository.entitlement(pack.pluginId, session.accessToken).value().unlocked)
            mutableState.update { it.copy(unlocked = true, stage = AcquisitionStage.Ready) }
            return
        }
        require(order.orderNo.isNotBlank() && (creatingOrder || order.orderNo == attempt.orderNo))
        require(order.amountMinor > 0 && order.currency == "CNY")
        require(attempt.amountMinor == null || order.amountMinor == attempt.amountMinor)
        require(attempt.currency.isBlank() || order.currency == attempt.currency)
        if (creatingOrder) require(order.quoteId == attempt.quoteId && order.expiresAt > 0)
        else require(order.userUuid == account && order.bizType == "plugin" && order.bizId == pack.pluginId)
        attempt = attempt.copy(orderNo = order.orderNo, expiresAt = if (creatingOrder) order.expiresAt else attempt.expiresAt,
            amountMinor = order.amountMinor, currency = order.currency)
        repository.savePurchaseAttempt(attempt)
        val previousPayment = attempt.paymentNo.takeIf(String::isNotBlank)?.let {
            repository.payment(it, session.accessToken).value().also { payment -> validatePayment(payment, attempt) }
        }
        if (order.status == "paid") {
            mutableState.update { it.copy(stage = AcquisitionStage.Fulfilling, payment = previousPayment) }
            return
        }
        if (previousPayment != null) {
            val payment = previousPayment
            if (payment.status == "succeeded") { showPayment(payment); return }
            if (order.status in listOf("pending", "paying") && attempt.expiresAt > Clock.System.now().epochSeconds &&
                payment.status in listOf("pending", "processing") && payment.expiresAt > Clock.System.now().epochSeconds) {
                repository.savePurchaseAttempt(attempt.copy(channel = payment.channel, scene = payment.scene))
                showPayment(payment)
                return
            }
            attempt = attempt.copy(paymentKey = Uuid.random().toString(), paymentNo = "", channel = "", scene = "")
            repository.savePurchaseAttempt(attempt)
        }
        if (order.status !in listOf("pending", "paying") || attempt.expiresAt <= Clock.System.now().epochSeconds) {
            repository.clearPurchaseAttempt(attempt)
            mutableState.update { it.copy(stage = AcquisitionStage.Idle, payment = null, notice = AppStrings.marketplace_payment_expired) }
            return
        }
        if (attempt.channel.isBlank()) {
            if (requestedChannel == null) {
                mutableState.update { it.copy(stage = AcquisitionStage.Idle, payment = null, notice = AppStrings.marketplace_payment_retry) }
                return
            }
            attempt = attempt.copy(channel = requestedChannel, scene = if (requestedChannel == "mock") "app" else "qr")
        }
        require(attempt.channel != "mock" || state.value.mockPaymentAvailable)
        repository.savePurchaseAttempt(attempt)
        val payment = repository.createPayment(order.orderNo, attempt.channel, attempt.paymentKey, session.accessToken).value()
        validatePayment(payment, attempt)
        repository.savePurchaseAttempt(attempt.copy(paymentNo = payment.paymentNo))
        if (payment.status in listOf("closed", "failed") || (payment.status != "succeeded" && payment.expiresAt <= Clock.System.now().epochSeconds)) {
            repository.savePurchaseAttempt(attempt.copy(paymentKey = Uuid.random().toString(), paymentNo = "", channel = "", scene = ""))
            mutableState.update { it.copy(stage = AcquisitionStage.Idle, payment = null, notice = AppStrings.marketplace_payment_retry) }
            return
        }
        showPayment(payment)
    }
    private fun validatePayment(payment: MarketplacePayment, attempt: MarketplacePurchaseAttempt) {
        require(payment.paymentNo.isNotBlank() && (attempt.paymentNo.isBlank() || payment.paymentNo == attempt.paymentNo))
        require(payment.orderNo == attempt.orderNo && payment.amountMinor == attempt.amountMinor && payment.currency == attempt.currency)
        require(payment.status in listOf("pending", "processing", "succeeded", "closed", "failed"))
        require(attempt.channel.isBlank() || payment.channel == attempt.channel)
        require(attempt.scene.isBlank() || payment.scene == attempt.scene)
        if (payment.channel == "mock") {
            require(state.value.mockPaymentAvailable && payment.scene == "app" && payment.action.type == "simulation" && payment.action.value.isEmpty())
        } else {
            require(payment.channel in listOf("wechat", "alipay") && payment.scene == "qr")
            require(payment.action.type != "simulation")
            if (payment.status in listOf("pending", "processing")) require(payment.action.type == "qr_code" && payment.action.value.isNotBlank())
        }
    }
    private fun showPayment(payment: MarketplacePayment) {
        mutableState.update { it.copy(payment = payment, stage = if (payment.status == "succeeded") AcquisitionStage.Fulfilling else AcquisitionStage.AwaitingPayment) }
    }
    private fun startPolling() {
        polling?.cancel()
        if (!visible) return
        polling = viewModelScope.launch {
            try {
                while (isActive && state.value.stage in listOf(AcquisitionStage.AwaitingPayment, AcquisitionStage.Fulfilling)) {
                    delay(3000)
                    if (state.value.stage !in listOf(AcquisitionStage.AwaitingPayment, AcquisitionStage.Fulfilling)) break
                    restore()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Failure) {
                mutableState.update { it.copy(error = failure.failure.message, payment = null, stage = AcquisitionStage.Idle) }
                if (failure.failure.isUnauthorized()) SessionManager.clear()
            } catch (_: Exception) { mutableState.update { it.copy(error = AppStrings.ui_operation_failed_please_try_again_later, payment = null, stage = AcquisitionStage.Idle) } }
        }
    }
    fun foreground(value: Boolean) {
        visible = value
        if (value) {
            if (state.value.selectedId != null && (state.value.detail == null || (state.value.pack == null && state.value.versions.isNotEmpty()))) open(state.value.selectedId!!)
            else if (state.value.pack != null) runOperation { polling?.cancel(); restore(); startPolling() }
        } else {
            closeReport(); polling?.cancel(); operation?.cancel()
            mutableState.update { it.copy(loading = false, stage = if (it.stage in listOf(AcquisitionStage.Ordering, AcquisitionStage.Downloading, AcquisitionStage.Installing)) AcquisitionStage.Idle else it.stage) }
        }
    }
    private fun install() = runOperation {
        val pack = requireNotNull(state.value.pack)
        require(pack.priceMinor == 0L || state.value.unlocked)
        polling?.cancel()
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

    private fun closeReport() {
        reportJob?.cancel()
        reportJob = null
        mutableState.update { it.copy(report = null) }
    }

    private fun openReport() {
        if (SessionManager.currentToken() == null || state.value.report != null) return
        val pack = state.value.pack ?: return
        mutableState.update { it.copy(report = MarketplaceReportState(pack.pluginId, pack.versionId)) }
        loadReportCategories()
    }

    private fun loadReportCategories() {
        val report = state.value.report ?: return
        if (report.submitting) return
        val token = SessionManager.currentToken() ?: return
        reportJob?.cancel()
        mutableState.update { it.copy(report = report.copy(loading = true, error = null, categoriesLoaded = false)) }
        reportJob = viewModelScope.launch {
            try {
                val categories = repository.reportCategories(token).value()
                ensureActive()
                if (SessionManager.currentToken() != token) return@launch
                mutableState.update { it.copy(report = it.report?.copy(categories = categories, loading = false, categoriesLoaded = true)) }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (failure: Failure) {
                ensureActive()
                mutableState.update { it.copy(report = it.report?.copy(loading = false, error = failure.failure.message)) }
                if (failure.failure.isUnauthorized()) SessionManager.clear()
            } catch (_: Exception) {
                ensureActive()
                mutableState.update { it.copy(report = it.report?.copy(loading = false, error = AppStrings.ui_operation_failed_please_try_again_later)) }
            }
        }
    }

    private fun submitReport(event: MarketplaceEvent.SubmitReport) {
        val report = state.value.report ?: return
        if (report.loading || report.submitting || !report.categoriesLoaded) return
        val token = SessionManager.currentToken() ?: return
        val draft = PluginReport(report.pluginId, report.versionId, event.reason, event.category, event.description, event.contact)
        if (!draft.isValid() || event.category != null && report.categories.none { it.key == event.category }) {
            mutableState.update { it.copy(report = report.copy(error = AppStrings.marketplace_report_invalid)) }
            return
        }
        mutableState.update { it.copy(report = report.copy(submitting = true, error = null)) }
        reportJob = viewModelScope.launch {
            try {
                repository.reportPlugin(draft, token).value()
                ensureActive()
                if (SessionManager.currentToken() != token) return@launch
                mutableState.update { it.copy(report = null, notice = AppStrings.marketplace_report_success) }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (failure: Failure) {
                ensureActive()
                mutableState.update { it.copy(report = it.report?.copy(submitting = false, error = failure.failure.message)) }
                if (failure.failure.isUnauthorized()) SessionManager.clear()
            } catch (_: Exception) {
                ensureActive()
                mutableState.update { it.copy(report = it.report?.copy(submitting = false, error = AppStrings.ui_operation_failed_please_try_again_later)) }
            }
        }
    }
}
