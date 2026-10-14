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
    private class FakeRepository : MarketplaceRepository {
        val pack = defaultJson.decodeFromJsonElement<MarketplacePackage>(Json.parseToJsonElement(
            requireNotNull(javaClass.getResource("/marketplace_contract.json")).readText()).jsonArray[1].jsonObject.getValue("descriptor"))
        var unlocked = false
        var ordersCreated = 0
        var paymentsCreated = 0
        var orderDelay = 0L
        var attempt = MarketplacePurchaseAttempt("account", pack.pluginId, pack.quoteId, "key", "payment-key")
        override suspend fun facets() = ApiResult.Success(MarketplaceFacets(emptyList(), emptyList()))
        override val installedVersions = MutableStateFlow(emptyMap<String, String>())
        override fun purchaseAttempt(account: String, id: String, quote: String) = attempt.copy(account = account)
        override fun savePurchaseAttempt(attempt: MarketplacePurchaseAttempt) { this.attempt = attempt }
        override fun clearPurchaseAttempt(attempt: MarketplacePurchaseAttempt) { this.attempt = attempt.copy(orderNo = "") }
        override suspend fun list(query: MarketplaceQuery): JsonResult = ApiResult.Failure("empty", statusCode = 404)
        override suspend fun detail(id: String, token: String?) = ApiResult.Success(MarketplaceDetail(id, "Test", pack.authorId,
            isFree = false, priceMinor = pack.priceMinor, currency = "CNY", unlocked = unlocked))
        override suspend fun versions(id: String) = ApiResult.Success(MarketplaceVersions(listOf(MarketplaceVersion(1, pack.version)), 1))
        override suspend fun descriptor(id: String, versionId: Long) = ApiResult.Success(pack)
        override suspend fun ratings(id: String, versionId: Long, page: Int): ApiResult<MarketplaceRatings> = ApiResult.Failure("empty", statusCode = 404)
        override suspend fun rate(id: String, versionId: Long, score: Int, comment: String, token: String) = ApiResult.Success(Unit)
        override suspend fun entitlement(id: String, token: String) = ApiResult.Success(MarketplaceEntitlement(unlocked))
        override suspend fun createOrder(pack: MarketplacePackage, key: String, token: String): ApiResult<MarketplaceOrder> {
            ordersCreated++; delay(orderDelay)
            return ApiResult.Success(MarketplaceOrder("order-1", "paid", pack.priceMinor, "CNY", pack.quoteId, Long.MAX_VALUE))
        }
        override suspend fun order(number: String, token: String) = ApiResult.Success(MarketplaceOrder(number, "paid", pack.priceMinor, "CNY"))
        override suspend fun createPayment(order: String, channel: String, key: String, token: String): ApiResult<MarketplacePayment> { paymentsCreated++;error("已支付订单不得再次收费") }
        override suspend fun payment(number: String, token: String): ApiResult<MarketplacePayment> = error("此场景不需支付单")
        override suspend fun install(pack: MarketplacePackage, token: String?, onProgress: (Long, Long) -> Unit) = ApiResult.Success(false)
        override suspend fun media(path: String): ApiResult<ByteArray> = error("无媒体")
    }
}
private fun MarketplaceViewModel.viewModelScopeForTestCancel() { viewModelScope.cancel() }
