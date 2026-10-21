package com.folderspan.pro.presentation.screen.marketplace

import androidx.lifecycle.viewModelScope
import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.datastore.*
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.domain.repository.MarketplaceRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class MarketplaceViewModelTest {
    @Test fun reportRequiresLoginAndKeepsDraftTargetWhileRetrying() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        SessionManager.clear()
        val repo = FakeRepository()
        val vm = MarketplaceViewModel(repo)
        val submit = MarketplaceEvent.SubmitReport("  可疑行为  ", "illegal", "详细说明", "mail@example.test")
        try {
            runCurrent()
            vm.onEvent(MarketplaceEvent.Open(repo.pack.pluginId)); runCurrent()
            vm.onEvent(MarketplaceEvent.OpenReport); runCurrent()
            assertNull(vm.state.value.report)
            SessionManager.update(AuthSession("token", userUuid = "account")); runCurrent()
            vm.onEvent(MarketplaceEvent.OpenReport); runCurrent()
            assertTrue(vm.state.value.report!!.categoriesLoaded)
            vm.onEvent(submit.copy(reason = " ")); runCurrent()
            assertTrue(repo.reports.isEmpty())
            assertNotNull(vm.state.value.report!!.error)
            repo.reportFailure = ApiResult.Failure("请稍后重试")
            vm.onEvent(submit); vm.onEvent(submit); runCurrent()
            assertEquals(1, repo.reports.size)
            assertFalse(vm.state.value.report!!.submitting)
            assertEquals("请稍后重试", vm.state.value.report!!.error)
            repo.reportFailure = null
            repo.reportDelay = 1000
            vm.onEvent(submit); vm.onEvent(submit); runCurrent()
            assertEquals(2, repo.reports.size)
            assertTrue(vm.state.value.report!!.submitting)
            vm.onEvent(MarketplaceEvent.CloseReport)
            assertNotNull(vm.state.value.report)
            advanceTimeBy(1000); runCurrent()
            assertNull(vm.state.value.report)
            assertNotNull(vm.state.value.notice)
            assertEquals(repo.pack.pluginId, repo.reports.last().pluginId)
            assertEquals(repo.pack.versionId, repo.reports.last().versionId)
            assertEquals("illegal", repo.reports.last().category)
            assertNull(repo.reports.last().fileId)
        } finally { vm.viewModelScopeForTestCancel(); SessionManager.clear(); Dispatchers.resetMain() }
    }

    @Test fun reportCategoryRetryAndAccountSwitchDiscardPendingWork() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        SessionManager.update(AuthSession("token-a", userUuid = "a"))
        val repo = FakeRepository().apply { categoryFailure = true }
        val vm = MarketplaceViewModel(repo)
        try {
            runCurrent(); vm.onEvent(MarketplaceEvent.Open(repo.pack.pluginId)); runCurrent()
            vm.onEvent(MarketplaceEvent.OpenReport); runCurrent()
            assertFalse(vm.state.value.report!!.categoriesLoaded)
            repo.categoryFailure = false
            vm.onEvent(MarketplaceEvent.ReloadReportCategories); runCurrent()
            assertTrue(vm.state.value.report!!.categoriesLoaded)
            repo.reportDelay = 1000
            vm.onEvent(MarketplaceEvent.SubmitReport("原因", null, "", "")); runCurrent()
            SessionManager.update(AuthSession("token-b", userUuid = "b")); runCurrent()
            advanceTimeBy(1000); runCurrent()
            assertNull(vm.state.value.report)
            assertNull(vm.state.value.notice)
            assertEquals("b", vm.state.value.accountId)
            vm.onEvent(MarketplaceEvent.OpenReport); runCurrent()
            assertNotNull(vm.state.value.report)
            vm.onEvent(MarketplaceEvent.Close)
            assertNull(vm.state.value.report)
        } finally { vm.viewModelScopeForTestCancel(); SessionManager.clear(); Dispatchers.resetMain() }
    }

    @Test fun authorScopeSurvivesDetailAndFiltersUntilExplicitlyCleared() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        SessionManager.clear()
        val repo = FakeRepository()
        val vm = MarketplaceViewModel(repo)
        try {
            runCurrent()
            vm.onEvent(MarketplaceEvent.AuthorChanged("author-a", "同名作者"))
            vm.onEvent(MarketplaceEvent.QueryChanged("tools"))
            vm.onEvent(MarketplaceEvent.CategoryChanged("files"))
            vm.onEvent(MarketplaceEvent.Open(repo.pack.pluginId)); runCurrent()
            vm.onEvent(MarketplaceEvent.Close)
            assertEquals("author-a", vm.state.value.authorId)
            assertEquals("tools", vm.state.value.query)
            assertEquals("files", vm.state.value.category)
            vm.onEvent(MarketplaceEvent.AuthorChanged("author-b", "同名作者"))
            assertEquals("author-b", vm.state.value.authorId)
            assertNull(vm.state.value.selectedId)
            vm.onEvent(MarketplaceEvent.AuthorChanged(null))
            assertNull(vm.state.value.authorId)
            assertEquals("tools", vm.state.value.query)
        } finally { vm.viewModelScopeForTestCancel(); SessionManager.clear(); Dispatchers.resetMain() }
    }

    @Test fun logoAndPreviewImagesKeepTheirRolesAndClearOnClose() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        SessionManager.clear()
        val repo = FakeRepository().apply {
            logo = "logo"
            previews = listOf("preview-1", "preview-2")
            mediaBytes = mapOf("logo" to byteArrayOf(1), "preview-1" to byteArrayOf(2), "preview-2" to byteArrayOf(3))
        }
        val vm = MarketplaceViewModel(repo)
        try {
            runCurrent()
            vm.onEvent(MarketplaceEvent.Open(repo.pack.pluginId)); runCurrent()
            assertContentEquals(byteArrayOf(1), vm.state.value.logo)
            assertEquals(listOf(2.toByte(), 3.toByte()), vm.state.value.images.map { it.single() })
            repo.mediaBytes = repo.mediaBytes - "logo"
            vm.onEvent(MarketplaceEvent.RefreshDetail); runCurrent()
            assertNull(vm.state.value.logo)
            assertEquals(2, vm.state.value.images.size)
            vm.onEvent(MarketplaceEvent.Close)
            assertNull(vm.state.value.logo)
            assertTrue(vm.state.value.images.isEmpty())
        } finally {
            vm.viewModelScopeForTestCancel()
            SessionManager.clear(); Dispatchers.resetMain()
        }
    }
    @Test fun paymentSuccessWaitsForEntitlementAndAccountSwitchClearsIt() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        SessionManager.clear()
        val repo = FakeRepository()
        val vm = MarketplaceViewModel(repo)
        try {
            runCurrent()
            SessionManager.update(AuthSession("token-a", userUuid = "account-a"))
            runCurrent()
            vm.onEvent(MarketplaceEvent.Open(repo.pack.pluginId)); runCurrent()
            vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
            assertEquals(AcquisitionStage.Fulfilling, vm.state.value.stage)
            assertFalse(vm.state.value.unlocked)
            assertEquals(0, repo.paymentsCreated)
            repo.unlocked = true
            vm.onEvent(MarketplaceEvent.Restore); runCurrent()
            assertTrue(vm.state.value.unlocked)
            assertEquals(AcquisitionStage.Ready, vm.state.value.stage)
            repo.unlocked = false
            SessionManager.update(AuthSession("token-b", userUuid = "account-b")); runCurrent()
            assertFalse(vm.state.value.unlocked)
            assertEquals("account-b", vm.state.value.accountId)
            assertNull(vm.state.value.payment)
            assertEquals(AcquisitionStage.Idle, vm.state.value.stage)
        } finally {
            vm.onEvent(MarketplaceEvent.Close)
            vm.viewModelScopeForTestCancel()
            SessionManager.clear(); Dispatchers.resetMain()
        }
    }
    @Test fun repeatedPurchaseClicksUseOneOperationAndCancelKeepsPurchase() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        SessionManager.update(AuthSession("token", userUuid = "account"))
        val repo = FakeRepository().apply { orderDelay = 1000 }
        val vm = MarketplaceViewModel(repo)
        try {
            runCurrent()
            vm.onEvent(MarketplaceEvent.Open(repo.pack.pluginId));runCurrent()
            vm.onEvent(MarketplaceEvent.Purchase("wechat"));runCurrent()
            vm.onEvent(MarketplaceEvent.Purchase("wechat"));runCurrent()
            assertEquals(1, repo.ordersCreated)
            advanceTimeBy(1000);runCurrent()
            vm.onEvent(MarketplaceEvent.Cancel)
            assertEquals("order-1", repo.attempt.orderNo)
            assertNull(vm.state.value.payment)
        } finally {
            vm.onEvent(MarketplaceEvent.Close);vm.viewModelScopeForTestCancel()
            SessionManager.clear(); Dispatchers.resetMain()
        }
    }
    @Test fun responseLossReusesBothKeysAndOriginalChannel() = paymentScenario { repo, vm ->
        repo.failOrderOnce = true
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        val orderKey = repo.attempt.orderKey
        assertEquals("wechat", repo.attempt.channel)
        repo.failPaymentOnce = true
        vm.onEvent(MarketplaceEvent.Purchase("alipay")); runCurrent()
        val paymentKey = repo.attempt.paymentKey
        assertEquals(orderKey, repo.orderKeys.last())
        vm.onEvent(MarketplaceEvent.Close)
        vm.onEvent(MarketplaceEvent.Open(repo.pack.pluginId)); runCurrent()
        assertEquals(listOf(paymentKey, paymentKey), repo.paymentKeys)
        assertEquals(listOf("wechat", "wechat"), repo.paymentChannels)
        assertEquals(AcquisitionStage.AwaitingPayment, vm.state.value.stage)
    }
    @Test fun repeatedClicksAndDifferentChannelKeepActivePayment() = paymentScenario { repo, vm ->
        repo.orderDelay = 1000
        vm.onEvent(MarketplaceEvent.Purchase("wechat"))
        vm.onEvent(MarketplaceEvent.Purchase("alipay")); runCurrent()
        advanceTimeBy(1000); runCurrent()
        vm.onEvent(MarketplaceEvent.Purchase("alipay")); runCurrent()
        assertEquals(1, repo.ordersCreated)
        assertEquals(1, repo.paymentsCreated)
        assertEquals("wechat", vm.state.value.payment?.channel)
    }
    @Test fun failedAndClosedPaymentsRotateOnlyPaymentKey() = paymentScenario { repo, vm ->
        for (terminal in listOf("failed", "closed")) {
            vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
            val original = repo.attempt
            repo.paymentStatus = terminal
            vm.onEvent(MarketplaceEvent.Restore); runCurrent()
            assertEquals(original.orderNo, repo.attempt.orderNo)
            assertEquals(original.orderKey, repo.attempt.orderKey)
            assertNotEquals(original.paymentKey, repo.attempt.paymentKey)
            repo.paymentStatus = "processing"
            vm.onEvent(MarketplaceEvent.Purchase("alipay")); runCurrent()
            assertEquals("alipay", vm.state.value.payment?.channel)
            // 让下一轮重新确认失败，然后测试另一种终态。
            repo.paymentStatus = "failed"
            vm.onEvent(MarketplaceEvent.Restore); runCurrent()
            repo.paymentStatus = "processing"
        }
        assertEquals(1, repo.ordersCreated)
    }
    @Test fun expiredPaymentKeepsOrderAndExpiredOrderStartsFresh() = paymentScenario { repo, vm ->
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        val original = repo.attempt
        repo.paymentExpiry = 1
        vm.onEvent(MarketplaceEvent.Restore); runCurrent()
        assertEquals(original.orderKey, repo.attempt.orderKey)
        assertNotEquals(original.paymentKey, repo.attempt.paymentKey)
        repo.paymentExpiry = Long.MAX_VALUE
        repo.attempt = repo.attempt.copy(expiresAt = 1)
        repo.savePurchaseAttempt(repo.attempt)
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        assertEquals(AcquisitionStage.Idle, vm.state.value.stage)
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        assertEquals(2, repo.ordersCreated)
        assertNotEquals(original.orderKey, repo.attempt.orderKey)
    }
    @Test fun oldQuoteAndAmountSurviveCurrentPriceChange() = paymentScenario { repo, vm ->
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        val oldAmount = repo.pack.priceMinor
        repo.pack = repo.pack.copy(priceMinor = oldAmount + 1000, quoteId = "new-quote")
        vm.onEvent(MarketplaceEvent.RefreshDetail); runCurrent()
        assertEquals(oldAmount, vm.state.value.payment?.amountMinor)
        assertEquals(AcquisitionStage.AwaitingPayment, vm.state.value.stage)
        assertEquals(1, repo.ordersCreated)
    }
    @Test fun mockWaitsForServerAndEntitlementBeforeInstall() = paymentScenario { repo, vm ->
        vm.onEvent(MarketplaceEvent.Purchase("mock")); runCurrent()
        assertEquals("simulation", vm.state.value.payment?.action?.type)
        vm.onEvent(MarketplaceEvent.Install); runCurrent()
        assertEquals(0, repo.installs)
        repo.paymentStatus = "succeeded"
        vm.onEvent(MarketplaceEvent.Restore); runCurrent()
        assertEquals(AcquisitionStage.Fulfilling, vm.state.value.stage)
        assertFalse(vm.state.value.unlocked)
        repo.unlocked = true
        advanceTimeBy(3000); runCurrent()
        assertEquals(AcquisitionStage.Ready, vm.state.value.stage)
        vm.onEvent(MarketplaceEvent.Install); runCurrent()
        assertEquals(1, repo.installs)
    }
    @Test fun paymentFailureKeepsTheServerExplanationAndOriginalAttempt() = paymentScenario { repo, vm ->
        repo.failPaymentOnce = true
        repo.paymentFailureMessage = "支付渠道未启用"
        vm.onEvent(MarketplaceEvent.Purchase("mock")); runCurrent()
        assertEquals("支付渠道未启用", vm.state.value.error)
        assertEquals("order-1", repo.attempt.orderNo)
        assertEquals("mock", repo.attempt.channel)
        assertEquals(repo.paymentKeys.single(), repo.attempt.paymentKey)
    }
    @Test fun releaseRejectsMockEvents() = paymentScenario("release") { repo, vm ->
        assertFalse(vm.state.value.mockPaymentAvailable)
        vm.onEvent(MarketplaceEvent.Purchase("mock")); runCurrent()
        assertEquals(0, repo.ordersCreated)
        assertEquals(0, repo.paymentsCreated)
        assertNotNull(vm.state.value.error)
    }
    @Test fun paymentBindingAndActionsAreValidatedOnCreateAndRestore() = paymentScenario { repo, vm ->
        val corruptions: List<(MarketplacePayment) -> MarketplacePayment> = listOf(
            { it.copy(orderNo = "other-order") }, { it.copy(paymentNo = "") },
            { it.copy(amountMinor = it.amountMinor + 1) }, { it.copy(currency = "USD") },
            { it.copy(channel = "alipay") }, { it.copy(scene = "app") },
            { it.copy(action = MarketplacePaymentAction("qr_code", " ")) },
            { it.copy(action = MarketplacePaymentAction("simulation", "")) },
        )
        for (corrupt in corruptions) {
            repo.paymentTransform = corrupt
            vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
            assertNotNull(vm.state.value.error)
            assertNull(vm.state.value.payment)
        }
        repo.paymentTransform = { it }
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        for (corrupt in corruptions + listOf({ p: MarketplacePayment -> p.copy(paymentNo = "other-payment") })) {
            repo.paymentTransform = corrupt
            vm.onEvent(MarketplaceEvent.Restore); runCurrent()
            assertNotNull(vm.state.value.error)
            assertNull(vm.state.value.payment)
        }
        assertEquals(1, repo.ordersCreated)
    }
    @Test fun orderAmountAndOwnerAreValidated() = paymentScenario { repo, vm ->
        repo.orderTransform = { it.copy(amountMinor = it.amountMinor + 1) }
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        assertEquals(0, repo.paymentsCreated)
        repo.orderTransform = { it }
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        val corruptions: List<(MarketplaceOrder) -> MarketplaceOrder> = listOf(
            { it.copy(orderNo = "other-order") }, { it.copy(amountMinor = it.amountMinor + 1) },
            { it.copy(currency = "USD") }, { it.copy(userUuid = "other-account") },
            { it.copy(bizId = "other.plugin") }, { it.copy(bizType = "other") },
        )
        for (corrupt in corruptions) {
            repo.orderTransform = corrupt
            vm.onEvent(MarketplaceEvent.Restore); runCurrent()
            assertNotNull(vm.state.value.error)
            assertNull(vm.state.value.payment)
        }
    }
    @Test fun backgroundCloseAndAccountChangeStopPollingAndReturnRestores() = paymentScenario { repo, vm ->
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        val saved = repo.attempt
        vm.foreground(false)
        val reads = repo.paymentReads
        advanceTimeBy(9000); runCurrent()
        assertEquals(reads, repo.paymentReads)
        vm.foreground(true); runCurrent()
        assertEquals(reads + 1, repo.paymentReads)
        repo.failQuery = true
        advanceTimeBy(3000); runCurrent()
        assertEquals(saved.paymentKey, repo.attempt.paymentKey)
        assertNotNull(vm.state.value.error)
        repo.failQuery = false
        vm.foreground(false); vm.foreground(true); runCurrent()
        assertEquals(AcquisitionStage.AwaitingPayment, vm.state.value.stage)
        vm.onEvent(MarketplaceEvent.Cancel)
        val stoppedReads = repo.paymentReads
        advanceTimeBy(9000); runCurrent()
        assertEquals(stoppedReads, repo.paymentReads)
        assertEquals(saved.paymentNo, repo.attempt.paymentNo)
        vm.onEvent(MarketplaceEvent.Close)
        vm.onEvent(MarketplaceEvent.Open(repo.pack.pluginId)); runCurrent()
        assertEquals(saved.paymentNo, vm.state.value.payment?.paymentNo)
        SessionManager.update(AuthSession("token-b", userUuid = "account-b")); runCurrent()
        val switchedReads = repo.paymentReads
        advanceTimeBy(9000); runCurrent()
        assertEquals(switchedReads, repo.paymentReads)
        assertNull(vm.state.value.payment)
        SessionManager.update(AuthSession("token", userUuid = "account")); runCurrent()
        assertEquals(saved.paymentNo, vm.state.value.payment?.paymentNo)
    }
    @Test fun legacyPaymentRecordRecoversChannelWithoutUsingCurrentPrice() = paymentScenario { repo, vm ->
        vm.onEvent(MarketplaceEvent.Purchase("alipay")); runCurrent()
        repo.savePurchaseAttempt(repo.attempt.copy(channel = "", scene = "", amountMinor = null, currency = ""))
        repo.pack = repo.pack.copy(priceMinor = repo.pack.priceMinor + 1000)
        vm.onEvent(MarketplaceEvent.RefreshDetail); runCurrent()
        assertEquals(AcquisitionStage.AwaitingPayment, vm.state.value.stage)
        assertEquals("alipay", repo.attempt.channel)
        assertEquals("qr", repo.attempt.scene)
        assertEquals(repo.pack.priceMinor - 1000, repo.attempt.amountMinor)
    }
    @Test fun backgroundDuringOrderRequestAndAccountSwitchPreservesRecovery() = paymentScenario { repo, vm ->
        repo.orderDelay = 1000
        vm.onEvent(MarketplaceEvent.Purchase("wechat")); runCurrent()
        val key = repo.attempt.orderKey
        vm.foreground(false)
        advanceTimeBy(3000); runCurrent()
        assertEquals(1, repo.ordersCreated)
        SessionManager.update(AuthSession("token-b", userUuid = "account-b")); runCurrent()
        SessionManager.update(AuthSession("token", userUuid = "account")); runCurrent()
        assertEquals(1, repo.ordersCreated)
        vm.foreground(true); runCurrent()
        advanceTimeBy(1000); runCurrent()
        assertEquals(key, repo.orderKeys.last())
        assertEquals(AcquisitionStage.AwaitingPayment, vm.state.value.stage)
        vm.onEvent(MarketplaceEvent.Cancel)
        assertEquals(strings.AppStrings.marketplace_waiting_stopped, vm.state.value.notice)
    }
    private fun paymentScenario(buildType: String = "debug", block: suspend TestScope.(FakeRepository, MarketplaceViewModel) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        SessionManager.update(AuthSession("token", userUuid = "account"))
        val repo = FakeRepository().apply { orderStatus = "pending" }
        val vm = MarketplaceViewModel(repo, buildType)
        try {
            runCurrent()
            vm.onEvent(MarketplaceEvent.Open(repo.pack.pluginId)); runCurrent()
            block(repo, vm)
        } finally {
            vm.onEvent(MarketplaceEvent.Close); vm.viewModelScopeForTestCancel()
            SessionManager.clear(); Dispatchers.resetMain()
        }
    }
    private class FakeRepository : MarketplaceRepository {
        var pack = defaultJson.decodeFromJsonElement<MarketplacePackage>(Json.parseToJsonElement(
            requireNotNull(javaClass.getResource("/marketplace_contract.json")).readText()).jsonArray[1].jsonObject.getValue("descriptor"))
        val reports = mutableListOf<PluginReport>()
        var reportDelay = 0L
        var reportFailure: ApiResult.Failure? = null
        var categoryFailure = false
        override suspend fun reportCategories(token: String): ApiResult<List<ReportCategory>> =
            if (categoryFailure) ApiResult.Failure("分类加载失败") else ApiResult.Success(listOf(ReportCategory("illegal", "违法内容")))
        override suspend fun reportPlugin(report: PluginReport, token: String): ApiResult<String> {
            reports += report
            delay(reportDelay)
            return reportFailure ?: ApiResult.Success("report-uuid")
        }
        var unlocked = false
        var ordersCreated = 0
        var paymentsCreated = 0
        var orderDelay = 0L
        var orderStatus = "paid"
        var paymentStatus = "processing"
        var paymentExpiry = Long.MAX_VALUE
        var paymentReads = 0
        var installs = 0
        var failOrderOnce = false
        var failPaymentOnce = false
        var paymentFailureMessage = "timeout"
        var failQuery = false
        var orderTransform: (MarketplaceOrder) -> MarketplaceOrder = { it }
        var paymentTransform: (MarketplacePayment) -> MarketplacePayment = { it }
        val orderKeys = mutableListOf<String>()
        val paymentKeys = mutableListOf<String>()
        val paymentChannels = mutableListOf<String>()
        private val attempts = mutableMapOf<String, MarketplacePurchaseAttempt>()
        private var frozenOrder: MarketplaceOrder? = null
        private var frozenPayment: MarketplacePayment? = null
        var logo = ""
        var previews = emptyList<String>()
        var mediaBytes = emptyMap<String, ByteArray>()
        var attempt = MarketplacePurchaseAttempt("account", pack.pluginId, pack.quoteId, "key", "payment-key")
        override suspend fun facets() = ApiResult.Success(MarketplaceFacets(emptyList(), emptyList()))
        override val installedVersions = MutableStateFlow(emptyMap<String, String>())
        override fun purchaseAttempt(account: String, id: String, quote: String) = attempts.getOrPut(account) {
            MarketplacePurchaseAttempt(account, id, quote, "order-key-$account-$ordersCreated", "payment-key-$account-$ordersCreated")
        }.also { attempt = it }
        override fun savePurchaseAttempt(attempt: MarketplacePurchaseAttempt) { this.attempt = attempt; attempts[attempt.account] = attempt }
        override fun clearPurchaseAttempt(attempt: MarketplacePurchaseAttempt) { attempts.remove(attempt.account) }
        override suspend fun list(query: MarketplaceQuery): JsonResult = ApiResult.Failure("empty", statusCode = 404)
        override suspend fun detail(id: String, token: String?) = ApiResult.Success(MarketplaceDetail(id, "Test", pack.authorId,
            isFree = false, priceMinor = pack.priceMinor, currency = "CNY", unlocked = unlocked, logo = logo, introImages = previews))
        override suspend fun versions(id: String) = ApiResult.Success(MarketplaceVersions(listOf(MarketplaceVersion(1, pack.version)), 1))
        override suspend fun descriptor(id: String, versionId: Long) = ApiResult.Success(pack)
        override suspend fun ratings(id: String, versionId: Long, page: Int): ApiResult<MarketplaceRatings> = ApiResult.Failure("empty", statusCode = 404)
        override suspend fun rate(id: String, versionId: Long, score: Int, comment: String, token: String) = ApiResult.Success(Unit)
        override suspend fun entitlement(id: String, token: String) = ApiResult.Success(MarketplaceEntitlement(unlocked))
        override suspend fun createOrder(pack: MarketplacePackage, key: String, token: String): ApiResult<MarketplaceOrder> {
            ordersCreated++; orderKeys += key; delay(orderDelay)
            val order = frozenOrder ?: MarketplaceOrder("order-1", orderStatus, pack.priceMinor, "CNY", pack.quoteId, Long.MAX_VALUE,
                attempt.account, "plugin", pack.pluginId).also { frozenOrder = it }
            if (failOrderOnce) { failOrderOnce = false; return ApiResult.Failure("timeout") }
            return ApiResult.Success(orderTransform(order.copy(status = orderStatus)))
        }
        override suspend fun order(number: String, token: String) = ApiResult.Success(orderTransform(requireNotNull(frozenOrder).copy(status = orderStatus)))
        override suspend fun createPayment(order: String, channel: String, key: String, token: String): ApiResult<MarketplacePayment> {
            paymentsCreated++; paymentKeys += key; paymentChannels += channel
            val payment = MarketplacePayment("payment-$key", order, paymentStatus, requireNotNull(frozenOrder).amountMinor, "CNY", paymentExpiry,
                if (channel == "mock") MarketplacePaymentAction("simulation", "") else MarketplacePaymentAction("qr_code", "pay://test"),
                channel, if (channel == "mock") "app" else "qr").also { frozenPayment = it }
            if (failPaymentOnce) { failPaymentOnce = false; return ApiResult.Failure(paymentFailureMessage) }
            return ApiResult.Success(paymentTransform(payment))
        }
        override suspend fun payment(number: String, token: String): ApiResult<MarketplacePayment> {
            paymentReads++
            if (failQuery) return ApiResult.Failure("offline")
            return ApiResult.Success(paymentTransform(requireNotNull(frozenPayment).copy(status = paymentStatus, expiresAt = paymentExpiry)))
        }
        override suspend fun install(pack: MarketplacePackage, token: String?, deferExecution: Boolean, onProgress: (Long, Long) -> Unit): ApiResult<Boolean> { installs++; return ApiResult.Success(false) }
        override suspend fun media(path: String): ApiResult<ByteArray> = mediaBytes[path]?.let { ApiResult.Success(it) } ?: ApiResult.Failure("无媒体", statusCode = 404)
    }
}
private fun MarketplaceViewModel.viewModelScopeForTestCancel() { viewModelScope.cancel() }
