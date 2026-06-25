package app.filemanager.service.http.client

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.data.ListRequest
import app.filemanager.service.data.toSerializableResult
import app.filemanager.service.operation.HttpTransferStatus
import app.filemanager.service.operation.HttpTransferStatusHeaders
import app.filemanager.utils.ProtoBufCodec
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.url
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PathRouteClientTest {
    @Test
    fun listPathUpdatesPathTransferStatusFromResponseHeaders() = runBlocking {
        val responseBody: Map<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>> = emptyMap()
        var captured = null as HttpRequestData?
        val transferStatus = HttpTransferStatus(
            recommendedParallelRequests = 2,
            maxParallelRequests = 8,
            activeRequests = 7,
            busy = true,
            retryAfterMillis = 50L,
            sampledAtMillis = 42L,
        )
        val engine = MockEngine { request ->
            captured = request
            respond(
                content = ByteReadChannel(ProtoBufCodec.encode(Result.success(responseBody).toSerializableResult())),
                status = HttpStatusCode.OK,
                headers = Headers.build {
                    append(HttpHeaders.ContentType, "application/protobuf")
                    HttpTransferStatusHeaders.encode(transferStatus).forEach { (name, value) ->
                        append(name, value)
                    }
                },
            )
        }
        val httpClient = HttpClient(engine) {
            defaultRequest {
                url("http://localhost")
            }
        }
        val client = PathRouteClient(httpClient, HttpRouteClientManager())

        val result = client.listPath(ListRequest("/"))

        assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
        assertEquals("/api/paths/list", captured?.url?.encodedPath)
        assertNotNull(captured)
        val latestStatus = client.transferStatus()
        assertEquals(2, latestStatus.recommendedParallelRequests)
        assertEquals(7, latestStatus.activeRequests)
        assertTrue(latestStatus.busy)
    }
}
