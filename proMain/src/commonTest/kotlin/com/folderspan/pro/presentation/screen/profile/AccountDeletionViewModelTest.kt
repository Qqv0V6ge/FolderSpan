package com.folderspan.pro.presentation.screen.profile

import com.folderspan.pro.core.datastore.*
import com.folderspan.pro.core.network.*
import com.folderspan.pro.data.remote.api.UserApiService
import com.folderspan.pro.data.repository.DefaultUserRepository
import com.folderspan.pro.domain.model.AccountDeletionTest
import com.folderspan.pro.domain.model.parseAccountDeletionState
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.domain.repository.UserRepository
import com.folderspan.pro.domain.usecase.*
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.test.*
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class AccountDeletionViewModelTest {
    @Test fun foregroundPollingIsBoundedAndLeavingThePageCancelsIt() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        SessionManager.initialize(InMemoryAuthSessionStore())
        SessionManager.update(AuthSession("token", userUuid = "A"))
        var currentQueries = 0
        var posts = 0
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Post) posts++
            if (!request.url.encodedPath.endsWith("/eligibility")) currentQueries++
            respond(AccountDeletionTest.fixture("preparing").toString(), headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { installCommonConfig(useProxy = false) }
        try {
            val repository = object : UserRepository by DefaultUserRepository(UserApiService(client)) {
                override suspend fun accountDeletionCurrent(token: String) = ApiResult.Success(
                    parseAccountDeletionState(AccountDeletionTest.fixture("preparing")).also { currentQueries++ })
                override suspend fun accountDeletionEligibility(token: String) = ApiResult.Failure("not needed for polling")
            }
            val controller = AccountDeletionController(repository, AccountDeletionRecoveryStore(MapSettings()), "origin",
                AccountLifecycleAccess(now = { Instant.parse("2026-10-21T00:00:00Z") }))
            val viewModel = AccountDeletionViewModel(controller)
            viewModel.start(); runCurrent()
            viewModel.stop()
            val count = currentQueries
            advanceTimeBy(200_000); runCurrent()
            assertEquals(count, currentQueries)
            viewModel.start(); advanceUntilIdle()
            assertEquals(count + 9, currentQueries)
            assertEquals(0, posts)
            viewModel.stop()
        } finally { client.close(); SessionManager.clear(); Dispatchers.resetMain() }
    }
}
