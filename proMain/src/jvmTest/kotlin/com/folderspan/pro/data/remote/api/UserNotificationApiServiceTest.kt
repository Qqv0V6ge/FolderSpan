package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.RouteBuilder
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.repository.DefaultUserNotificationRepository
import com.folderspan.pro.domain.model.UserNotificationQuery
import com.folderspan.pro.domain.model.UserNotificationStatus
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.header
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UserNotificationApiServiceTest {
    @Test
    fun routeBuilderUsesConfiguredMessagePrefix() {
        val routes = RouteBuilder(
            GatewayConfig(
                baseUrl = "https://example.test/root/",
                messagePrefix = "/custom/messages/",
            ),
        )

        assertEquals(
            "https://example.test/root/custom/messages/user/notifications",
            routes.message("/user/notifications"),
        )
    }

    @Test
    fun listUsesExpectedRouteQueryAndAuthorization() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val service = UserNotificationApiService(recordingClient(requests), testConfig())

        val result = service.list(
            UserNotificationQuery(
                status = UserNotificationStatus.Unread,
                page = 2,
                pageSize = 250,
            ),
            token = "access-token",
        )

        assertIs<ApiResult.Success<*>>(result, result.toString())
        val request = requests.single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals("/api/v1/messages/user/notifications", request.url.encodedPath)
        assertEquals("unread", request.url.parameters["status"])
        assertEquals("2", request.url.parameters["page"])
        assertEquals("100", request.url.parameters["pageSize"])
        assertEquals("Bearer access-token", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun listTreatsNotFoundAsAnEmptyCompatiblePage() = runTest {
        val client = jsonClient {
            respond(
                content = "not found",
                status = HttpStatusCode.NotFound,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Plain.toString()),
            )
        }

        val result = UserNotificationApiService(client, testConfig()).list(
            UserNotificationQuery(page = 3, pageSize = 25),
            token = "access-token",
        )

        val envelope = assertIs<ApiResult.Success<*>>(result).data
            as com.folderspan.pro.data.remote.dto.UserNotificationEnvelopeDto<*>
        val data = envelope.data as com.folderspan.pro.data.remote.dto.UserNotificationListDataDto
        assertEquals(emptyList(), data.list)
        assertEquals(3, data.page)
        assertEquals(25, data.pageSize)
    }

    @Test
    fun readOperationsUsePatchAndChunkBatchRequestsAtOneHundred() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val service = UserNotificationApiService(recordingClient(requests), testConfig())

        service.markRead("notice-id", "token")
        DefaultUserNotificationRepository(service).batchMarkRead(
            ids = (1..205).map { "notice-$it" } + listOf("notice-1", " "),
            token = "token",
        )

        assertEquals(HttpMethod.Patch, requests.first().method)
        assertEquals("/api/v1/messages/user/notifications/notice-id/read", requests.first().url.encodedPath)
        assertEquals(4, requests.size)
        requests.drop(1).forEach { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/v1/messages/user/notifications/batch-read", request.url.encodedPath)
        }
        assertEquals(100, bodyIdCount(requests[1]))
        assertEquals(100, bodyIdCount(requests[2]))
        assertEquals(5, bodyIdCount(requests[3]))
    }

    @Test
    fun streamDecoderConsumesOnlyValidMessageEvents() {
        assertEquals(null, decodeUserNotificationSseEvent("connected", "{\"status\":\"ready\"}"))
        assertEquals(null, decodeUserNotificationSseEvent("message", "not-json"))

        val notification = decodeUserNotificationSseEvent(
            event = "message",
            data = """{"id":"notice-1","user_uuid":"user-1","title":"Server","content":"Ready","type":"system","status":"unread","created_at":1700000000000}""",
        )

        assertEquals("notice-1", notification?.id)
        assertEquals("user-1", notification?.userUuid)
    }

    private fun bodyIdCount(request: HttpRequestData): Int {
        val body = (request.body as TextContent).text
        assertContains(body, "\"ids\"")
        return Regex("notice-").findAll(body).count()
    }

    private fun recordingClient(requests: MutableList<HttpRequestData>): HttpClient = jsonClient { request ->
        requests += request
        respond(
            content = if (request.method == HttpMethod.Get) {
                """{"code":0,"data":{"list":[],"total":0,"page":2,"pageSize":100}}"""
            } else {
                """{"code":0,"data":true}"""
            },
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
        )
    }

    private fun jsonClient(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): HttpClient =
        HttpClient(MockEngine(handler)) {
            install(ContentNegotiation) { json(defaultJson) }
            defaultRequest {
                header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                header(HttpHeaders.Accept, ContentType.Application.Json.toString())
            }
        }

    private fun testConfig() = GatewayConfig(baseUrl = "https://example.test")
}
