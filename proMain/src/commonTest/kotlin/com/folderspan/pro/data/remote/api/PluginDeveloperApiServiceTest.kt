package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.RequestSigner
import com.folderspan.pro.core.network.RequestSigningPlugin
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.dto.CreatePluginProjectRequest
import com.folderspan.pro.data.remote.dto.PluginArtifactUploadQuery
import com.folderspan.pro.data.remote.dto.PluginDeveloperListQuery
import com.folderspan.pro.data.remote.dto.PluginProjectLease
import com.folderspan.pro.data.remote.dto.PluginProjectRevisionRequest
import com.folderspan.pro.data.remote.dto.PluginProjectUploadRequest
import com.folderspan.pro.data.remote.dto.PluginPublicationSnapshot
import com.folderspan.pro.data.remote.dto.PluginSessionBuildRequest
import com.folderspan.pro.data.remote.dto.PluginSessionRequest
import com.folderspan.pro.data.remote.dto.PublishPluginBuildRequest
import com.folderspan.pro.data.remote.dto.RenamePluginProjectRequest
import com.folderspan.pro.data.remote.dto.RevokePluginDeviceRequest
import com.folderspan.pro.data.remote.dto.StartPluginSessionRequest
import com.folderspan.pro.data.remote.dto.SubmitPluginRequest
import com.folderspan.pro.data.remote.dto.UnpublishPluginRequest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.http.parseQueryString
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PluginDeveloperApiServiceTest {
    private val lease = PluginProjectLease("room-lease", 7)
    private val revision = PluginProjectRevisionRequest(3, "request-1")
    private val session = PluginSessionRequest("session-1", "epoch-1")
    private val upload = PluginProjectUploadRequest(3, 1792020000000L, "request-1", "项目", buildJsonObject { put("files", "fixture") })
    private val digest = "a".repeat(64)

    @Test
    fun developerJsonRoutesUseSwaggerMethodsAndAccountAndRoomCredentials() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val client = client(requests)
        try {
            val api = PluginDeveloperApiService(client, GatewayConfig("https://gateway.test"))
            val snapshot = PluginPublicationSnapshot("Name", "Summary", "Description", "Changes", "Custom", false,
                9007199254740991L, "CNY", listOf("linux"), "1.0.0", "", "icon-1", listOf("image-1"))
            val cases: List<Pair<String, suspend () -> JsonResult>> = listOf(
                "GET /developer/projects" to { api.projects("account", PluginDeveloperListQuery(2, 50, "trashed")) },
                "POST /developer/projects" to { api.createProject(CreatePluginProjectRequest("request-1", "项目", "trashed"), "account") },
                "GET /developer/projects/project-1" to { api.project("project-1", "account") },
                "PATCH /developer/projects/project-1" to { api.renameProject("project-1", RenamePluginProjectRequest(3, "request-1", "新名"), lease, "account") },
                "DELETE /developer/projects/project-1" to { api.deleteProject("project-1", revision, "account") },
                "POST /developer/projects/project-1/restore" to { api.restoreProject("project-1", revision, "account") },
                "POST /developer/projects/project-1/trash" to { api.trashProject("project-1", revision, lease, "account") },
                "POST /developer/projects/project-1/room-ticket" to { api.projectRoomTicket("project-1", "account") },
                "POST /developer/projects/project-1/room-release" to { api.releaseProjectRoom("project-1", lease, "account") },
                "POST /developer/projects/project-1/uploads" to { api.reserveProjectUpload("project-1", upload, lease, "account") },
                "PUT /developer/projects/project-1/uploads/upload-1/files/$digest" to { api.uploadProjectChunk("project-1", "upload-1", digest, 3, byteArrayOf(4, 5), lease, "account") },
                "POST /developer/projects/project-1/uploads/upload-1/commit" to { api.commitProjectUpload("project-1", "upload-1", lease, "account") },
                "POST /developer/projects/project-1/trash/uploads" to { api.reserveTrashUpload("project-1", upload, "account") },
                "PUT /developer/projects/project-1/trash/uploads/upload-1/files/$digest" to { api.uploadTrashChunk("project-1", "upload-1", digest, 0, byteArrayOf(4, 5), "account") },
                "POST /developer/projects/project-1/trash/uploads/upload-1/commit" to { api.commitTrashUpload("project-1", "upload-1", "account") },
                "GET /developer/usage" to { api.usage("account") },
                "POST /developer/packages" to { api.uploadArtifact(PluginArtifactUploadQuery("project-1", 3, "request-1", "build"), byteArrayOf(0, -1, 7), lease, "account") },
                "GET /developer/artifacts/artifact-1" to { api.artifact("artifact-1", "account") },
                "POST /developer/sessions" to { api.startSession(StartPluginSessionRequest("project-1", "artifact-1"), "account") },
                "POST /developer/sessions/build" to { api.publishBuild(PublishPluginBuildRequest("session-1", "epoch-1", "artifact-1"), "account") },
                "POST /developer/sessions/read" to { api.session(session, "account") },
                "POST /developer/sessions/pairing" to { api.regeneratePairing(session, "account") },
                "POST /developer/sessions/devices" to { api.sessionDevices(session, "account") },
                "POST /developer/sessions/stop" to { api.stopSession(session, "account") },
                "POST /developer/sessions/websocket" to { api.sessionWebSocketTicket(session, "account") },
                "POST /developer/sessions/revoke-device" to { api.revokeDevice(RevokePluginDeviceRequest("session-1", "epoch-1", "device-1"), "account") },
                "GET /developer/submissions" to { api.submissions("account", PluginDeveloperListQuery(2, 20, "pending"), "project-1") },
                "POST /developer/submissions" to { api.submit(SubmitPluginRequest("artifact-1", "request-1", snapshot), "account") },
                "GET /developer/submissions/submission-1" to { api.submission("submission-1", "account") },
                "DELETE /developer/submissions/submission-1" to { api.deleteSubmission("submission-1", "account") },
                "POST /developer/plugins/org.example.archive/unpublish" to { api.unpublish("org.example.archive", UnpublishPluginRequest("snapshot-1", "reason", "request-1"), "account") },
                "GET /developer/earnings" to { api.earnings("account", PluginDeveloperListQuery(2, 20, "pending_accounting")) },
                "GET /developer/earnings/summary" to { api.earningsSummary("account") },
                "GET /developer/settlements" to { api.settlements("account", 2, 20) },
            )
            for ((expected, call) in cases) {
                assertIs<ApiResult.Success<JsonElement>>(call(), expected)
                val request = requests.last()
                assertEquals(expected, "${request.method.value} ${request.url.encodedPath.removePrefix("/api/v1/plugins")}")
                assertEquals("Bearer account", request.headers[HttpHeaders.Authorization])
                assertEquals(marketplaceLocale(), request.headers[HttpHeaders.AcceptLanguage])
                val roomRequired = expected.startsWith("PATCH") || expected.endsWith("/trash") || expected.endsWith("/room-release") ||
                    expected.endsWith("/packages") || ("/uploads" in expected && "/trash/uploads" !in expected)
                assertEquals(if (roomRequired) lease.token else null, request.headers["X-Project-Lease"], expected)
                assertEquals(if (roomRequired) "7" else null, request.headers["X-Project-Generation"], expected)
            }
            val ticket = requests.single { it.url.encodedPath.endsWith("/sessions/websocket") }
            assertEquals(buildJsonObject { put("sessionId", "session-1"); put("epoch", "epoch-1") }, ticket.jsonBody())
            val candidate = requests.single { it.method.value == "POST" && it.url.encodedPath.endsWith("/submissions") }.jsonBody()
            assertEquals("9007199254740991", candidate.getValue("snapshot").jsonObject.getValue("priceMinor").jsonPrimitive.content)
            assertEquals("1792020000000", requests.single { it.url.encodedPath.endsWith("/project-1/uploads") }
                .jsonBody().getValue("baseSyncedAt").jsonPrimitive.content)
            assertEquals("project-1", requests.single { it.method.value == "GET" && it.url.encodedPath.endsWith("/submissions") }.url.parameters["projectId"])
        } finally { client.close() }
    }

    @Test
    fun rawUploadsAndDeleteFormAreSignedAsTheirExactTransportBytes() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val client = client(requests)
        try {
            val api = PluginDeveloperApiService(client, GatewayConfig("https://gateway.test"))
            val bytes = byteArrayOf(0, -1, -128, 13, 10)
            assertIs<ApiResult.Success<JsonElement>>(api.uploadArtifact(
                PluginArtifactUploadQuery("project-1", 9007199254740991L, "request-1", "package"), bytes, lease, "account"))
            val artifact = requests.last()
            assertContentEquals(bytes, artifact.bodyBytes())
            assertEquals(ContentType.Application.OctetStream, artifact.body.contentType)
            assertEquals("9007199254740991", artifact.url.parameters["projectRevision"])
            assertEquals(setOf("projectId", "projectRevision", "requestId", "kind"), artifact.url.parameters.names())
            assertIs<ApiResult.Success<JsonElement>>(api.uploadProjectChunk("project-1", "upload-1", digest, 1048576, bytes, lease, "account"))
            assertContentEquals(bytes, requests.last().bodyBytes())
            assertEquals("1048576", requests.last().url.parameters["offset"])
            assertIs<ApiResult.Success<JsonElement>>(api.deleteProject("project-1", PluginProjectRevisionRequest(3, "request & 1"), "account"))
            val deletion = requests.last()
            assertTrue(deletion.body.contentType?.match(ContentType.Application.FormUrlEncoded) == true)
            val form = parseQueryString(deletion.bodyBytes().decodeToString())
            assertEquals("3", form["baseRevision"])
            assertEquals("request & 1", form["requestId"])
            for (request in requests) {
                val signature = RequestSigner.sign(request.method.value, request.url.encodedPath,
                    request.url.parameters.entries().flatMap { (key, values) -> values.map { key to it } },
                    request.bodyBytes(), "1800000000", "test-nonce-unique-123", "account")
                assertEquals(signature.signature, request.headers["X-Signature"])
            }
        } finally { client.close() }
    }

    @Test
    fun binaryEndpointsReturnBytesAndDigestWithoutParsingThemAsJson() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val bytes = byteArrayOf(80, 75, 3, 4, -1)
        val client = HttpClient(MockEngine { request ->
            requests += request
            respond(bytes, headers = headersOf(HttpHeaders.ContentType to listOf("application/zip"),
                HttpHeaders.ContentLength to listOf(bytes.size.toString()), "X-Content-SHA256" to listOf(digest)))
        }) { install(ContentNegotiation) { json(defaultJson) } }
        try {
            val api = PluginDeveloperApiService(client, GatewayConfig("https://gateway.test"))
            val calls = listOf<suspend () -> ApiResult<PluginDeveloperDownload>>(
                { api.exportProject("project-1", "account") },
                { api.downloadArtifact("artifact-1", "account") },
                { api.downloadBuild(PluginSessionBuildRequest("session-1", "epoch-1", 7), "account") },
                { api.downloadSubmissionSource("submission-1", "account") },
                { api.downloadSubmissionPackage("submission-1", "account") },
                { api.submissionMedia("submission-1", "artifact-1", "account") },
            )
            for (call in calls) {
                val download = assertIs<ApiResult.Success<PluginDeveloperDownload>>(call()).data
                assertContentEquals(bytes, download.bytes)
                assertEquals(digest, download.sha256)
                assertEquals("Bearer account", requests.last().headers[HttpHeaders.Authorization])
            }
            assertEquals(listOf("/developer/projects/project-1/export", "/developer/artifacts/artifact-1",
                "/developer/sessions/builds/read", "/developer/submissions/submission-1", "/developer/submissions/submission-1",
                "/developer/submissions/submission-1/media/artifact-1"), requests.map { it.url.encodedPath.removePrefix("/api/v1/plugins") })
            assertEquals("true", requests[1].url.parameters["download"])
            assertEquals("POST", requests[2].method.value)
            assertEquals("7", requests[2].jsonBody().getValue("buildRevision").jsonPrimitive.content)
            assertEquals("source", requests[3].url.parameters["download"])
            assertEquals("package", requests[4].url.parameters["download"])
        } finally { client.close() }
    }

    @Test
    fun rejectedAndOversizedTransfersNeverReportSuccess() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine {
            calls++
            if (calls == 1) respond("""{"code":429,"msg":"空间不足","messageKey":"plugin.developer.storage_limit"}""",
                HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.ContentType, "application/json"))
            else respond(ByteArray(5 * 1024 * 1024 + 1), headers = headersOf(HttpHeaders.ContentType, "image/png"))
        })
        try {
            val api = PluginDeveloperApiService(client, GatewayConfig("https://gateway.test"))
            assertIs<ApiResult.Failure>(api.uploadProjectChunk("project-1", "upload-1", digest, 0, ByteArray(1048577), lease, "account"))
            assertIs<ApiResult.Failure>(api.uploadArtifact(PluginArtifactUploadQuery("project-1", 3, "request-1", "media"),
                ByteArray(5 * 1024 * 1024 + 1), lease, "account"))
            assertEquals(0, calls)
            val failure = assertIs<ApiResult.Failure>(api.exportProject("project-1", "account"))
            assertEquals(429, failure.statusCode)
            assertEquals("空间不足", failure.message)
            assertIs<ApiResult.Failure>(api.submissionMedia("submission-1", "artifact-1", "account"))
        } finally { client.close() }
    }

    @Test
    fun websocketUrlsUseGatewayPrefixAndNeverContainCredentials() {
        val client = HttpClient(MockEngine { error("URL building must not send a request") })
        try {
            val api = PluginDeveloperApiService(client, GatewayConfig("https://gateway.test:8443", pluginPrefix = "/custom/plugins"))
            assertEquals("wss://gateway.test:8443/custom/plugins/connect/projects/ws", api.projectWebSocketUrl())
            assertEquals("wss://gateway.test:8443/custom/plugins/connect/ws", api.developmentWebSocketUrl())
            val local = PluginDeveloperApiService(client, GatewayConfig("http://localhost"))
            assertEquals("ws://localhost/api/v1/plugins/connect/ws", local.developmentWebSocketUrl())
        } finally { client.close() }
    }

    private fun client(requests: MutableList<HttpRequestData>): HttpClient = HttpClient(MockEngine { request ->
        requests += request
        respond("""{"code":0,"msg":"ok","data":{}}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }) {
        defaultRequest { contentType(ContentType.Application.Json) }
        install(ContentNegotiation) { json(defaultJson) }
        install(RequestSigningPlugin) { timestampProvider = { "1800000000" }; nonceProvider = { "test-nonce-unique-123" } }
    }

    private fun HttpRequestData.bodyBytes(): ByteArray = (body as OutgoingContent.ByteArrayContent).bytes()
    private fun HttpRequestData.jsonBody(): JsonObject = defaultJson.parseToJsonElement(bodyBytes().decodeToString()).jsonObject
}
