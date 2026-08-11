package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.RequestSigningConfig
import com.folderspan.pro.core.network.RequestSigner
import com.folderspan.pro.core.network.RouteBuilder
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.core.network.installCommonConfig
import com.folderspan.pro.data.remote.dto.FeedbackSubmitRequest
import com.folderspan.pro.data.remote.dto.FeedbackUpdateRequest
import com.folderspan.pro.domain.model.FeedbackListQuery
import com.folderspan.pro.domain.model.FeedbackUpload
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.header
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedbackApiServiceTest {
    @Test
    fun routeBuilderBuildsEveryFeedbackRouteFromConfig() {
        val routes = RouteBuilder(
            GatewayConfig(
                baseUrl = "https://example.test/root/",
                feedbackPrefix = "/custom/feedbacks/",
            ),
        )

        assertEquals("https://example.test/root/custom/feedbacks", routes.feedback())
        assertEquals("https://example.test/root/custom/feedbacks/categories", routes.feedback("/categories"))
        assertEquals("https://example.test/root/custom/feedbacks/ticket/read", routes.feedback("/ticket/read"))
    }

    @Test
    fun jsonOperationsUseExpectedMethodsRoutesQueriesBodiesAndAuth() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val service = FeedbackApiService(recordingJsonClient(requests), testConfig())

        service.categories()
        service.submit(
            FeedbackSubmitRequest("content", "1.2.3", "linux", type = "feedback"),
        )
        service.submit(
            FeedbackSubmitRequest("owned", "1.2.3", "linux", type = "suggestion"),
            token = "owned-token",
        )
        service.list(
            FeedbackListQuery(
                type = "suggestion",
                platform = "linux",
                startTimeEpochSeconds = 10,
                endTimeEpochSeconds = 20,
                page = 2,
                pageSize = 250,
            ),
            token = "list-token",
        )
        service.update(
            FeedbackUpdateRequest("ticket", "updated", "1.2.3", "linux"),
            token = "update-token",
        )
        service.delete(listOf("one", "two"), token = "delete-token")
        service.detail("ticket", token = "detail-token")
        service.markRead("ticket", token = "read-token")
        service.supplement("ticket", "more", token = "supplement-token")
        service.withdraw("ticket", "done", token = "withdraw-token")

        assertRequest(requests[0], HttpMethod.Get, "/api/v1/feedbacks/categories", null)
        assertRequest(requests[1], HttpMethod.Post, "/api/v1/feedbacks", null)
        assertNull(requests[1].headers[HttpHeaders.Authorization])
        assertContains(requests[1].body.text(), "\"content\":\"content\"")
        assertEquals("Bearer owned-token", requests[2].headers[HttpHeaders.Authorization])

        val list = requests[3]
        assertRequest(list, HttpMethod.Get, "/api/v1/feedbacks", "list-token")
        assertEquals("suggestion", list.url.parameters["type"])
        assertEquals("linux", list.url.parameters["platform"])
        assertEquals("10", list.url.parameters["startTime"])
        assertEquals("20", list.url.parameters["endTime"])
        assertEquals("2", list.url.parameters["page"])
        assertEquals("100", list.url.parameters["pageSize"])

        assertRequest(requests[4], HttpMethod.Put, "/api/v1/feedbacks", "update-token")
        assertContains(requests[4].body.text(), "\"uuid\":\"ticket\"")
        assertRequest(requests[5], HttpMethod.Delete, "/api/v1/feedbacks", "delete-token")
        assertContains(requests[5].body.text(), "\"uuids\":[\"one\",\"two\"]")
        assertRequest(requests[6], HttpMethod.Get, "/api/v1/feedbacks/ticket", "detail-token")
        assertRequest(requests[7], HttpMethod.Post, "/api/v1/feedbacks/ticket/read", "read-token")
        assertRequest(requests[8], HttpMethod.Post, "/api/v1/feedbacks/ticket/supplements", "supplement-token")
        assertContains(requests[8].body.text(), "\"content\":\"more\"")
        assertRequest(requests[9], HttpMethod.Post, "/api/v1/feedbacks/ticket/withdraw", "withdraw-token")
        assertContains(requests[9].body.text(), "\"reason\":\"done\"")
    }

    @Test
    fun uploadUsesReplayableSignedMultipartAndDownloadParsesSafeFilename() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val client = HttpClient(
            MockEngine { request ->
                requests += request
                if (request.url.encodedPath.endsWith("/download")) {
                    respond(
                        content = byteArrayOf(1, 2, 3),
                        status = HttpStatusCode.OK,
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf("text/plain"),
                            HttpHeaders.ContentDisposition to listOf("attachment; filename*=UTF-8''..%2Fnotes.log"),
                        ),
                    )
                } else {
                    respond(
                        content = """{"code":0,"data":{"uuid":"attachment","originalName":"notes.log","contentType":"text/plain","size":3,"createdAt":"now"}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            },
        ) {
            installCommonConfig(
                requestSigningConfig = RequestSigningConfig(
                    secret = "test-secret",
                    timestampProvider = { "1000" },
                    nonceProvider = { "nonce" },
                ),
                useProxy = false,
            )
        }
        val service = FeedbackApiService(client, testConfig())

        val upload = service.upload(
            uuid = "ticket",
            upload = FeedbackUpload("../notes\".log", "text/plain", byteArrayOf(1, 2, 3)),
            token = "upload-token",
        )
        val download = service.download("ticket", "download", "download-token")

        assertIs<ApiResult.Success<*>>(upload)
        val uploadRequest = requests[0]
        assertRequest(uploadRequest, HttpMethod.Post, "/api/v1/feedbacks/ticket/attachments", "upload-token")
        val uploadBody = assertIs<OutgoingContent.ByteArrayContent>(uploadRequest.body)
        assertTrue(uploadRequest.body.contentType?.match(ContentType.MultiPart.FormData) == true)
        assertContains(uploadBody.bytes().decodeToString(), "name=\"file\"; filename=\"notes\\\".log\"")
        assertContains(uploadBody.bytes().decodeToString(), "Content-Type: text/plain")
        assertEquals(
            RequestSigner.sign(
                method = "POST",
                path = "/api/v1/feedbacks/ticket/attachments",
                query = emptyList(),
                body = uploadBody.bytes(),
                timestamp = "1000",
                nonce = "nonce",
                secret = "test-secret",
            ).signature,
            uploadRequest.headers["X-Signature"],
        )

        val payload = assertIs<ApiResult.Success<*>>(download).data
        assertEquals("notes.log", (payload as com.folderspan.pro.domain.model.FeedbackDownload).fileName)
        assertEquals("text/plain", payload.contentType)
        assertTrue(payload.bytes.contentEquals(byteArrayOf(1, 2, 3)))
        assertRequest(
            requests[1],
            HttpMethod.Get,
            "/api/v1/feedbacks/ticket/attachments/download",
            "download-token",
        )
    }

    @Test
    fun deleteAttachmentUsesExpectedRouteAndAuth() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val service = FeedbackApiService(recordingJsonClient(requests), testConfig())

        val result = service.deleteAttachment(
            uuid = "ticket",
            attachmentUuid = "attachment",
            token = "delete-attachment-token",
        )

        assertIs<ApiResult.Success<*>>(result)
        assertRequest(
            requests.single(),
            HttpMethod.Delete,
            "/api/v1/feedbacks/ticket/attachments/attachment",
            "delete-attachment-token",
        )
    }

    @Test
    fun downloadFailurePreservesHttpStatusForSessionHandling() = runTest {
        val client = HttpClient(
            MockEngine {
                respond(
                    content = """{"code":40100,"msg":"expired"}""",
                    status = HttpStatusCode.Unauthorized,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            },
        ) {
            install(ContentNegotiation) { json(defaultJson) }
            defaultRequest { header(HttpHeaders.ContentType, ContentType.Application.Json.toString()) }
        }

        val result = FeedbackApiService(client, testConfig()).download("ticket", "file", "expired")

        assertEquals(HttpStatusCode.Unauthorized.value, assertIs<ApiResult.Failure>(result).statusCode)
    }

    @Test
    fun contentDispositionParserPrefersEncodedAndRemovesPathsAndControls() {
        assertEquals(
            "报告 1.pdf",
            parseFeedbackContentDispositionFileName(
                "attachment; filename=ignored.txt; filename*=UTF-8''folder%2F%E6%8A%A5%E5%91%8A%201.pdf",
            ),
        )
        assertEquals("safe.log", sanitizeFeedbackFileName("../bad\u0000/safe.log"))
        assertNull(sanitizeFeedbackFileName(".."))
    }

    private fun testConfig() = GatewayConfig(baseUrl = "https://example.test")

    private fun recordingJsonClient(requests: MutableList<HttpRequestData>): HttpClient =
        HttpClient(
            MockEngine { request ->
                requests += request
                respond(
                    content = """{"code":0,"data":true}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            },
        ) {
            install(ContentNegotiation) { json(defaultJson) }
            defaultRequest { header(HttpHeaders.ContentType, ContentType.Application.Json.toString()) }
        }

    private fun assertRequest(
        request: HttpRequestData,
        method: HttpMethod,
        path: String,
        token: String?,
    ) {
        assertEquals(method, request.method, "Unexpected request: ${request.method.value} ${request.url}")
        assertEquals(path, request.url.encodedPath)
        if (token != null) assertEquals("Bearer $token", request.headers[HttpHeaders.Authorization])
    }
}

private fun OutgoingContent.text(): String = when (this) {
    is TextContent -> text
    is OutgoingContent.ByteArrayContent -> bytes().decodeToString()
    else -> toString()
}
