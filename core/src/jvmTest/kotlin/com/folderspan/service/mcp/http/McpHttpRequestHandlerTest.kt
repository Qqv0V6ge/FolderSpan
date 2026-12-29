package com.folderspan.service.mcp.http

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequestBody
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBody
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBodyWriter
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.protocol.MCP_HEADER_PROTOCOL_VERSION
import com.folderspan.service.mcp.protocol.MCP_HEADER_SESSION_ID
import com.folderspan.service.mcp.protocol.MCP_PROTOCOL_VERSION_2025_11_25
import com.folderspan.service.mcp.protocol.McpToolDefinition
import com.folderspan.service.mcp.protocol.RawMcpStreamableHttpTransport
import com.folderspan.service.mcp.tools.McpRegisteredTool
import com.folderspan.service.mcp.tools.McpToolRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpHttpRequestHandlerTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val repository = McpTokenRepository(createMcpHttpTestDatabase(driver), driver = driver)
    private val registry = McpToolRegistry(
        tools = listOf(
            McpRegisteredTool(
                definition = McpToolDefinition(
                    name = "folderspan_test",
                    inputSchema = buildJsonObject {
                        put("type", "object")
                        put("additionalProperties", false)
                    },
                ),
                scope = McpTokenScope.FilesRead,
                handler = { buildJsonObject { put("ok", true) } },
            ),
            McpRegisteredTool(
                definition = McpToolDefinition(
                    name = "folderspan_secret_failure",
                    inputSchema = buildJsonObject {
                        put("type", "object")
                        put("additionalProperties", false)
                    },
                ),
                scope = McpTokenScope.FilesRead,
                handler = { error("password=must-not-leak") },
            ),
        )
    )
    private var now = 1_000L
    private val handler = McpHttpRequestHandler(
        tokenRepository = repository,
        transport = RawMcpStreamableHttpTransport(registry, "test"),
        securityPolicy = McpHttpSecurityPolicy(
            allowedHostProvider = McpAllowedHostProvider { setOf("192.168.1.20") },
        ),
        sessions = McpHttpSessionStore { now },
    )

    @AfterTest
    fun closeDriver() {
        driver.close()
    }

    @Test
    fun authenticationHostOriginMethodsAndRequestLimitAreEnforced() = runTest {
        val token = repository.create("test", setOf(McpTokenScope.FilesRead)).token

        val missing = handler.handle(request("POST", "/mcp/stateless", null, "{}"))
        assertEquals(401, missing.statusCode)
        assertTrue(missing.header("WWW-Authenticate")?.startsWith("Bearer") == true)
        assertEquals(
            "Bearer token is required",
            Json.parseToJsonElement(missing.bodyText()).jsonObject["error"]?.jsonPrimitive?.content,
        )
        assertEquals(401, handler.handle(request("POST", "/mcp/stateless", "fmcp_invalid_token", "{}")).statusCode)

        val wrongHost = handler.handle(request("POST", "/mcp/stateless", token, "{}", host = "attacker.example"))
        assertEquals(403, wrongHost.statusCode)
        val wrongOrigin = handler.handle(
            request("POST", "/mcp/stateless", token, "{}", origin = "https://attacker.example")
        )
        assertEquals(403, wrongOrigin.statusCode)

        val method = handler.handle(request("GET", "/mcp/stateless", token, null))
        assertEquals(405, method.statusCode)
        assertEquals("POST", method.header("Allow"))

        val oversized = handler.handle(
            request(
                method = "POST",
                path = "/mcp/stateless",
                token = token,
                body = "x".repeat(McpHttpRequestHandler.MAX_REQUEST_BODY_BYTES + 1),
            )
        )
        assertEquals(413, oversized.statusCode)

        repository.setEnabled(repository.list().single().lookupId, false)
        assertEquals(401, handler.handle(request("POST", "/mcp/stateless", token, "{}")).statusCode)
    }

    @Test
    fun scopesFilterToolDiscoveryAndToolFailuresDoNotLeakSecrets() = runTest {
        val restricted = repository.create("restricted", setOf(McpTokenScope.BookmarksRead)).token
        val restrictedList = handler.handle(request("POST", "/mcp/stateless", restricted, toolsListBody()))
        assertEquals(200, restrictedList.statusCode)
        assertFalse(restrictedList.bodyText().contains("folderspan_test"))

        val denied = handler.handle(
            request("POST", "/mcp/stateless", restricted, toolCallBody("folderspan_test")),
        )
        assertTrue(denied.bodyText().contains("permission_denied"))

        val allowed = repository.create("allowed", setOf(McpTokenScope.FilesRead)).token
        val failed = handler.handle(
            request("POST", "/mcp/stateless", allowed, toolCallBody("folderspan_secret_failure")),
        )
        assertTrue(failed.bodyText().contains("internal_error"))
        assertFalse(failed.bodyText().contains("must-not-leak"))
    }

    @Test
    fun callerIdentityIsBoundToTheRequestAndRevalidatedBetweenBatchItems() = runTest {
        val scopes = setOf(McpTokenScope.FilesRead)
        val first = repository.create("first", scopes)
        val second = repository.create("second", scopes)
        val invoked = mutableListOf<String>()
        registry.register(
            McpRegisteredTool(
                definition = McpToolDefinition(
                    name = "folderspan_observe",
                    inputSchema = buildJsonObject { put("type", "object") },
                ),
                scope = McpTokenScope.FilesRead,
            ) {
                invoked += lookupId
                if (lookupId == first.record.lookupId) repository.setEnabled(lookupId, false)
                buildJsonObject { put("ok", true) }
            },
        )
        val call = toolCallBody("folderspan_observe")
        val batch = handler.handle(request("POST", "/mcp/stateless", first.token, "[$call,$call]"))
        assertTrue(batch.bodyText().contains("permission_denied"))
        assertFalse(batch.bodyText().contains(first.record.lookupId))
        assertEquals(401, handler.handle(request("POST", "/mcp/stateless", first.token, call)).statusCode)
        val initial = handler.handle(request("POST", "/mcp", second.token, initializeBody()))
        val id = assertNotNull(initial.header(MCP_HEADER_SESSION_ID))
        handler.handle(request("POST", "/mcp", second.token, """{"jsonrpc":"2.0","method":"notifications/initialized"}""", id))
        assertTrue(handler.handle(request("POST", "/mcp", second.token, call, id)).bodyText().contains("ok"))
        repository.setScopes(second.record.lookupId, setOf(McpTokenScope.BookmarksRead))
        assertFalse(handler.handle(request("POST", "/mcp", second.token, toolsListBody(), id)).bodyText().contains("folderspan_observe"))
        assertTrue(handler.handle(request("POST", "/mcp", second.token, call, id)).bodyText().contains("permission_denied"))
        repository.rotate(second.record.lookupId)
        assertEquals(401, handler.handle(request("POST", "/mcp", second.token, call, id)).statusCode)
        assertEquals(listOf(first.record.lookupId, second.record.lookupId), invoked)
    }

    @Test
    fun statelessAndStatefulLifecycleReturnProtocolHeadersAndDeleteSessions() = runTest {
        val token = repository.create("test", setOf(McpTokenScope.FilesRead)).token
        val initialize = initializeBody()

        val stateless = handler.handle(request("POST", "/mcp/stateless", token, initialize))
        assertEquals(200, stateless.statusCode)
        assertEquals("application/json; charset=utf-8", stateless.header("Content-Type"))
        assertEquals(MCP_PROTOCOL_VERSION_2025_11_25, stateless.header(MCP_HEADER_PROTOCOL_VERSION))
        assertNull(stateless.header(MCP_HEADER_SESSION_ID))

        val initialized = handler.handle(request("POST", "/mcp", token, initialize))
        assertEquals(200, initialized.statusCode)
        val sessionId = assertNotNull(initialized.header(MCP_HEADER_SESSION_ID))
        assertEquals(MCP_PROTOCOL_VERSION_2025_11_25, initialized.header(MCP_HEADER_PROTOCOL_VERSION))

        assertEquals(400, handler.handle(request("GET", "/mcp", token, null, sessionId)).statusCode)
        val beforeNotification = handler.handle(
            request("POST", "/mcp", token, toolsListBody(), sessionId = sessionId)
        )
        assertEquals(200, beforeNotification.statusCode)
        assertTrue(beforeNotification.bodyText().contains("-32600"))

        val notification = handler.handle(
            request(
                "POST",
                "/mcp",
                token,
                """{"jsonrpc":"2.0","method":"notifications/initialized"}""",
                sessionId,
            )
        )
        assertEquals(202, notification.statusCode)

        val list = handler.handle(request("POST", "/mcp", token, toolsListBody(), sessionId = sessionId))
        assertEquals(200, list.statusCode)
        assertTrue(list.bodyText().contains("folderspan_test"))

        val sse = handler.handle(request("GET", "/mcp", token, null, sessionId = sessionId))
        assertEquals(200, sse.statusCode)
        assertEquals("text/event-stream", sse.header("Content-Type"))
        assertTrue(sse.body is LinkShareHttpResponseBody.Stream)

        val deleted = handler.handle(request("DELETE", "/mcp", token, null, sessionId = sessionId))
        assertEquals(200, deleted.statusCode)
        assertEquals(404, handler.handle(request("GET", "/mcp", token, null, sessionId = sessionId)).statusCode)
    }

    @Test
    fun malformedStatefulRequestDoesNotAllocateReusableSession() = runTest {
        val token = repository.create("test", setOf(McpTokenScope.FilesRead)).token
        val malformed = handler.handle(request("POST", "/mcp", token, "{"))

        assertEquals(200, malformed.statusCode)
        assertNull(malformed.header(MCP_HEADER_SESSION_ID))
        assertTrue(malformed.bodyText().contains("-32700"))
    }

    @Test
    fun sseRechecksPermissionsAndStopsOnExpiryDisableOrRotation() = runTest {
        val credential = repository.create("stream", setOf(McpTokenScope.FilesRead))
        val token = credential.token
        val lookupId = credential.record.lookupId
        val id = handler.openSession(token)
        suspend fun get() = handler.handle(request("GET", "/mcp", token, null, id))
        val stream = McpEventStream(this, get())
        assertEquals(409, get().statusCode)
        repository.setScopes(lookupId, setOf(McpTokenScope.BookmarksRead))
        awaitSseTick()
        stream.assertNotifications(1)
        repository.setScopes(lookupId, setOf(McpTokenScope.FavoritesRead))
        awaitSseTick()
        stream.assertNotifications(1)
        stream.job.cancelAndJoin()
        val reconnected = McpEventStream(this, get())
        now += McpHttpSessionStore.SESSION_IDLE_TIMEOUT_MS + 1
        awaitSseTick()
        assertTrue(reconnected.job.isCompleted)
        assertEquals(404, get().statusCode)

        val newId = handler.openSession(token)
        val disabled = McpEventStream(this, handler.handle(request("GET", "/mcp", token, null, newId)))
        repository.setEnabled(lookupId, false)
        awaitSseTick()
        assertTrue(disabled.job.isCompleted)
        repository.setEnabled(lookupId, true)
        val rotated = McpEventStream(this, handler.handle(request("GET", "/mcp", token, null, newId)))
        repository.rotate(lookupId)
        awaitSseTick()
        assertTrue(rotated.job.isCompleted)
    }
}

