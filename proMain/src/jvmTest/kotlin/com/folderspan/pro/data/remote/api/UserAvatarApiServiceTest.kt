package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.ReplayableRequestContent
import com.folderspan.pro.core.network.installCommonConfig
import com.folderspan.pro.data.repository.DefaultUserRepository
import com.folderspan.pro.domain.model.ProfileAvatarUpload
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class UserAvatarApiServiceTest {
    @Test
    fun uploadUsesAuthenticatedSingleFileReplayableMultipartAndMapsSuccess() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = DefaultUserRepository(
            UserApiService(successClient(requests), testConfig()),
        )
        val bytes = byteArrayOf(1, 2, 3, 4)

        val result = repository.uploadAvatar(
            upload = ProfileAvatarUpload(bytes, "image/jpeg"),
            token = "avatar-token",
        )

        assertIs<ApiResult.Success<*>>(result)
        val request = requests.single()
        assertEquals(HttpMethod.Put, request.method)
        assertEquals("/api/v1/user/profile/avatar", request.url.encodedPath)
        assertEquals("Bearer avatar-token", request.headers[HttpHeaders.Authorization])
        assertTrue(request.body.contentType?.match(ContentType.MultiPart.FormData) == true)
        val replayable = assertIs<ReplayableRequestContent>(request.body)
        val text = replayable.replayableBodyBytes().decodeToString()
        assertContains(text, "name=\"file\"; filename=\"avatar.jpg\"")
        assertContains(text, "Content-Type: image/jpeg")
        assertTrue(replayable.replayableBodyBytes().containsSubsequence(bytes))
    }

    @Test
    fun repeatedRemovalRemainsSuccessfulAndAuthenticated() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val repository = DefaultUserRepository(
            UserApiService(successClient(requests), testConfig()),
        )

        assertIs<ApiResult.Success<*>>(repository.removeAvatar("remove-token"))
        assertIs<ApiResult.Success<*>>(repository.removeAvatar("remove-token"))

        assertEquals(2, requests.size)
        requests.forEach { request ->
            assertEquals(HttpMethod.Delete, request.method)
            assertEquals("/api/v1/user/profile/avatar", request.url.encodedPath)
            assertEquals("Bearer remove-token", request.headers[HttpHeaders.Authorization])
        }
    }

    @Test
    fun unauthenticatedAndRejectedResponsesUseSafeMessages() = runTest {
        suspend fun failure(status: HttpStatusCode, rawMessage: String): ApiResult.Failure {
            val client = HttpClient(
                MockEngine {
                    respond(
                        content = """{"code":${status.value}00,"msg":"$rawMessage"}""",
                        status = status,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                },
            ) { installCommonConfig(useProxy = false) }
            val repository = DefaultUserRepository(UserApiService(client, testConfig()))
            return assertIs(
                repository.uploadAvatar(
                    ProfileAvatarUpload(byteArrayOf(1), "image/jpeg"),
                    "secret-token",
                ),
            )
        }

        val unauthorized = failure(HttpStatusCode.Unauthorized, "expired secret-token /profile/avatar")
        assertEquals(HttpStatusCode.Unauthorized.value, unauthorized.statusCode)
        assertSafe(unauthorized.message)

        val rejected = failure(HttpStatusCode.PayloadTooLarge, "object user-123 rejected at /profile/avatar")
        assertEquals(HttpStatusCode.PayloadTooLarge.value, rejected.statusCode)
        assertSafe(rejected.message)
    }

    private fun assertSafe(message: String) {
        assertFalse(message.contains("secret-token"))
        assertFalse(message.contains("/profile/avatar"))
        assertFalse(message.contains("user-123"))
        assertFalse(message.contains("expired"))
    }

    private fun successClient(requests: MutableList<HttpRequestData>): HttpClient = HttpClient(
        MockEngine { request ->
            requests += request
            respond(
                content = """{"code":0,"data":{"uuid":"user","name":"User","avatar":"https://cdn.test/avatar.jpg"}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        },
    ) { installCommonConfig(useProxy = false) }

    private fun testConfig() = GatewayConfig(baseUrl = "https://example.test")
}

private fun ByteArray.containsSubsequence(expected: ByteArray): Boolean =
    indices.any { start ->
        start + expected.size <= size && expected.indices.all { offset ->
            this[start + offset] == expected[offset]
        }
    }
