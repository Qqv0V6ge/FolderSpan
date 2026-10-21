package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.network.*
import com.folderspan.pro.domain.model.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class AccountDeletionApiTest {
    @Test fun fourRequestsHaveSeparateIdsExactSignaturesAndNoCacheFallback() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        var offline = false
        val client = HttpClient(MockEngine { request ->
            requests += request
            if (offline) throw kotlinx.io.IOException("offline")
            respond("""{"code":0,"data":{}}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            installCommonConfig(useProxy = false, requestSigningConfig = RequestSigningConfig(timestampProvider = { "1800000000" }, nonceProvider = { "test-nonce-unique-123" }))
        }
        try {
            val api = UserApiService(client, GatewayConfig("https://gateway.test"))
            val clientId = AccountDeletionTest.ID
            val serverId = "22222222-2222-4222-8222-222222222222"
            val operationId = "33333333-3333-4333-8333-333333333333"
            assertIs<ApiResult.Success<JsonElement>>(api.accountDeletionEligibility("account"))
            assertIs<ApiResult.Success<JsonElement>>(api.accountDeletionCurrent("account"))
            assertIs<ApiResult.Success<JsonElement>>(api.applyAccountDeletion(AccountDeletionApplyRequest(clientId, " 密码 ", true), "account"))
            assertIs<ApiResult.Success<JsonElement>>(api.withdrawAccountDeletion(serverId, operationId, "account"))
            assertEquals(listOf("GET /api/v1/user/account-deletion/eligibility", "GET /api/v1/user/account-deletion", "POST /api/v1/user/account-deletion", "POST /api/v1/user/account-deletion/$serverId/withdraw"), requests.map { "${it.method.value} ${it.url.encodedPath}" })
            for (request in requests) {
                assertNull(request.headers["X-User-UUID"])
                assertNotNull(request.headers["X-Device-Key"])
                assertNotNull(request.headers[HttpHeaders.AcceptLanguage])
                val bytes = (request.body as? OutgoingContent.ByteArrayContent)?.bytes() ?: byteArrayOf()
                val signature = RequestSigner.sign(request.method.value, request.url.encodedPath, emptyList(), bytes, "1800000000", "test-nonce-unique-123", "account")
                assertEquals(signature.signature, request.headers["X-Signature"])
            }
            val apply = Json.parseToJsonElement((requests[2].body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals(setOf("requestId", "password", "confirm"), apply.keys)
            assertEquals(" 密码 ", apply["password"]?.jsonPrimitive?.content)
            assertEquals(clientId, apply["requestId"]?.jsonPrimitive?.content)
            assertTrue(requests[2].getCapabilityOrNull(HttpTimeoutCapability)!!.requestTimeoutMillis!! > 605_000)
            offline = true
            assertIs<ApiResult.Failure>(api.accountDeletionCurrent("account"))
            assertIs<ApiResult.Failure>(api.accountDeletionEligibility("account"))
        } finally { client.close() }
    }

    @Test fun identityFailureNeverEntersUnauthorizedRefresh() = runTest {
        val client = HttpClient(MockEngine {
            respond("""{"code":40100,"msg":"failed","messageKey":"user.account_deletion.identity_failed"}""", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "application/json"))
        }) { installCommonConfig(useProxy = false) }
        try {
            val failure = assertIs<ApiResult.Failure>(UserApiService(client).applyAccountDeletion(AccountDeletionApplyRequest(AccountDeletionTest.ID, "wrong", true), "account"))
            assertEquals("user.account_deletion.identity_failed", failure.messageKey)
            assertFalse(failure.isUnauthorized())
            assertTrue(ApiResult.Failure("ordinary", statusCode = 401).isUnauthorized())
        } finally { client.close() }
    }
}
