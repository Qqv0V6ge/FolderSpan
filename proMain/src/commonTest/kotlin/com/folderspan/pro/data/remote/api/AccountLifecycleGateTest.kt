package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.datastore.*
import com.folderspan.pro.core.network.*
import com.folderspan.pro.data.remote.dto.UpdateProfileRequest
import com.folderspan.pro.data.repository.DefaultUserRepository
import com.folderspan.pro.domain.model.AccountDeletionTest
import com.folderspan.pro.domain.usecase.*
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*
import kotlin.time.Instant

class AccountLifecycleGateTest {
    @Test fun serverRestrictionStopsEveryFollowingWriteButAllowsReadsAndExplicitWithdrawal() = runTest {
        SessionManager.initialize(InMemoryAuthSessionStore())
        SessionManager.update(AuthSession("account", userUuid = "A"))
        var phase = "active"
        var writes = 0
        val raw = HttpClient(MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("account-deletion") -> respond(AccountDeletionTest.fixture(phase, if (phase == "active") 0 else 4).toString(), headers = headers())
                request.method == HttpMethod.Put -> {
                    writes++; phase = "cooling_off"
                    respond("""{"code":40300,"messageKey":"user.account_deletion.restricted","msg":"paused"}""", HttpStatusCode.Forbidden, headers())
                }
                else -> respond("""{"code":0,"data":{}}""", headers = headers())
            }
        }) { installCommonConfig(useProxy = false) }
        val controller = AccountDeletionController(DefaultUserRepository(UserApiService(raw)), AccountDeletionRecoveryStore(MapSettings()), "origin",
            AccountLifecycleAccess(now = { Instant.parse("2026-10-21T00:00:00Z") }))
        val guarded = raw.config { install(AccountLifecycleRequestPlugin) { this.controller = { controller } } }
        try {
            val api = UserApiService(guarded).also { service ->
                service.lifecycleIdentity = { currentAccountIdentity("origin") }
                service.onLifecycleFailure = { identity, key -> controller.access.restrict(identity, key == AccountDeletionController.Expired) }
            }
            assertIs<ApiResult.Failure>(api.updateProfile(UpdateProfileRequest(name = "kept input"), token = "account"))
            assertFalse(controller.access.state.value.canWrite)
            assertIs<ApiResult.Failure>(api.updateProfile(UpdateProfileRequest(name = "kept input"), token = "account"))
            assertEquals(1, writes)
            assertIs<ApiResult.Success<*>>(api.listDevices("account"))
            assertIs<ApiResult.Success<*>>(api.withdrawAccountDeletion(AccountDeletionTest.ID, "33333333-3333-4333-8333-333333333333", "account"))
            assertFalse(controller.access.state.value.canWrite)
            SessionManager.update(AuthSession("other", userUuid = "B"))
            assertIs<ApiResult.Failure>(api.listDevices("account"))
        } finally { guarded.close(); raw.close(); SessionManager.clear() }
    }
    private fun headers() = headersOf(HttpHeaders.ContentType, "application/json")
}
