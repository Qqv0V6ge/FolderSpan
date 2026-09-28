package com.folderspan.service.mcp.http

import com.folderspan.service.webui.WebUiConnection
import com.folderspan.service.webui.WebUiCommandException
import com.folderspan.service.webui.WebUiRuntimeAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.io.ByteArrayOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import com.folderspan.service.webui.WEB_UI_WEBSOCKET_PROTOCOL
import com.folderspan.service.webui.WEB_UI_PROTOCOL_VERSION
import com.folderspan.service.webui.WEB_UI_SESSION_PATH
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.serialization.json.Json
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequestBody
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBody
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBodyWriter
import com.folderspan.service.mcp.McpServerSettings
import com.folderspan.service.mcp.McpServerSettingsStore
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.automation.McpNetworkFacade
import com.folderspan.service.mcp.automation.McpTaskDto
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.automation.McpTaskFacade
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.service.data.ListRequest
import com.folderspan.service.path.DevicePathClient
import com.folderspan.service.mcp.file.DeviceFileEndpointGateway
import kotlinx.coroutines.flow.flowOf
import com.folderspan.service.mcp.file.FileContentReader
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.file.FileEndpointGateway
import com.folderspan.service.mcp.file.FileEndpointEntry
import com.folderspan.service.mcp.file.FileEndpointDirectory
import com.folderspan.service.mcp.file.asEndpointDirectory
import com.folderspan.service.mcp.file.FileEndpointTreeSummary
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileGatewayTransferCoordinator
import com.folderspan.service.mcp.file.LocalFileEndpointGateway
import com.folderspan.service.webui.MapWebUiDocumentRoot
import com.folderspan.service.webui.WebUiLoginResponse
import com.folderspan.service.webui.WEB_UI_SESSION_HEADER
import com.folderspan.service.webui.WEB_UI_COOKIE_NAME
import com.folderspan.service.webui.WEB_UI_PLACEHOLDER_INDEX_HTML
import com.folderspan.service.webui.WebUiCredentialStore
import com.folderspan.service.webui.WebUiEnvelope
import com.folderspan.service.webui.WebUiEnvelopeKind
import com.folderspan.service.webui.WebUiFacade
import com.folderspan.service.webui.WebUiDeviceController
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.WebUiMode
import com.folderspan.ui.state.main.NotificationState
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.cancel
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.BeforeTest
import com.folderspan.service.webui.WebUiHttpService
import com.folderspan.service.webui.WebUiIntent
import com.folderspan.service.webui.WebUiIntentType
import com.folderspan.service.webui.WebUiRequestHandler
import com.folderspan.service.webui.WebUiSecurityPolicy
import com.folderspan.service.webui.WebUiSessionStore
import com.folderspan.service.webui.WebUiStaticFile
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.ui.state.main.TestTaskFailureResultStore
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.URL
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.assertIs

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WebUiHttpProtocolJvmTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val database = createMcpHttpTestDatabase(driver)
    private var service: WebUiHttpService? = null
    private lateinit var deviceState: DeviceState
    private val environments = mutableListOf<Env>()

    @BeforeTest
    fun setupDevices() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        SettingsUtils.init(MapSettings())
        startKoin { modules(module {
            single<FolderSpanDatabase> { database }
            single { NotificationState() }
        }) }
        WebUiAttachment.mode = WebUiMode.Attached
        try {
            deviceState = DeviceState()
        } finally {
            WebUiAttachment.reset()
        }
    }

    @AfterTest
    fun cleanup() {
        kotlinx.coroutines.runBlocking { environments.forEach { it.close() } }
        service?.let { current ->
            kotlinx.coroutines.runBlocking { current.stop() }
        }
        kotlinx.coroutines.runBlocking { deviceState.stop() }
        WebUiAttachment.reset()
        stopKoin()
        Dispatchers.resetMain()
        driver.close()
    }

    @Test
    fun attachedDiscoveryWaitsForLogin() = runTest {
        WebUiAttachment.mode = WebUiMode.Attached
        deviceState.scanner(listOf("127.0.0.1"), 12040)
        assertTrue(deviceState.socketDevices.isEmpty())
        assertFalse(deviceState.loadingDevices.value)
    }

    @Test
    fun listenerServesRootBootstrapAndRejectsMissingAssets() = runTest {
        val env = createEnv()
        val current = WebUiHttpService(env.handler).also { service = it }
        val occupied = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val blocked = current.start(occupied.localPort)
        assertFalse(blocked.running)
        assertEquals("port_in_use", blocked.errorCode)
        occupied.close()

        val port = freePort()
        val status = current.start(port)
        assertTrue(status.running, status.errorMessage)
        assertTrue(status.endpoints.any { endpoint -> endpoint.scheme == "https" })
        val httpsIndex = status.endpoints.indexOfFirst { endpoint -> endpoint.scheme == "https" }
        val httpIndex = status.endpoints.indexOfFirst { endpoint -> endpoint.scheme == "http" }
        assertTrue(httpsIndex in 0 until httpIndex)

        val root = httpGet("http://127.0.0.1:$port/")
        assertEquals(200, root.status)
        assertTrue(root.body.contains("FolderSpan"))
        val bootstrap = httpGet("http://127.0.0.1:$port/api/web-ui/bootstrap")
        assertEquals(200, bootstrap.status)
        assertTrue(bootstrap.body.contains("\"mode\":\"attached\""))
        assertEquals(404, httpGet("http://127.0.0.1:$port/missing-asset.js").status)

        current.stop()
        val stopped = runCatching { httpGet("http://127.0.0.1:$port/") }.exceptionOrNull()
        assertTrue(stopped is ConnectException || stopped is SocketException, stopped?.toString())
    }

    @Test
    fun loginOriginHostAndSessionsMatchTheContract() = runTest {
        val env = createEnv()
        val secret = env.secret
        val lanOrigin = "http://192.168.1.10:12043"
        val loopOrigin = "http://127.0.0.1:12043"

        val failed = env.handle(loginRequest("fmcp_not_a_web_ui_token", loopOrigin))
        assertEquals(401, failed.statusCode)

        val wrong = env.handle(loginRequest("wrong-secret", loopOrigin))
        assertEquals(401, wrong.statusCode)

        val foreign = env.handle(loginRequest(secret, "https://independent.example"))
        assertEquals(200, foreign.statusCode)

        val badHost = env.handle(
            loginRequest(secret, loopOrigin, host = "evil.example"),
        )
        assertEquals(403, badHost.statusCode)

        val lanOk = env.handle(loginRequest(secret, lanOrigin, host = "192.168.1.10:12043"))
        assertEquals(200, lanOk.statusCode)

        repeat(14) {
            val extra = env.handle(loginRequest(secret, loopOrigin))
            assertEquals(200, extra.statusCode)
        }
        val overflow = env.handle(loginRequest(secret, loopOrigin))
        assertEquals(429, overflow.statusCode)
    }

    @Test
    fun corsUsesExplicitTokensAndPreflightDoesNotAuthorizeOrMutate(): Unit = runTest {
        val env = createEnv()
        val login = env.handle(loginRequest(env.secret, "https://independent.example"))
        val token = sessionToken(login)
        assertEquals("*", login.headers.first { it.name == "Access-Control-Allow-Origin" }.value)
        assertTrue(login.headers.none { it.name.equals("Access-Control-Allow-Credentials", true) })
        val cookieHeaders = mapOf(
            "host" to listOf("127.0.0.1:12043"), "origin" to listOf("https://independent.example"),
            "cookie" to listOf("$WEB_UI_COOKIE_NAME=$token"),
        )
        for (path in listOf("/api/web-ui/logout", "/api/web-ui/session", "/api/web-ui/files?path=/&protocol=Local")) {
            val rejected = env.handle(LinkShareHttpRequest.from(
                method = if (path.endsWith("logout")) "POST" else "GET", rawUri = path, headers = cookieHeaders,
            ))
            assertEquals(if (path.endsWith("session")) 426 else 401, rejected.statusCode)
            assertEquals("*", rejected.headers.first { it.name == "Access-Control-Allow-Origin" }.value)
        }
        val preflight = LinkShareHttpRequest.from(
            method = "OPTIONS", rawUri = "/api/web-ui/files", headers = cookieHeaders + mapOf(
                "access-control-request-method" to listOf("PUT"),
                "access-control-request-headers" to listOf("content-type, $WEB_UI_SESSION_HEADER"),
            ),
        )
        assertEquals(204, env.handle(preflight).statusCode)
        assertEquals(403, env.handle(preflight.copy(headers = preflight.headers +
            ("access-control-request-headers" to listOf("authorization")))).statusCode)
        assertEquals(200, env.handle(sessionGet(token)).statusCode)
        assertEquals(200, env.handle(logoutRequest(token)).statusCode)
        assertEquals(401, env.handle(sessionGet(token)).statusCode)
        assertEquals(403, env.handle(LinkShareHttpRequest.from(
            method = "GET", rawUri = "/api/web-ui/bootstrap",
            headers = cookieHeaders + ("origin" to listOf("null")),
        )).statusCode)
    }

    @Test
    fun legacyHttpCommandsAreRejectedWithoutWriting() = runTest {
        val env = createEnv()
        val token = sessionToken(env.handle(loginRequest(env.secret, "https://independent.example")))
        val directory = Files.createTempDirectory("web-ui-no-http-write")
        try {
            val response = env.handler.handle(intentRequest(token, WebUiIntent(
                type = WebUiIntentType.CreateFile, name = directory.resolve("forbidden.txt").toString(),
            )))
            assertEquals(426, response.statusCode)
            assertFalse(Files.exists(directory.resolve("forbidden.txt")))
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test
    fun twoSessionsShareTasksAndKeepIsolatedNavigation() = runTest {
        val env = createEnv()
        val directory = Files.createTempDirectory("web-ui-protocol-")
        val payload = directory.resolve("payload.bin")
        Files.write(payload, ByteArray(2 * 1024 * 1024) { index -> (index % 251).toByte() })
        val secret = env.secret

        val firstLogin = env.handle(loginRequest(secret, "http://127.0.0.1:12043"))
        val secondLogin = env.handle(loginRequest(secret, "http://127.0.0.1:12043"))
        val firstToken = sessionToken(firstLogin)
        val secondToken = sessionToken(secondLogin)
        assertNotEquals(firstToken, secondToken)

        env.handle(
            intentRequest(
                firstToken,
                WebUiIntent(type = WebUiIntentType.Navigate, path = directory.toString(), protocol = "Local"),
            ),
        )
        env.handle(
            intentRequest(
                secondToken,
                WebUiIntent(type = WebUiIntentType.Navigate, path = directory.toString(), protocol = "Local"),
            ),
        )

        val created = env.handle(
            intentRequest(
                firstToken,
                WebUiIntent(type = WebUiIntentType.CreateFile, name = "session-a.txt", path = directory.toString()),
            ),
        )
        assertEquals(200, created.statusCode)
        val firstSnapshot = ProtoBufCodec.decode<WebUiEnvelope>(created.bodyBytes()).snapshot
        assertEquals(directory.toString(), firstSnapshot.currentPath)

        env.handle(
            intentRequest(
                secondToken,
                WebUiIntent(type = WebUiIntentType.Navigate, path = payload.parent.toString(), protocol = "Local"),
            ),
        )
        val secondSnapshot = ProtoBufCodec.decode<WebUiEnvelope>(
            env.handle(sessionGet(secondToken)).bodyBytes(),
        ).snapshot
        assertNotEquals(firstSnapshot.sessionId, secondSnapshot.sessionId)

        env.handle(logoutRequest(firstToken))
        val afterLogout = env.handle(
            intentRequest(
                firstToken,
                WebUiIntent(type = WebUiIntentType.CreateFile, name = "after-logout.txt", path = directory.toString()),
            ),
        )
        assertEquals(401, afterLogout.statusCode)
        assertFalse(Files.exists(directory.resolve("after-logout.txt")))

        val ranged = env.handle(
            fileGet(secondToken, payload.toString(), range = "bytes=0-1023"),
        )
        assertEquals(206, ranged.statusCode)
        val rangedBytes = ranged.collectStream()
        assertEquals(1024, rangedBytes.size)
        assertEquals(payload.toFile().readBytes().copyOfRange(0, 1024).toList(), rangedBytes.toList())
    }

    @Test
    fun deviceSnapshotsAndDecisionsAreSharedAndDoNotExposeCredentials() = runTest {
        val env = createEnv()
        val device = SocketDevice("peer", "Peer", "/", "192.168.1.20", type = DeviceType.JVM,
            connectType = ConnectType.Loading, token = "private-device-token", shareConnectNonce = "private-share-nonce")
        deviceState.socketDevices.add(device)
        deviceState.connectionRequest[device.id] = DeviceConnectType.WAITING to 123L
        val first = sessionToken(env.handle(loginRequest(env.secret, "http://127.0.0.1:12043")))
        val second = sessionToken(env.handle(loginRequest(env.secret, "http://127.0.0.1:12043")))
        val initial = env.handle(sessionGet(second)).bodyBytes()
        val devices = ProtoBufCodec.decode<WebUiEnvelope>(initial).snapshot.devices
        assertEquals("peer", devices.discovered.single().id)
        assertEquals("", devices.discovered.single().token)
        assertEquals("", devices.discovered.single().shareConnectNonce)
        assertFalse(initial.decodeToString().contains("private-device-token"))
        assertFalse(initial.decodeToString().contains("private-share-nonce"))
        val roleId = devices.roles.last().id
        database.deviceConnectQueries.upsert("peer", DeviceConnectType.AUTO_CONNECT, DeviceCategory.SERVER, devices.roles.first().id)
        val decision = WebUiIntent(type = WebUiIntentType.DecideDeviceRequest, deviceId = "peer",
            deviceDecision = DeviceConnectType.APPROVED.name, requestedAt = 123L, roleId = roleId)
        assertEquals(401, env.handle(intentRequest("invalid-session", decision)).statusCode)
        assertEquals(400, env.handle(intentRequest(first, decision.copy(requestedAt = 122L))).statusCode)
        assertEquals(400, env.handle(intentRequest(first, decision.copy(roleId = -1L))).statusCode)
        assertEquals(DeviceConnectType.WAITING, deviceState.connectionRequest["peer"]?.first)
        val approved = env.handle(intentRequest(first, decision))
        assertEquals(200, approved.statusCode, ProtoBufCodec.decode<WebUiEnvelope>(approved.bodyBytes()).error.message)
        assertEquals(DeviceConnectType.APPROVED, deviceState.connectionRequest["peer"]?.first)
        assertEquals(roleId, database.deviceConnectQueries.queryByIdAndCategory("peer", DeviceCategory.SERVER).executeAsOne().roleId)
        val after = ProtoBufCodec.decode<WebUiEnvelope>(env.handle(sessionGet(second)).bodyBytes()).snapshot.devices
        assertTrue(after.requests.isEmpty())
        assertEquals(400, env.handle(intentRequest(first, decision)).statusCode)
        assertEquals(200, env.handle(intentRequest(first,
            WebUiIntent(type = WebUiIntentType.DisconnectDevice, deviceId = "peer"))).statusCode)
        val disconnected = ProtoBufCodec.decode<WebUiEnvelope>(env.handle(sessionGet(second)).bodyBytes()).snapshot.devices
        assertEquals(ConnectType.UnConnect, disconnected.discovered.single().connectType)
    }

    @Test
    fun deviceCommandsValidateTargetsAndRejectWithoutRequiringARole() = runTest {
        val env = createEnv()
        val session = sessionToken(env.handle(loginRequest(env.secret, "http://127.0.0.1:12043")))
        val connect = WebUiIntent(type = WebUiIntentType.ConnectDevice, deviceId = "missing")
        assertEquals(400, env.handle(intentRequest(session, connect)).statusCode)
        assertEquals(400, env.handle(intentRequest(session, connect.copy(deviceHost = "127.0.0.1", devicePort = 65536))).statusCode)
        assertEquals(400, env.handle(intentRequest(session, connect.copy(deviceHost = "https://example.com/path", devicePort = 12040))).statusCode)
        val device = SocketDevice("peer", "Peer", "/", type = DeviceType.JVM)
        deviceState.socketDevices.add(device)
        deviceState.connectionRequest[device.id] = DeviceConnectType.WAITING to 456L
        val reject = WebUiIntent(type = WebUiIntentType.DecideDeviceRequest, deviceId = "peer",
            deviceDecision = DeviceConnectType.REJECTED.name, requestedAt = 456L)
        val rejected = env.handle(intentRequest(session, reject))
        assertEquals(200, rejected.statusCode, ProtoBufCodec.decode<WebUiEnvelope>(rejected.bodyBytes()).error.message)
        assertEquals(DeviceConnectType.REJECTED, deviceState.connectionRequest["peer"]?.first)
    }

    @Test
    fun deviceRootsAndListingUseRuntimeConnectionAndMutationsKeepTheirEndpoint() = runTest {
        val env = createEnv()
        val peer = SocketDevice("remote", "Remote", "/", type = DeviceType.JVM, connectType = ConnectType.Connect)
        deviceState.socketDevices.add(peer)
        val remoteFile = FileSimpleInfo.pathFileSimpleInfo("/remote/docs").withCopy(
            name = "docs", isDirectory = true, protocol = FileProtocol.Device, protocolId = peer.id,
        )
        val paths = object : DevicePathClient {
            override suspend fun getRootPaths(requestId: String?, batchId: String?) = Result.success(listOf(PathInfo("/remote", 0L, 0L)))
            override suspend fun listPath(request: ListRequest, requestId: String?, batchId: String?) = Result.success(listOf(remoteFile))
            override fun traversePath(path: String, requestId: String?, batchId: String?) = flowOf(Result.success(listOf(remoteFile)))
            override suspend fun exists(path: String) = error("unused")
            override suspend fun createDirectory(path: String) = error("unused")
            override suspend fun deleteDirectory(path: String) = error("unused")
        }
        deviceState.devices.add(peer.toDevice(pathClient = paths))
        val session = sessionToken(env.handle(loginRequest(env.secret, "http://127.0.0.1:12043")))
        val roots = env.handle(intentRequest(session, WebUiIntent(type = WebUiIntentType.DeviceRoots, deviceId = peer.id)))
        assertEquals(200, roots.statusCode)
        assertEquals("/remote", ProtoBufCodec.decode<WebUiEnvelope>(roots.bodyBytes()).snapshot.endpointRoots.single().path)
        val listing = env.handle(intentRequest(session, WebUiIntent(
            type = WebUiIntentType.List, path = "/remote", protocol = "Device", sourceId = peer.id,
        )))
        val snapshot = ProtoBufCodec.decode<WebUiEnvelope>(listing.bodyBytes()).snapshot
        assertEquals(listOf("docs"), snapshot.files.map { it.name })
        assertEquals(peer.id, snapshot.files.single().protocolId)
        val copy = env.handle(intentRequest(session, WebUiIntent(
            type = WebUiIntentType.Copy, sources = listOf("/remote/docs"), protocol = "Device", sourceId = peer.id,
            targetPath = "/tmp/web-ui-copy-target", targetProtocol = "Local", targetSourceId = "",
        )))
        assertEquals(200, copy.statusCode)
        val copySnapshot = ProtoBufCodec.decode<WebUiEnvelope>(copy.bodyBytes()).snapshot
        val task = WebUiFacade.json.decodeFromString<List<McpTaskDto>>(copySnapshot.tasksJson).single()
        val target = WebUiFacade.json.decodeFromString<FileLocator>(task.values.getValue("mcpTarget"))
        assertEquals(FileProtocol.Local, target.endpoint.protocol)
        assertEquals("", target.endpoint.sourceId)
        val source = WebUiFacade.json.decodeFromString<List<FileLocator>>(task.values.getValue("mcpSources")).single()
        assertEquals(FileProtocol.Device, source.endpoint.protocol)
        assertEquals(peer.id, source.endpoint.sourceId)
        val directory = Files.createTempDirectory("web-ui-endpoint-")
        try {
            val localTarget = directory.resolve("local.txt")
            // Current navigation is Device, but the explicit Local operation must stay Local.
            val created = env.handle(intentRequest(session, WebUiIntent(
                type = WebUiIntentType.CreateFile, name = localTarget.toString(), protocol = "Local",
            )))
            assertEquals(200, created.statusCode)
            assertTrue(Files.exists(localTarget))
            Files.delete(localTarget)
            val unavailable = env.handle(intentRequest(session, WebUiIntent(
                type = WebUiIntentType.CreateFile, name = localTarget.toString(), protocol = "Device", sourceId = "missing",
            )))
            assertEquals(400, unavailable.statusCode)
            val invalidProtocol = env.handle(intentRequest(session, WebUiIntent(
                type = WebUiIntentType.CreateFile, name = localTarget.toString(), protocol = "Unknown",
            )))
            assertEquals(400, invalidProtocol.statusCode)
            assertFalse(Files.exists(localTarget))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun productionClientCorrelatesCommandsAndReceivesPushWithoutPolling() = runBlocking {
        val changes = MutableSharedFlow<List<String>>(extraBufferCapacity = 4)
        val env = createEnv(changes)
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val port = env.start()
        val pushed = CompletableDeferred<Set<String>>()
        var snapshots = 0
        val baselines = MutableStateFlow(0)
        var pageId = ""
        var connected = false
        val connection = WebUiConnection(
            WebUiRuntimeAddress.parse("127.0.0.1:$port"), token,
            applySnapshot = {
                snapshots++
                pageId = it.sessionId
                if (it.populatedDomains.size == 7) baselines.value++
            }, invalidate = { pushed.complete(it) },
            onConnection = { connected = it }, onExpired = { error("unexpected expiration") }, onError = {},
        )
        val job = launch(Dispatchers.Default) { connection.run() }
        val directory = Files.createTempDirectory("webui-live-client")
        try {
            withTimeout(10_000) { connection.ready.await() }
            assertTrue(connected)
            assertEquals(1, snapshots)
            val names = listOf("one", "two", "three", "four", "five", "six", "seven", "eight")
            val replies = names.map { name -> async {
                connection.command(WebUiIntent(type = WebUiIntentType.CreateFile, name = directory.resolve(name).toString()))
            } }.awaitAll()
            assertEquals(names.size, replies.map { it.requestId }.toSet().size)
            names.forEach { assertTrue(Files.exists(directory.resolve(it))) }
            assertEquals(1, baselines.value, "A legal burst must not disconnect the client")
            val copied = connection.command(WebUiIntent(
                type = WebUiIntentType.Copy, sources = listOf(directory.resolve("one").toString()),
                targetPath = directory.resolve("copy").toString(),
            ))
            assertTrue(copied.taskKey > 0)
            assertTrue(env.tasks.snapshotTasks().any { it.key == copied.taskKey })
            changes.emit(listOf("tasks", "devices"))
            assertEquals(setOf("tasks", "devices"), withTimeout(10_000) { pushed.await() })
            // Invalidation is pushed independently; there is no periodic snapshot request.
            assertEquals(names.size + 2, snapshots)
            val settingsOnly = connection.command(WebUiIntent(domains = listOf("settings")))
            assertEquals(listOf("settings"), settingsOnly.snapshot.populatedDomains)
            assertEquals("[]", settingsOnly.snapshot.tasksJson)
            assertTrue(settingsOnly.snapshot.files.isEmpty())
            val beforeQuery = snapshots
            val roots = connection.command(WebUiIntent(type = WebUiIntentType.FileRoots))
            assertFalse(roots.snapshotIncluded)
            assertTrue(Json.decodeFromString<List<PathInfo>>(roots.resultJson).isNotEmpty())
            assertEquals(beforeQuery, snapshots, "A query result must not clear shared state")
            val unknown = runCatching { connection.command(WebUiIntent(type = "unknown-command")) }
            val failure = assertIs<WebUiCommandException>(unknown.exceptionOrNull())
            assertEquals("invalid_argument", failure.code)
            assertTrue(failure.requestId.isNotBlank())
            connection.checkConnection()
            WebUiTestPeer(port, token, pageId).use {
                withTimeout(10_000) { baselines.first { it >= 2 } }
                assertEquals(WebUiEnvelopeKind.Result, connection.command(WebUiIntent(domains = listOf("settings"))).kind)
                assertEquals(1, env.tasks.snapshotTasks().count { it.key == copied.taskKey })
            }
        } finally {
            job.cancelAndJoin()
            assertFalse(connected)
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun fileQueriesAreExplicitPagedAndDoNotChangePageNavigation() = runBlocking {
        val env = createEnv()
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val directory = Files.createTempDirectory("webui-file-queries")
        try {
            val names = (1..130).map { "file-${it.toString().padStart(3, '0')}.txt" }
            names.forEach { Files.writeString(directory.resolve(it), it) }
            WebUiTestPeer(env.start(), token).use { peer ->
                val originalPath = peer.initial.snapshot.currentPath
                val intent = WebUiIntent(type = WebUiIntentType.QueryFiles, path = directory.toString())
                val first = peer.command(intent)
                assertFalse(first.snapshotIncluded)
                val firstFiles = Json.decodeFromString<List<FileSimpleInfo>>(first.resultJson)
                assertEquals(100, firstFiles.size)
                assertTrue(first.cursor.isNotEmpty())
                val second = peer.command(intent.copy(cursor = first.cursor))
                val secondFiles = Json.decodeFromString<List<FileSimpleInfo>>(second.resultJson)
                assertEquals(30, secondFiles.size)
                assertEquals("", second.cursor)
                assertEquals(names.toSet(), (firstFiles + secondFiles).map { it.name }.toSet())
                val info = peer.command(WebUiIntent(type = WebUiIntentType.FileInfo, path = directory.resolve(names.last()).toString()))
                assertEquals(names.last(), Json.decodeFromString<FileSimpleInfo>(info.resultJson).name)
                val details = peer.command(WebUiIntent(type = WebUiIntentType.FileDetails, path = directory.resolve(names.last()).toString()))
                val actualDetails = Json.decodeFromString<FileInfo>(details.resultJson)
                val expectedDetails = LocalFileEndpointGateway().details(directory.resolve(names.last()).toString()).getOrThrow()
                assertEquals(expectedDetails, actualDetails)
                val existing = peer.command(WebUiIntent(type = WebUiIntentType.CreateFile, path = directory.toString(), name = names.last()))
                assertEquals("conflict", existing.error.code)
                assertEquals(names.last(), Files.readString(directory.resolve(names.last())))
                val created = peer.command(WebUiIntent(type = WebUiIntentType.CreateFile, path = directory.toString(), name = "explicit.txt"))
                assertEquals(WebUiEnvelopeKind.Result, created.kind)
                assertTrue(Files.exists(directory.resolve("explicit.txt")))
                val renamed = peer.command(WebUiIntent(type = WebUiIntentType.Rename, path = directory.toString(), oldName = "explicit.txt", name = "renamed.txt"))
                assertEquals(WebUiEnvelopeKind.Result, renamed.kind)
                assertTrue(Files.exists(directory.resolve("renamed.txt")))
                assertFalse(Files.exists(directory.resolve("explicit.txt")))
                assertEquals(originalPath, peer.command(WebUiIntent(domains = listOf("settings"))).snapshot.currentPath)
                val missing = peer.command(WebUiIntent(type = WebUiIntentType.FileInfo, path = directory.resolve("missing").toString()))
                assertEquals(WebUiEnvelopeKind.Error, missing.kind)
                val invalid = peer.command(WebUiIntent(type = WebUiIntentType.Navigate, protocol = "invalid", path = directory.toString()))
                assertEquals(WebUiEnvelopeKind.Error, invalid.kind)
                assertEquals(originalPath, peer.command(WebUiIntent(domains = listOf("settings"))).snapshot.currentPath)
                for (query in listOf(WebUiIntentType.QueryFiles, WebUiIntentType.FileInfo, WebUiIntentType.FileDetails, WebUiIntentType.FileRoots)) {
                    val unavailable = peer.command(WebUiIntent(type = query, path = directory.toString(), protocol = "Network", sourceId = "missing"))
                    assertEquals("not_connected", unavailable.error.code)
                }
            }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test
    fun directorySummaryIsComputedByTheRuntime() = runBlocking {
        val env = createEnv()
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val directory = Files.createTempDirectory("webui-runtime-summary")
        try {
            Files.writeString(directory.resolve("top.txt"), "123")
            val nested = Files.createDirectories(directory.resolve("nested/deep"))
            Files.writeString(directory.resolve("nested/child.txt"), "12345")
            Files.writeString(nested.resolve("leaf.txt"), "1234567")
            WebUiTestPeer(env.start(), token).use { peer ->
                val response = peer.command(
                    WebUiIntent(
                        type = WebUiIntentType.SummarizeFiles,
                        sources = listOf(directory.toString()),
                    ),
                )
                assertFalse(response.snapshotIncluded)
                val summary = Json.decodeFromString<FileEndpointTreeSummary>(response.resultJson)
                assertEquals(15L, summary.totalSize)
                assertEquals(3, summary.fileCount)
                assertEquals(3, summary.folderCount)
                assertEquals(0, summary.skippedItemCount)
                assertTrue(summary.scanIssues.isEmpty())
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun summaryStreamsProgressWithoutBlockingCommandsAndCancellationStopsTraversal() = runBlocking {
        val directory = Files.createTempDirectory("webui-progress")
        val nested = Files.createDirectory(directory.resolve("nested"))
        Files.writeString(directory.resolve("top.txt"), "123")
        Files.writeString(nested.resolve("child.txt"), "12345")
        val entered = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val rootReads = AtomicLong()
        val rootCloses = AtomicLong()
        val local = LocalFileEndpointGateway()
        val gateway = object : FileEndpointGateway by local {
            override suspend fun openDirectory(path: String): FileEndpointDirectory {
                if (path == directory.toString()) {
                    val entries = local.list(path).getOrThrow().sortedBy { it.isDirectory }.asEndpointDirectory()
                    return object : FileEndpointDirectory by entries {
                        override suspend fun next(): Result<FileEndpointEntry>? {
                            rootReads.incrementAndGet()
                            delay(150) // Cross the progress throttle interval while reading an entry.
                            return entries.next()
                        }
                        override fun close() { entries.close(); rootCloses.incrementAndGet() }
                    }
                }
                if (path == nested.toString() && !release.isCompleted) {
                    entered.complete(Unit)
                    try { release.await() } finally { stopped.complete(Unit) }
                }
                return local.openDirectory(path)
            }
        }
        val env = createEnv(localGateway = gateway)
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val connection = WebUiConnection(
            WebUiRuntimeAddress.parse("127.0.0.1:${env.start()}"), token,
            applySnapshot = {}, invalidate = {}, onConnection = {}, onExpired = {}, onError = {},
        )
        val job = launch(Dispatchers.Default) { connection.run() }
        try {
            withTimeout(10_000) { connection.ready.await() }
            val partial = CompletableDeferred<FileEndpointTreeSummary>()
            val intent = WebUiIntent(type = WebUiIntentType.SummarizeFiles, sources = listOf(directory.toString()))
            val scan = async {
                connection.command(intent) { progress ->
                    val summary = Json.decodeFromString<FileEndpointTreeSummary>(progress.resultJson)
                    if (summary.fileCount > 0) partial.complete(summary)
                }
            }
            withTimeout(5_000) { entered.await() }
            assertEquals(3L, withTimeout(5_000) { partial.await() }.totalSize)
            assertFalse(scan.isCompleted)
            assertEquals(2L, rootReads.get()) // Descend immediately; do not drain the parent first.
            assertEquals(WebUiEnvelopeKind.Result, withTimeout(3_000) {
                connection.command(WebUiIntent(domains = listOf("settings")))
            }.kind)
            connection.checkConnection()
            scan.cancelAndJoin()
            withTimeout(3_000) { stopped.await() }
            withTimeout(3_000) { while (rootCloses.get() != 1L) delay(10) }
            release.complete(Unit)
            val finished = Json.decodeFromString<FileEndpointTreeSummary>(connection.command(intent).resultJson)
            assertEquals(8L, finished.totalSize)
            assertEquals(2, finished.fileCount)
            assertEquals(2, finished.folderCount)
        } finally {
            release.complete(Unit)
            job.cancelAndJoin()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun fileBatchesReadTheDirectoryOnceAndSlowConsumersDoNotBlockOtherCommands() = runBlocking {
        val directory = Files.createTempDirectory("webui-batches")
        Files.writeString(directory.resolve("template.txt"), "x")
        val local = LocalFileEndpointGateway()
        val template = local.list(directory.toString()).getOrThrow().single()
        val reads = AtomicLong()
        val pulled = AtomicLong()
        val closed = AtomicLong()
        val gateway = object : FileEndpointGateway by local {
            override suspend fun openDirectory(path: String): FileEndpointDirectory {
                if (path != directory.toString()) return local.openDirectory(path)
                reads.incrementAndGet()
                return object : FileEndpointDirectory {
                    var index = 0
                    override suspend fun next(): Result<FileEndpointEntry>? {
                        if (index == 3_501) return null
                        index++
                        pulled.incrementAndGet()
                        return Result.success(template.copy(name = "$index.txt", path = directory.resolve("$index.txt").toString()))
                    }
                    override fun close() { closed.incrementAndGet() }
                }
            }
        }
        val env = createEnv(localGateway = gateway)
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val connection = WebUiConnection(
            WebUiRuntimeAddress.parse("127.0.0.1:${env.start()}"), token,
            applySnapshot = {}, invalidate = {}, onConnection = {}, onExpired = {}, onError = {},
        )
        val job = launch(Dispatchers.Default) { connection.run() }
        val firstBatch = CompletableDeferred<Unit>()
        val consume = CompletableDeferred<Unit>()
        try {
            withTimeout(10_000) { connection.ready.await() }
            val page = connection.command(WebUiIntent(type = WebUiIntentType.QueryFiles, path = directory.toString()))
            assertEquals(100, Json.decodeFromString<List<FileSimpleInfo>>(page.resultJson).size)
            assertTrue(page.cursor.isNotEmpty())
            assertEquals(101L, pulled.get()) // A page only reads its entries plus one look-ahead entry.
            assertEquals(1L, closed.get())
            reads.set(0)
            pulled.set(0)
            closed.set(0)
            val entries = mutableListOf<FileSimpleInfo>()
            val listing = async {
                connection.command(WebUiIntent(type = WebUiIntentType.StreamFiles, path = directory.toString())) { progress ->
                    entries += Json.decodeFromString<List<FileSimpleInfo>>(progress.resultJson)
                    firstBatch.complete(Unit)
                    consume.await()
                }
            }
            withTimeout(5_000) { firstBatch.await() }
            assertEquals(100, entries.size)
            assertEquals(100L, pulled.get()) // No eager materialization or read-ahead while the consumer waits.
            assertFalse(listing.isCompleted)
            assertEquals(WebUiEnvelopeKind.Result, withTimeout(3_000) {
                connection.command(WebUiIntent(domains = listOf("settings")))
            }.kind)
            connection.checkConnection()
            consume.complete(Unit)
            assertFalse(withTimeout(10_000) { listing.await() }.snapshotIncluded)
            assertEquals(3_501, entries.map { it.path }.toSet().size)
            assertEquals(1L, reads.get())
            assertEquals(1L, closed.get())
            val cancelBatch = CompletableDeferred<Unit>()
            val cancelled = async {
                connection.command(WebUiIntent(type = WebUiIntentType.StreamFiles, path = directory.toString())) {
                    cancelBatch.complete(Unit)
                    CompletableDeferred<Unit>().await()
                }
            }
            withTimeout(5_000) { cancelBatch.await() }
            cancelled.cancelAndJoin()
            withTimeout(5_000) { while (closed.get() != 2L) delay(10) }
            assertEquals(3_601L, pulled.get())
        } finally {
            consume.complete(Unit)
            job.cancelAndJoin()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun contentRequestsNeverFallBackToLocalOrInheritNavigation() = runBlocking {
        val env = createEnv()
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val directory = Files.createTempDirectory("webui-content-endpoint")
        val file = directory.resolve("preserved.txt")
        Files.writeString(file, "original")
        try {
            val path = java.net.URLEncoder.encode(file.toString(), Charsets.UTF_8)
            for ((endpoint, status) in listOf(
                "" to 400, "&protocol=invalid" to 400, "&protocol=Network" to 400,
                "&protocol=Local&sourceId=wrong" to 400, "&protocol=Network&sourceId=missing" to 409,
                "&protocol=Share&sourceId=expired" to 409,
            )) {
                for (method in listOf("GET", "PUT")) {
                    val body = if (method == "PUT") "bad".encodeToByteArray() else byteArrayOf()
                    val request = LinkShareHttpRequest.from(method = method,
                        rawUri = "/api/web-ui/files?path=$path$endpoint&fileSize=3&offset=0",
                        headers = authorizedHeaders(token), host = "127.0.0.1", port = 12043,
                        body = LinkShareHttpRequestBody.Bytes(body))
                    assertEquals(status, env.handler.handle(request).statusCode, "$method $endpoint")
                    assertEquals("original", Files.readString(file))
                }
            }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test
    fun commandErrorsKeepRequestIdentityAndDoNotSaveInvalidSettings() = runBlocking {
        val env = createEnv()
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        WebUiTestPeer(env.start(), token).use { peer ->
            val before = peer.initial.snapshot.settings
            val commands = listOf(
                WebUiIntent(type = "unknown") to "invalid_argument",
                WebUiIntent(type = WebUiIntentType.SetSetting, settingKey = "unknown", settingValue = "secret-value") to "invalid_argument",
                WebUiIntent(type = WebUiIntentType.SetSetting, settingKey = SettingsUtils.KEY_APPEARANCE_THEME_MODE, settingValue = "invalid") to "invalid_argument",
                WebUiIntent(type = WebUiIntentType.SetSetting, settingKey = SettingsUtils.KEY_APPEARANCE_LANGUAGE, settingValue = "invalid") to "invalid_argument",
                WebUiIntent(type = WebUiIntentType.SetSetting, settingKey = SettingsUtils.KEY_APPEARANCE_DYNAMIC_COLOR, settingValue = "invalid") to "invalid_argument",
                WebUiIntent(type = WebUiIntentType.ResumeTask, taskKey = Long.MAX_VALUE) to "not_found",
                WebUiIntent(type = WebUiIntentType.RetryTask, taskKey = Long.MAX_VALUE) to "not_found",
            )
            for ((intent, code) in commands) {
                val requestId = peer.sendCommand(intent)
                val reply = peer.receive()
                peer.acknowledge(reply)
                assertEquals(requestId, reply.requestId)
                assertEquals(WebUiEnvelopeKind.Error, reply.kind)
                assertEquals(code, reply.error.code)
                assertFalse(reply.error.message.contains("secret-value"))
            }
            assertEquals(before, peer.command(WebUiIntent(domains = listOf("settings"))).snapshot.settings)
        }
    }

    @Test
    fun cookieCannotAuthenticateASocketAndUnauthenticatedConnectionsExpire() = runBlocking {
        val env = createEnv()
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val port = env.start()
        val directory = Files.createTempDirectory("webui-before-auth")
        try {
            val command = WebUiEnvelope(kind = WebUiEnvelopeKind.Intent, requestId = "before-auth",
                intent = WebUiIntent(type = WebUiIntentType.CreateFile, name = directory.resolve("forbidden").toString()))
            WebUiTestPeer(port, "", firstMessage = command, cookie = token).use {
                assertEquals(WebUiEnvelopeKind.Error, it.initial.kind)
                assertEquals("before-auth", it.initial.requestId)
                it.awaitClosed()
            }
            WebUiTestPeer(port, "", cookie = token).use {
                assertEquals("unauthorized", it.initial.error.code)
                it.awaitClosed()
            }
            WebUiTestPeer(port, "", authenticate = false, cookie = token).use { it.awaitClosed() }
            assertFalse(Files.exists(directory.resolve("forbidden")))
            WebUiTestPeer(port, token).use {
                assertEquals(WebUiEnvelopeKind.Snapshot, it.initial.kind)
                assertEquals(200, env.handler.handle(logoutRequest(token)).statusCode)
                it.awaitClosed()
            }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test
    fun heartbeatAndAcknowledgementDoNotExtendBusinessSession() = runBlocking {
        val now = AtomicLong(1_000L)
        val sessions = WebUiSessionStore(nowMillis = now::get, idleTimeoutMs = 100)
        val env = createEnv(sessions = sessions)
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        WebUiTestPeer(env.start(), token).use { peer ->
            now.addAndGet(99)
            peer.send(WebUiEnvelope(kind = WebUiEnvelopeKind.Ping, connectionId = peer.initial.connectionId))
            assertEquals(WebUiEnvelopeKind.Pong, peer.receive().kind)
            assertEquals(1_000L, sessions.get(token, touch = false)?.lastAccessAt)
            peer.acknowledge(peer.initial)
            now.addAndGet(2)
            peer.send(WebUiEnvelope(kind = WebUiEnvelopeKind.Ping, connectionId = peer.initial.connectionId))
            peer.awaitClosed()
            assertEquals(null, sessions.get(token, touch = false))
        }
    }

    @Test
    fun duplicateSequenceDoesNotRepeatWritesAndSequenceGapsRequireResync() = runBlocking {
        val env = createEnv()
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val port = env.start()
        val directory = Files.createTempDirectory("webui-sequence")
        try {
            WebUiTestPeer(port, token).use { peer ->
                val first = peer.command(WebUiIntent(type = WebUiIntentType.Copy,
                    sources = listOf(directory.resolve("source").toString()), targetPath = directory.resolve("target").toString()))
                assertTrue(first.taskKey > 0)
                val mutation = WebUiIntent(type = WebUiIntentType.CreateFile, name = directory.resolve("forbidden").toString())
                peer.send(WebUiEnvelope(kind = WebUiEnvelopeKind.Intent, connectionId = peer.initial.connectionId,
                    sequence = 1, requestId = "duplicate", intent = mutation))
                assertEquals(WebUiEnvelopeKind.Result, peer.command(WebUiIntent(domains = listOf("settings"))).kind)
                assertFalse(Files.exists(directory.resolve("forbidden")))
                assertEquals(1, env.tasks.snapshotTasks().count { it.key == first.taskKey })
                peer.send(WebUiEnvelope(kind = WebUiEnvelopeKind.Intent, connectionId = peer.initial.connectionId,
                    sequence = 4, requestId = "gap", intent = mutation))
                peer.awaitClosed()
                assertFalse(Files.exists(directory.resolve("forbidden")))
                WebUiTestPeer(port, token, peer.initial.uiSessionId).use { replacement ->
                    assertNotEquals(peer.initial.connectionId, replacement.initial.connectionId)
                    assertEquals(1L, replacement.initial.sequence)
                }
            }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test
    fun initialSnapshotDoesNotLoseConcurrentChangesAndDisconnectReleasesSubscription(): Unit = runBlocking {
        val directory = Files.createTempDirectory("webui-initial-sync")
        val changes = MutableSharedFlow<List<String>>()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = AtomicBoolean(true)
        val local = LocalFileEndpointGateway()
        val gateway = object : FileEndpointGateway by local {
            override suspend fun openDirectory(path: String): FileEndpointDirectory {
                // Freeze this initial snapshot before allowing the concurrent invalidation.
                val result = local.list(path).getOrThrow().asEndpointDirectory()
                if (first.getAndSet(false)) {
                    entered.complete(Unit)
                    release.await()
                }
                return result
            }
        }
        val sessions = WebUiSessionStore()
        val env = createEnv(changes, sessions, gateway)
        val token = sessions.create(directory.toString()).id
        val port = env.start()
        try {
            val opening = async(Dispatchers.IO) { WebUiTestPeer(port, token) }
            withTimeout(10_000) { entered.await() }
            Files.writeString(directory.resolve("during-sync.txt"), "changed during initial snapshot")
            changes.emit(listOf("files"))
            release.complete(Unit)
            opening.await().use { peer ->
                assertTrue(peer.initial.snapshot.files.isEmpty())
                val invalidation = peer.receive()
                assertEquals(WebUiEnvelopeKind.Invalidate, invalidation.kind)
                assertEquals(listOf("files"), invalidation.domains)
                assertEquals(peer.initial.sequence + 1, invalidation.sequence)
                peer.acknowledge(invalidation)
                val refreshed = peer.command(WebUiIntent(type = WebUiIntentType.List, path = directory.toString()))
                assertEquals(listOf("during-sync.txt"), refreshed.snapshot.files.map { it.name })
            }
            withTimeout(10_000) { changes.subscriptionCount.first { it == 0 } }
        } finally {
            release.complete(Unit)
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun pendingCommandLimitRejectsOnlyOverflowAndKeepsOtherPagesResponsive() = runBlocking {
        val directory = Files.createTempDirectory("webui-pending-limit")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val local = LocalFileEndpointGateway()
        val gateway = object : FileEndpointGateway by local {
            override suspend fun createDirectory(path: String): Result<FileEndpointEntry> {
                entered.complete(Unit)
                release.await()
                return local.createDirectory(path)
            }
        }
        val env = createEnv(localGateway = gateway)
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val port = env.start()
        try {
            WebUiTestPeer(port, token).use { busy ->
                WebUiTestPeer(port, token).use { healthy ->
                    val ids = (1..8).map { index -> busy.sendCommand(WebUiIntent(
                        type = WebUiIntentType.CreateDirectory, name = directory.resolve("accepted-$index").toString(),
                    )) }.toSet()
                    withTimeout(10_000) { entered.await() }
                    val overflow = busy.sendCommand(WebUiIntent(type = WebUiIntentType.CreateDirectory,
                        name = directory.resolve("rejected").toString()))
                    val rejection = busy.receive()
                    assertEquals(overflow, rejection.requestId)
                    assertEquals("busy", rejection.error.code)
                    busy.acknowledge(rejection)
                    assertEquals(WebUiEnvelopeKind.Result, healthy.command(WebUiIntent(domains = listOf("settings"))).kind)
                    release.complete(Unit)
                    val replies = (1..8).map { busy.receive().also(busy::acknowledge) }
                    assertEquals(ids, replies.map { it.requestId }.toSet())
                    assertTrue(replies.all { it.kind == WebUiEnvelopeKind.Result })
                    (1..8).forEach { assertTrue(Files.isDirectory(directory.resolve("accepted-$it"))) }
                    assertFalse(Files.exists(directory.resolve("rejected")))
                }
            }
        } finally {
            release.complete(Unit)
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun sameTokenPagesKeepNavigationIndependentAndReconnectWithNewBaseline() = runBlocking {
        val env = createEnv()
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val port = env.start()
        val firstDirectory = Files.createTempDirectory("webui-first-page")
        val secondDirectory = Files.createTempDirectory("webui-second-page")
        try {
            WebUiTestPeer(port, token).use { first ->
                WebUiTestPeer(port, token).use { second ->
                    assertNotEquals(first.initial.uiSessionId, second.initial.uiSessionId)
                    first.command(WebUiIntent(type = WebUiIntentType.Navigate, path = firstDirectory.toString()))
                    second.command(WebUiIntent(type = WebUiIntentType.Navigate, path = secondDirectory.toString()))
                    assertEquals(firstDirectory.toString(), first.command(WebUiIntent()).snapshot.currentPath)
                    assertEquals(secondDirectory.toString(), second.command(WebUiIntent()).snapshot.currentPath)
                    WebUiTestPeer(port, token, first.initial.uiSessionId).use { replacement ->
                        assertEquals(first.initial.uiSessionId, replacement.initial.uiSessionId)
                        assertNotEquals(first.initial.connectionId, replacement.initial.connectionId)
                        assertEquals(1L, replacement.initial.sequence)
                        assertEquals(firstDirectory.toString(), replacement.initial.snapshot.currentPath)
                        // Repeated acknowledgements are harmless and do not close the connection.
                        replacement.acknowledge(replacement.initial)
                        assertEquals(WebUiEnvelopeKind.Result, replacement.command(WebUiIntent()).kind)
                    }
                }
            }
        } finally {
            firstDirectory.toFile().deleteRecursively()
            secondDirectory.toFile().deleteRecursively()
        }
    }

    @Test
    fun webSocketRejectsInvalidAuthenticationVersionAndHandshake() = runBlocking {
        val env = createEnv()
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val port = env.start()
        WebUiTestPeer(port, "invalid-token").use { peer ->
            assertEquals(WebUiEnvelopeKind.Error, peer.initial.kind)
            assertEquals("unauthorized", peer.initial.error.code)
            assertTrue(peer.initial.snapshot.tasksJson == "[]")
        }
        WebUiTestPeer(port, token, version = WEB_UI_PROTOCOL_VERSION - 1).use { peer ->
            assertEquals("protocol_version", peer.initial.error.code)
        }
        val http = HttpClient.newHttpClient()
        try {
            for ((protocol, origin, status) in listOf(
                Triple("unsupported", "https://valid.example", 426),
                Triple(WEB_UI_WEBSOCKET_PROTOCOL, "null", 403),
            )) {
                val failure = runCatching {
                    http.newWebSocketBuilder().subprotocols(protocol).header("Origin", origin)
                        .buildAsync(URI("ws://127.0.0.1:$port/api/web-ui/session"), object : WebSocket.Listener {})
                        .get(10, TimeUnit.SECONDS)
                }.exceptionOrNull()
                val handshake = failure?.cause as? java.net.http.WebSocketHandshakeException
                assertEquals(status, handshake?.response?.statusCode())
            }
        } finally { (http as? AutoCloseable)?.close() }
    }

    @Test
    fun slowAndOversizedConnectionsAreClosedWithoutBlockingOtherPages() = runBlocking {
        val env = createEnv()
        val token = sessionToken(env.handler.handle(loginRequest(env.secret, "https://independent.example")))
        val port = env.start()
        WebUiTestPeer(port, token).use { slow ->
            WebUiTestPeer(port, token).use { healthy ->
                repeat(32) { slow.command(WebUiIntent(domains = listOf("settings")), acknowledge = false) }
                slow.sendCommand(WebUiIntent())
                slow.awaitClosed()
                assertEquals(WebUiEnvelopeKind.Result, healthy.command(WebUiIntent()).kind)
            }
        }
        val directory = Files.createTempDirectory("webui-oversized")
        try {
            WebUiTestPeer(port, token).use { oversized ->
                val payload = ProtoBufCodec.encode(WebUiEnvelope(
                    kind = WebUiEnvelopeKind.Intent, requestId = "oversized", sequence = 1,
                    connectionId = oversized.initial.connectionId,
                    intent = WebUiIntent(type = WebUiIntentType.CreateFile,
                        name = directory.resolve("must-not-exist").toString(), sources = listOf("x".repeat(1_100_000))),
                ))
                oversized.sendFragments(payload)
                oversized.awaitClosed()
                assertFalse(Files.exists(directory.resolve("must-not-exist")))
            }
        } finally { directory.toFile().deleteRecursively() }
    }

    /** Only the test helper presents envelope replies as status/body pairs to reuse the domain assertions.
     * Management queries and commands below travel through a real WebSocket. */
    private class Env(val handler: WebUiRequestHandler, val secret: String, val tasks: TaskState) {
        private var listener: WebUiHttpService? = null
        private var port = 0
        private val peers = mutableMapOf<String, WebUiTestPeer>()

        suspend fun start(): Int {
            if (listener == null) {
                port = freePort()
                listener = WebUiHttpService(handler).also { check(it.start(port).running) }
            }
            return port
        }

        suspend fun handle(request: LinkShareHttpRequest): LinkShareHttpResponse {
            val token = request.header(WEB_UI_SESSION_HEADER).orEmpty()
            if (request.path != WEB_UI_SESSION_PATH || token.isBlank()) {
                val response = handler.handle(request)
                if (request.path.endsWith("logout")) peers.remove(token)?.close()
                return response
            }
            start()
            val peer = peers.getOrPut(token) { WebUiTestPeer(port, token) }
            val intent = if (request.method == "GET") WebUiIntent(type = WebUiIntentType.Ping) else {
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = request.body.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                ProtoBufCodec.decode<WebUiEnvelope>(output.toByteArray()).intent
            }
            val result = peer.command(intent)
            return LinkShareHttpResponse.bytes(
                statusCode = if (result.kind != WebUiEnvelopeKind.Error) 200 else if (result.error.code == "unauthorized") 401 else 400,
                bytes = ProtoBufCodec.encode(result), contentType = "application/x-protobuf",
            )
        }

        suspend fun close() {
            peers.values.forEach { it.close() }
            listener?.stop()
            tasks.stop()
        }
    }

    private fun createEnv(
        changes: Flow<List<String>> = emptyFlow(),
        sessions: WebUiSessionStore = WebUiSessionStore(),
        localGateway: FileEndpointGateway = LocalFileEndpointGateway(),
    ): Env {
        SettingsUtils.init(MapSettings())
        val settings = MapSettings()
        val credentials = WebUiCredentialStore(settings)
        val secret = credentials.ensureInitialized().oneTimeSecret!!
        val taskState = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val resolver = FileEndpointResolver(
            mapOf(
                FileProtocol.Local to { localGateway },
                FileProtocol.Device to { id -> deviceState.resolveConnectedDevice(id)?.let(::DeviceFileEndpointGateway) },
            ),
        )
        val submitter = FileGatewayTaskSubmitter(
            taskState = taskState,
            coordinator = FileGatewayTransferCoordinator(resolver),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        val facade = WebUiFacade(
            files = McpFileFacade(resolver, FileContentReader(resolver), submitter),
            tasks = McpTaskFacade(taskState),
            networks = McpNetworkFacade(NetworkState(database)),
            taskSubmitter = submitter,
            settingsState = SettingsState(settings),
            mcpSettingsStore = McpServerSettingsStore(),
            mcpService = IdleMcpService,
            devices = WebUiDeviceController(deviceState, database),
            plaintextHttp = { true },
            changes = changes,
        )
        val policy = WebUiSecurityPolicy(
            advertisedHostProvider = { setOf("127.0.0.1", "localhost", "192.168.1.10") },

        )
        val handler = WebUiRequestHandler(
            credentials = credentials,
            sessions = sessions,
            securityPolicy = policy,
            facade = facade,
            documentRoot = MapWebUiDocumentRoot(
                mapOf(
                    "index.html" to WebUiStaticFile(
                        bytes = WEB_UI_PLACEHOLDER_INDEX_HTML.encodeToByteArray(),
                        contentType = "text/html; charset=UTF-8",
                    ),
                ),
            ),
            resolver = resolver,
        )
        return Env(handler, secret, taskState).also(environments::add)
    }
}

private object IdleMcpService : McpHttpServiceInterface {
    private val idle = McpHttpServiceStatus(supported = true, running = false, port = 52137)
    override suspend fun start(settings: McpServerSettings) = idle
    override suspend fun stop() = idle
    override suspend fun restart(settings: McpServerSettings) = idle
    override fun status() = idle
}

private fun loginRequest(
    secret: String,
    origin: String,
    host: String = "127.0.0.1:12043",
): LinkShareHttpRequest {
    val body = """{"secret":"$secret"}""".encodeToByteArray()
    return LinkShareHttpRequest.from(
        method = "POST",
        rawUri = "/api/web-ui/login",
        headers = mapOf(
            "host" to listOf(host),
            "origin" to listOf(origin),
            "content-type" to listOf("application/json"),
            "content-length" to listOf(body.size.toString()),
        ),
        host = host.substringBefore(':'),
        port = 12043,
        body = LinkShareHttpRequestBody.Bytes(body),
    )
}

private fun logoutRequest(token: String): LinkShareHttpRequest =
    LinkShareHttpRequest.from(
        method = "POST",
        rawUri = "/api/web-ui/logout",
        headers = authorizedHeaders(token),
        host = "127.0.0.1",
        port = 12043,
    )

private fun sessionGet(token: String): LinkShareHttpRequest =
    LinkShareHttpRequest.from(
        method = "GET",
        rawUri = "/api/web-ui/session",
        headers = authorizedHeaders(token),
        host = "127.0.0.1",
        port = 12043,
    )

private fun intentRequest(token: String, intent: WebUiIntent): LinkShareHttpRequest {
    val body = ProtoBufCodec.encode(
        WebUiEnvelope(kind = WebUiEnvelopeKind.Intent, intent = intent),
    )
    return LinkShareHttpRequest.from(
        method = "POST",
        rawUri = "/api/web-ui/session",
        headers = authorizedHeaders(token) + mapOf(
            "content-type" to listOf("application/x-protobuf"),
            "content-length" to listOf(body.size.toString()),
        ),
        host = "127.0.0.1",
        port = 12043,
        body = LinkShareHttpRequestBody.Bytes(body),
    )
}

private fun fileGet(token: String, path: String, range: String): LinkShareHttpRequest =
    LinkShareHttpRequest.from(
        method = "GET",
        rawUri = "/api/web-ui/files?path=${java.net.URLEncoder.encode(path, Charsets.UTF_8)}&protocol=Local",
        headers = authorizedHeaders(token) + mapOf("range" to listOf(range)),
        host = "127.0.0.1",
        port = 12043,
    )

private fun authorizedHeaders(token: String): Map<String, List<String>> = mapOf(
    "host" to listOf("127.0.0.1:12043"),
    "origin" to listOf("http://127.0.0.1:12043"),
    WEB_UI_SESSION_HEADER.lowercase() to listOf(token),
)

private fun sessionToken(response: LinkShareHttpResponse): String {
    assertTrue(response.headers.none { it.name.equals("Set-Cookie", ignoreCase = true) })
    return Json.decodeFromString<WebUiLoginResponse>(response.bodyBytes().decodeToString()).sessionToken
}

private fun LinkShareHttpResponse.bodyBytes(): ByteArray =
    (body as? LinkShareHttpResponseBody.Bytes)?.bytes ?: byteArrayOf()

private suspend fun LinkShareHttpResponse.collectStream(): ByteArray {
    val stream = body as? LinkShareHttpResponseBody.Stream ?: return bodyBytes()
    val output = ArrayList<Byte>()
    val writer = object : LinkShareHttpResponseBodyWriter {
        override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
            output.addAll(bytes.copyOfRange(offset, offset + length).toList())
        }

        override suspend fun flush() = Unit
    }
    stream.writer.invoke(writer)
    return ByteArray(output.size) { index -> output[index] }
}

private data class HttpGetResult(val status: Int, val body: String)

private suspend fun httpGet(url: String): HttpGetResult = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 5_000
    connection.readTimeout = 5_000
    connection.instanceFollowRedirects = false
    val status = connection.responseCode
    val stream = if (status in 200..299) connection.inputStream else connection.errorStream
    val body = stream?.bufferedReader()?.use { input -> input.readText() }.orEmpty()
    HttpGetResult(status, body)
}

private fun freePort(): Int =
    ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { socket -> socket.localPort }

private class WebUiTestPeer(
    port: Int, token: String, pageId: String = "", version: Int = WEB_UI_PROTOCOL_VERSION,
    firstMessage: WebUiEnvelope? = null, cookie: String = "", authenticate: Boolean = true,
) : AutoCloseable {
    private val frames = LinkedBlockingQueue<ByteArray>()
    private val closed = java.util.concurrent.CompletableFuture<Unit>()
    private val client = HttpClient.newHttpClient()
    private val socket = client.newWebSocketBuilder().subprotocols(WEB_UI_WEBSOCKET_PROTOCOL)
        .apply { if (cookie.isNotEmpty()) header("Cookie", "$WEB_UI_COOKIE_NAME=$cookie") }
        .buildAsync(URI("ws://127.0.0.1:$port/api/web-ui/session"), object : WebSocket.Listener {
            private val fragments = ByteArrayOutputStream()
            override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): java.util.concurrent.CompletionStage<*>? {
                closed.complete(Unit)
                return null
            }
            override fun onError(webSocket: WebSocket, error: Throwable) { closed.complete(Unit) }
            override fun onOpen(webSocket: WebSocket) { webSocket.request(1) }
            override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): java.util.concurrent.CompletionStage<*>? {
                val bytes = ByteArray(data.remaining()); data.get(bytes); fragments.write(bytes)
                if (last) { frames.add(fragments.toByteArray()); fragments.reset() }
                webSocket.request(1)
                return null
            }
        }).get(10, TimeUnit.SECONDS)
    private var sequence = 0L
    val initial: WebUiEnvelope

    init {
        initial = if (authenticate) {
            send(firstMessage ?: WebUiEnvelope(kind = WebUiEnvelopeKind.Authenticate, sessionToken = token, requestId = "auth", uiSessionId = pageId, version = version))
            receive().also(::acknowledge)
        } else WebUiEnvelope()
    }

    fun sendCommand(intent: WebUiIntent): String {
        val id = (++sequence).toString()
        send(WebUiEnvelope(kind = WebUiEnvelopeKind.Intent, connectionId = initial.connectionId,
            sequence = sequence, requestId = id, intent = intent))
        return id
    }

    fun command(intent: WebUiIntent, acknowledge: Boolean = true): WebUiEnvelope {
        if (initial.kind == WebUiEnvelopeKind.Error) return initial
        val id = sendCommand(intent)
        while (true) {
            val reply = receive()
            if (acknowledge) acknowledge(reply)
            if (reply.requestId == id && reply.kind != WebUiEnvelopeKind.Progress) return reply
        }
    }

    fun send(envelope: WebUiEnvelope) {
        socket.sendBinary(ByteBuffer.wrap(ProtoBufCodec.encode(envelope)), true).get(10, TimeUnit.SECONDS)
    }

    fun receive(): WebUiEnvelope = ProtoBufCodec.decode(
        checkNotNull(frames.poll(10, TimeUnit.SECONDS)) { "WebSocket reply timed out" },
    )

    fun acknowledge(reply: WebUiEnvelope) {
        if (reply.sequence > 0) send(WebUiEnvelope(kind = WebUiEnvelopeKind.Acknowledge,
            connectionId = reply.connectionId, acknowledgedSequence = reply.sequence,
            requestId = reply.requestId.takeIf { reply.kind == WebUiEnvelopeKind.Progress }.orEmpty()))
    }

    fun sendFragments(bytes: ByteArray) {
        socket.sendBinary(ByteBuffer.wrap(bytes, 0, 600_000), false).get(10, TimeUnit.SECONDS)
        socket.sendBinary(ByteBuffer.wrap(bytes, 600_000, bytes.size - 600_000), true).get(10, TimeUnit.SECONDS)
    }

    fun awaitClosed() { closed.get(10, TimeUnit.SECONDS) }

    override fun close() { socket.abort(); (client as? AutoCloseable)?.close() }
}
