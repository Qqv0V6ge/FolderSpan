package com.folderspan.pro.domain.usecase

import com.folderspan.pro.core.datastore.*
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.network.*
import com.folderspan.pro.data.remote.api.UserApiService
import com.folderspan.pro.data.repository.DefaultUserRepository
import com.folderspan.pro.domain.model.*
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlin.time.Instant

class AccountDeletionControllerTest {
    @Test fun responseLossAndRestartKeepOriginalIntentAndWithdrawOperationUntilActive() = runTest {
        setupSession()
        val settings = MapSettings()
        var stage = "active"
        var revision = 0L
        var blocked = true
        var loseApply = true
        var loseWithdraw = true
        val applies = mutableListOf<String>()
        val withdrawals = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Post) {
                val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
                if (request.url.encodedPath.endsWith("/withdraw")) {
                    assertTrue(request.url.encodedPath.contains(AccountDeletionTest.ID))
                    withdrawals += body.getValue("operationId").jsonPrimitive.content
                    stage = "withdrawing"; revision = 5
                    if (loseWithdraw) { loseWithdraw = false; throw kotlinx.io.IOException("lost response") }
                } else {
                    applies += body.getValue("requestId").jsonPrimitive.content
                    if (loseApply) { loseApply = false; throw kotlinx.io.IOException("lost response") }
                    stage = "cooling_off"; revision = 4
                }
            }
            if (request.url.encodedPath.endsWith("/eligibility")) respond(eligibility(blocked), headers = jsonHeaders())
            else respond(AccountDeletionTest.fixture(stage, revision).toString(), headers = jsonHeaders())
        }) { installCommonConfig(useProxy = false) }
        fun controller() = AccountDeletionController(DefaultUserRepository(UserApiService(client)), AccountDeletionRecoveryStore(settings), "https://one.test",
            AccountLifecycleAccess(now = { Instant.parse("2026-10-21T00:00:00Z") }))
        try {
            var controller = controller()
            controller.refresh(true)
            assertFalse(controller.state.value.canApply)
            controller.apply(" secret ", true)
            assertTrue(applies.isEmpty())
            blocked = false
            controller.refresh(true)
            assertTrue(controller.state.value.canApply)
            controller.apply(" secret ", true)
            assertTrue(controller.state.value.unknownResult)
            assertFalse(controller.access.state.value.canWrite)
            val original = applies.single()
            controller = controller()
            controller.refresh(true)
            assertTrue(controller.state.value.unknownResult)
            controller.apply(" secret ", true)
            assertEquals(listOf(original, original), applies)
            assertEquals(AccountPhase.CoolingOff, controller.state.value.current?.phase)
            assertFalse(controller.state.value.unknownResult)
            controller.withdraw(true)
            assertEquals(AccountPhase.Withdrawing, controller.state.value.current?.phase)
            assertFalse(controller.access.state.value.canWrite)
            controller = controller()
            controller.refresh()
            controller.withdraw(true)
            assertEquals(2, withdrawals.size)
            assertEquals(withdrawals[0], withdrawals[1])
            stage = "active"; revision = 6
            controller.refresh()
            assertTrue(controller.access.state.value.canWrite)
            assertFalse(controller.state.value.unknownResult)
            assertTrue(settings.keys.none { settings.getString(it, "").contains("secret") })
        } finally { client.close(); SessionManager.clear() }
    }

    @Test fun wrongPasswordDoesNotRefreshOrLogoutAndDisabledNeverAllowsApply() = runTest {
        setupSession()
        var disabled = false
        var posts = 0
        var refreshes = 0
        val ids = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("token/refresh") -> { refreshes++; error("must not refresh") }
                request.method == HttpMethod.Post -> {
                    posts++
                    ids += Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject.getValue("requestId").jsonPrimitive.content
                    respond("""{"code":40100,"messageKey":"user.account_deletion.identity_failed","msg":"failed"}""", HttpStatusCode.Unauthorized, jsonHeaders())
                }
                request.url.encodedPath.endsWith("/eligibility") -> respond(eligibility(disabled), headers = jsonHeaders())
                else -> respond(AccountDeletionTest.fixture("active", 0).toString(), headers = jsonHeaders())
            }
        }) { installCommonConfig(useProxy = false) }
        try {
            val controller = AccountDeletionController(DefaultUserRepository(UserApiService(client)), AccountDeletionRecoveryStore(MapSettings()), "https://one.test", AccountLifecycleAccess())
            controller.refresh(true)
            controller.apply("wrong", true)
            assertNotNull(SessionManager.currentSession())
            assertEquals(0, refreshes)
            assertEquals("user.account_deletion.identity_failed", controller.state.value.errorKey)
            controller.refresh(true)
            controller.apply("wrong", true)
            assertEquals(ids.first(), ids.last())
            disabled = true
            controller.refresh(true)
            assertFalse(controller.state.value.canApply)
            controller.apply("wrong", true)
            assertEquals(2, posts)
        } finally { client.close(); SessionManager.clear() }
    }

    @Test fun anOldResponseCannotPopulateAnotherAccountEvenWithTheSameEmail() = runTest {
        setupSession()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val client = HttpClient(MockEngine {
            started.complete(Unit); release.await()
            respond(AccountDeletionTest.fixture("cooling_off").toString(), headers = jsonHeaders())
        }) { installCommonConfig(useProxy = false) }
        try {
            val controller = AccountDeletionController(DefaultUserRepository(UserApiService(client)), AccountDeletionRecoveryStore(MapSettings()), "https://one.test", AccountLifecycleAccess())
            val job = launch { controller.refresh() }
            started.await()
            SessionManager.update(AuthSession("other-token", userUuid = "B", userEmail = "same@example.test"))
            release.complete(Unit); job.join()
            assertNull(controller.state.value.current)
            assertFalse(controller.access.state.value.canWrite)
        } finally { client.close(); SessionManager.clear() }
    }

    @Test fun cancelWaitingPreservesAnUnknownIntentAndNeverReplaysThePassword() = runTest {
        setupSession()
        val started = CompletableDeferred<Unit>()
        var posts = 0
        val settings = MapSettings()
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Post) { posts++; started.complete(Unit); awaitCancellation() }
            else if (request.url.encodedPath.endsWith("/eligibility")) respond(eligibility(), headers = jsonHeaders())
            else respond(AccountDeletionTest.fixture("active", 0).toString(), headers = jsonHeaders())
        }) { installCommonConfig(useProxy = false) }
        try {
            val controller = AccountDeletionController(DefaultUserRepository(UserApiService(client)), AccountDeletionRecoveryStore(settings), "origin", AccountLifecycleAccess())
            controller.refresh(true)
            val operation = launch { controller.apply("password-stays-in-memory", true) }
            started.await(); operation.cancelAndJoin()
            assertFalse(controller.state.value.busy)
            assertTrue(controller.state.value.unknownResult)
            controller.refresh()
            assertTrue(controller.state.value.unknownResult)
            assertFalse(controller.access.state.value.canWrite)
            assertEquals(1, posts)
            assertTrue(settings.keys.none { settings.getString(it, "").contains("password-stays-in-memory") })
        } finally { client.close(); SessionManager.clear() }
    }

    @Test fun anOldWithdrawnHistoryCannotResolveAnUnknownNewApply() = runTest {
        setupSession()
        val settings = MapSettings()
        var revision = 6L
        var status = "withdrawn"
        val ids = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            when {
                request.method == HttpMethod.Post -> {
                    ids += Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject.getValue("requestId").jsonPrimitive.content
                    throw kotlinx.io.IOException("lost response")
                }
                request.url.encodedPath.endsWith("/eligibility") -> respond(eligibility(), headers = jsonHeaders())
                else -> respond(JsonObject(AccountDeletionTest.fixture("active", revision).jsonObject + ("status" to JsonPrimitive(status))).toString(), headers = jsonHeaders())
            }
        }) { installCommonConfig(useProxy = false) }
        try {
            val controller = AccountDeletionController(DefaultUserRepository(UserApiService(client)), AccountDeletionRecoveryStore(settings), "origin", AccountLifecycleAccess())
            controller.refresh(true)
            controller.apply("secret", true)
            repeat(3) { controller.refresh(true) }
            assertTrue(controller.state.value.unknownResult)
            assertFalse(controller.access.state.value.canWrite)
            revision = 8; status = "blocked"
            controller.refresh(true)
            assertFalse(controller.state.value.unknownResult)
            assertTrue(controller.access.state.value.canWrite)
            controller.apply("secret", true)
            assertEquals(2, ids.size)
            assertNotEquals(ids[0], ids[1])
        } finally { client.close(); SessionManager.clear() }
    }

    private fun setupSession() {
        SessionManager.initialize(InMemoryAuthSessionStore())
        SessionManager.update(AuthSession("account", "refresh", userUuid = "A", userEmail = "same@example.test"))
    }
    private fun eligibility(disabled: Boolean = false) = buildJsonObject {
        put("canApply", !disabled); put("contractVersion", ACCOUNT_DELETION_CONTRACT); put("ruleSetDigest", "a".repeat(64))
        put("blockers", buildJsonArray { if (disabled) add(buildJsonObject { put("ruleId", "user.lifecycle"); put("messageKey", "user.account_deletion.disabled"); put("message", "disabled") }) })
    }.toString()
    private fun jsonHeaders() = headersOf(HttpHeaders.ContentType, "application/json")
}