internal class McpEventStream(scope: CoroutineScope, response: LinkShareHttpResponse) : LinkShareHttpResponseBodyWriter {
    private val data = StringBuilder()
    val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        (response.body as LinkShareHttpResponseBody.Stream).writer.invoke(this@McpEventStream)
    }

    override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
        data.append(bytes.decodeToString(offset, offset + length))
    }

    override suspend fun flush() = Unit

    fun assertNotifications(count: Int) {
        val notification = """data: {"jsonrpc":"2.0","method":"notifications/tools/list_changed"}"""
        assertEquals(List(count) { notification }, data.lines().filter { it.isNotBlank() && !it.startsWith(":") })
    }
}

internal suspend fun awaitSseTick() = delay(McpHttpRequestHandler.SSE_KEEPALIVE_SECONDS * 1_000L + 1)

internal suspend fun McpHttpRequestHandler.openSession(
    token: String,
    version: String = MCP_PROTOCOL_VERSION_2025_11_25,
): String {
    val response = handle(request("POST", "/mcp", token, initializeBody(version)))
    assertEquals(version, response.header(MCP_HEADER_PROTOCOL_VERSION))
    assertTrue(response.bodyText().contains("\"listChanged\":true"))
    val id = assertNotNull(response.header(MCP_HEADER_SESSION_ID))
    val initialized = """{"jsonrpc":"2.0","method":"notifications/initialized"}"""
    assertEquals(202, handle(request("POST", "/mcp", token, initialized, id)).statusCode)
    return id
}

internal fun request(
    method: String,
    path: String,
    token: String?,
    body: String?,
    sessionId: String? = null,
    host: String = "192.168.1.20:52137",
    origin: String? = null,
    protocolVersion: String? = null,
): LinkShareHttpRequest {
    val headers = buildMap<String, List<String>> {
        put("Host", listOf(host))
        token?.let { put("Authorization", listOf("Bearer $it")) }
        body?.let { put("Content-Type", listOf("application/json")) }
        sessionId?.let { put(MCP_HEADER_SESSION_ID, listOf(it)) }
        protocolVersion?.let { put(MCP_HEADER_PROTOCOL_VERSION, listOf(it)) }
        origin?.let { put("Origin", listOf(it)) }
    }
    return LinkShareHttpRequest.from(
        method = method,
        rawUri = path,
        headers = headers,
        body = body?.encodeToByteArray()?.let { bytes -> LinkShareHttpRequestBody.Bytes(bytes) }
            ?: LinkShareHttpRequestBody.Empty,
    )
}

internal fun initializeBody(version: String = MCP_PROTOCOL_VERSION_2025_11_25): String =
    """
    {
      "jsonrpc":"2.0",
      "id":1,
      "method":"initialize",
      "params":{
        "protocolVersion":"$version",
        "capabilities":{},
        "clientInfo":{"name":"test","version":"1"}
      }
    }
    """.trimIndent()

internal fun toolsListBody(): String =
    """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}"""

internal fun toolCallBody(name: String): String =
    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"$name","arguments":{}}}"""

internal fun LinkShareHttpResponse.bodyText(): String =
    ((body as? LinkShareHttpResponseBody.Bytes)?.bytes ?: byteArrayOf()).decodeToString()
