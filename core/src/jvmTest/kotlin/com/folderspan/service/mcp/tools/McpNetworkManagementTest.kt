package com.folderspan.service.mcp.tools

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.file.FileShareHistory
import com.folderspan.data.file.ShareHistoryDirection
import com.folderspan.data.file.ShareHistoryInput
import com.folderspan.data.file.ShareHistoryStore
import com.folderspan.data.file.TempShareHistoryStore
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.network.Network
import com.folderspan.service.bookmark.ScopedBookmarkRepository
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationFacade
import com.folderspan.service.mcp.automation.McpCatalogFacade
import com.folderspan.service.mcp.automation.McpDeviceFacade
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.automation.McpNetworkFacade
import com.folderspan.service.mcp.automation.McpSyncFacade
import com.folderspan.service.mcp.automation.McpTaskFacade
import com.folderspan.service.mcp.file.FileContentReader
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileGatewayTransferCoordinator
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.mcp.operations.McpOperationStore
import com.folderspan.service.account.AccountDeviceNonceReplayCache
import com.folderspan.service.account.AccountDeviceTrustRefreshTrigger
import com.folderspan.service.account.AccountDeviceTrustRegistry
import com.folderspan.service.account.InMemoryAccountDeviceTrustRegistry
import com.folderspan.service.account.NoOpAccountDeviceTrustRefreshTrigger
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.FileShareStatus
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.main.NotificationState
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.ui.state.main.SyncDeviceIdentity
import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.SyncState
import com.folderspan.ui.state.main.SyncTask
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TempSyncTaskStore
import com.folderspan.ui.state.main.TestTaskFailureResultStore
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.MapSettings
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

class McpNetworkManagementTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val db = createMcpHttpTestDatabase(driver)
    private val network = NetworkState(db)
    private val tasks = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
    private val devices by lazy { DeviceState() }
    private val root = Files.createTempDirectory("mcp-network")
    private val sync = SyncState(TempSyncTaskStore(root.toString())) { SyncDeviceIdentity("fixture", "Local") }
    private val shares = FileShareState()
    private val history = mutableListOf<FileShareHistory>()
    private val access = McpShareAccess(shares, object : ShareHistoryStore {
        override fun add(input: ShareHistoryInput): FileShareHistory = error("read only")
        override fun query(direction: ShareHistoryDirection?, status: FileShareStatus?) = history.toList()
        override fun delete(id: Long) = error("read only")
        override fun clear() = error("read only")
    })

    init {
        SettingsUtils.init(MapSettings())
        SettingsUtils.setWelcomeAgreementAccepted(true)
    }

    @BeforeTest
    fun startFixtureKoin() {
        org.koin.core.context.stopKoin()
        org.koin.core.context.startKoin {
            modules(org.koin.dsl.module {
                single { db }
                single { network }
                single { tasks }
                single { shares }
                single { DeviceCertificateState(db) }
                single { NotificationState() }
                single { MainState() }
                single<ShareHistoryStore> { TempShareHistoryStore(root.resolve("share-history").toString()) }
                single<AccountDeviceTrustRegistry> { InMemoryAccountDeviceTrustRegistry() }
                single<AccountDeviceTrustRefreshTrigger> { NoOpAccountDeviceTrustRefreshTrigger }
                single { AccountDeviceNonceReplayCache() }
            })
        }
    }

    private val registry by lazy {
        val resolver = FileEndpointResolver()
        val submitter = FileGatewayTaskSubmitter(tasks, FileGatewayTransferCoordinator(resolver), devices.mainScope)
        McpToolRegistry(
            McpAutomationFacade(McpCatalogFacade(ScopedBookmarkRepository(db), db, resolver), McpTaskFacade(tasks),
                McpDeviceFacade(devices), McpNetworkFacade(network), McpSyncFacade(sync),
                McpFileFacade(resolver, FileContentReader(resolver), submitter)),
            operations = McpOperationStore(db, driver), shares = access,
        )
    }

    private fun caller(vararg ids: String) = McpTokenPrincipal("user", "MCP", setOf(
        McpTokenScope.NetworksDetails, McpTokenScope.NetworksManage, McpTokenScope.NetworksTest,
        McpTokenScope.SyncRead, McpTokenScope.SharesRead, McpTokenScope.SharesManage, McpTokenScope.SharesHistory,
    ), McpAccessPolicy(ids.flatMap { id ->
        listOf("networks.details", "networks.manage", "networks.test", "shares.read", "shares.manage", "shares.history")
            .map { McpAccessRule(it, id, McpAccessDecision.Allow) }
    } + listOf(
        McpAccessRule("networks.manage", "create", McpAccessDecision.Allow),
        McpAccessRule("sync.list", "51", McpAccessDecision.Allow),
    )), 1L)

    private suspend fun invoke(tool: String, caller: McpTokenPrincipal, args: JsonObject, error: String? = null): JsonObject {
        val call = registry.call("folderspan_$tool", args, caller)
        val result = assertNotNull(call.structuredContent)
        if (error != null) {
            assertTrue(call.isError)
            assertEquals(error, result.getValue("code").jsonPrimitive.content)
        } else assertFalse(call.isError, result.toString())
        return result["result"]?.jsonObject ?: result
    }

    @AfterTest
    fun close() {
        runBlocking {
            network.snapshotEntries().forEach { it.network.close() }
            devices.mainScope.cancel()
            sync.stop()
            tasks.stop()
        }
        org.koin.core.context.stopKoin()
        driver.close()
        root.toFile().deleteRecursively()
    }

    @Test
    fun localProbeUsesOnlyTheSelectedConnectionAndLeavesStorageMountsAndTasksUnchanged(): Unit = runBlocking {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/photos/") { exchange ->
            requests.incrementAndGet()
            val bytes = """<a href="photo.jpg">photo</a>""".encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html")
            exchange.sendResponseHeaders(if (exchange.requestHeaders.getFirst("Authorization") != null) 200 else 401,
                bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            assertTrue(network.loadPersisted())
            val host = "http://127.0.0.1:${server.address.port}/photos"
            val entry = network.addNetworkEntry(Network("photos", "/", "HttpDirectory", host, "alice", "test-secret"), false)
            val other = network.addNetworkEntry(Network("other", "/", "HttpDirectory", host, "", ""), false)
            network.connectEntry(other)
            val before = network.snapshotEntries()
            val args = buildJsonObject { put("id", entry.id) }
            invoke("networks_test", caller(other.id.toString()), args, "permission_denied")
            assertEquals(0, requests.get())
            val result = invoke("networks_test", caller(entry.id.toString()), args)
            assertEquals(1, requests.get())
            assertEquals("true", result.getValue("reachable").jsonPrimitive.content)
            assertEquals("true", result.getValue("read").jsonPrimitive.content)
            assertEquals("false", result.getValue("write").jsonPrimitive.content)
            assertFalse(result.toString().contains("test-secret"))
            assertFalse(result.toString().contains("alice"))
            assertEquals(before, network.snapshotEntries())
            assertEquals(setOf(other.id), network.snapshotConnectedEntryIds())
            assertTrue(db.networkDriveQueries.selectAll().executeAsList().isEmpty())
            assertTrue(sync.snapshotTasks().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun sessionScopeAndHostBindingSurviveManagementWhileOnlyVisibleDependenciesAreCounted(): Unit = runBlocking {
        val temp = invoke("networks_create", caller(), buildJsonObject {
            put("name", "Session")
            put("host", "https://example.invalid/archive")
            put("protocol", "HttpDirectory")
            put("requestId", "session")
        })
        val tempId = temp.getValue("id").jsonPrimitive.content.toLong()
        assertTrue(tempId < 0)
        invoke("networks_create", caller(tempId.toString()), buildJsonObject {
            put("name", "Persistent")
            put("referenceId", tempId)
            put("persist", true)
            put("requestId", "forbidden")
        }, "invalid_argument")
        assertTrue(db.networkDriveQueries.selectAll().executeAsList().isEmpty())
        val saved = invoke("networks_create", caller(), buildJsonObject {
            put("name", "Saved")
            put("host", "https://original.invalid/photos")
            put("protocol", "HttpDirectory")
            put("persist", true)
            put("requestId", "save")
        })
        val id = saved.getValue("id").jsonPrimitive.content.toLong()
        assertTrue(id > 0)
        val principal = caller(id.toString())
        val original = network.snapshotEntries().single { it.id == id }
        val ref = original.network.protocolId
        for (taskId in listOf(51L, 52L)) {
            sync.tasks += SyncTask(id = taskId, name = "private-$taskId", sourceType = SyncEndpointType.Local,
                sourcePath = "/src", targetType = SyncEndpointType.Network, targetRef = ref, targetPath = "/dest")
        }
        val current = invoke("networks_get", principal, buildJsonObject { put("id", id) })
        assertEquals("1", current.getValue("affectedSyncTasks").jsonPrimitive.content)
        val replacement = invoke("networks_update", principal, buildJsonObject {
            put("id", id)
            put("expectedVersion", current.getValue("version"))
            put("requestId", "host")
            put("host", "https://untrusted.invalid")
        }, "invalid_state")
        assertEquals("1", replacement.getValue("affectedSyncTasks").jsonPrimitive.content)
        assertEquals("create_trusted_connection", replacement.getValue("nextAction").jsonPrimitive.content)
        assertFalse(replacement.toString().contains("private-"))
        assertEquals("https://original.invalid/photos", original.network.host)
        assertTrue(sync.snapshotTasks().all { it.targetRef == ref })
        val renamed = invoke("networks_update", principal, buildJsonObject {
            put("requestId", "name")
            put("id", id)
            put("expectedVersion", current.getValue("version"))
            put("name", "Photo library")
        })
        assertEquals("Photo library", db.networkDriveQueries.selectAll().executeAsList().single().name)
        assertEquals("1", renamed.getValue("affectedSyncTasks").jsonPrimitive.content)
        network.connectEntry(network.snapshotEntries().single { it.id == id })
        for (action in listOf("disconnect", "delete")) {
            val changed = invoke("networks_$action", principal, buildJsonObject {
                put("requestId", action)
                put("id", id)
                put("expectedVersion", renamed.getValue("version"))
            })
            assertEquals("1", changed.getValue("affectedSyncTasks").jsonPrimitive.content)
            assertTrue(network.snapshotConnectedEntryIds().isEmpty())
            if (action == "disconnect") assertEquals(1, db.networkDriveQueries.selectAll().executeAsList().size)
        }
        assertTrue(db.networkDriveQueries.selectAll().executeAsList().isEmpty())
        assertEquals(tempId, network.snapshotEntries().single().id)
        assertEquals(2, sync.snapshotTasks().size)
    }

    @Test
    fun revocationRemovesLingeringAuthorizationAndLeavesOtherRecipientsIntact(): Unit = runBlocking {
            val fp = ShareTokenFingerprint("127.0.0.1", "test")
            val device = Device("one", "A", "/", mutableMapOf(), DeviceType.entries.first(), "device-secret")
            val ticket = shares.issueLinkShareTicket(true, false, emptyList())
            val origin = assertNotNull(shares.consumeLinkShareTicket(ticket.token))
            shares.authorizeLinkShareDevice(device, origin.access, fingerprint = fp)
            val id = assertNotNull(origin.access.managementId)
            val principal = caller(id, "device:two")
            val current = invoke("shares_get", principal, buildJsonObject { put("id", id) })
            assertEquals("authorized", current.getValue("status").jsonPrimitive.content)
            assertFalse(current.toString().contains(ticket.token))
            assertFalse(current.toString().contains(device.token))
            val until = Clock.System.now().toEpochMilliseconds() + 30_000L
            val changed = invoke("shares_update", principal, buildJsonObject {
                put("id", id)
                put("requestId", "narrow")
                put("expectedVersion", current.getValue("version"))
                put("allowHidden", false)
                put("expiresAt", until)
            })
            assertEquals(until, shares.resolveAuthorizedLinkShareDevice("one", fp)?.validUntil)
            assertFalse(assertNotNull(shares.resolveAuthorizedLinkShareDevice("one", fp)).allowHidden)
            invoke("shares_update", principal, buildJsonObject {
                put("id", id)
                put("requestId", "stale")
                put("expectedVersion", current.getValue("version"))
                put("allowHidden", true)
            }, "conflict")
            shares.shareToDevices["two"] = true to emptyList()
            shares.shareToDevices["three"] = false to emptyList()
            invoke("shares_stop", principal, buildJsonObject {
                put("requestId", "stop")
                put("id", id)
                put("expectedVersion", changed.getValue("version"))
            })
            assertNull(shares.resolveAuthorizedLinkShareDevice("one", fp))
            val second = access.describe("device:two")
            invoke("shares_stop", principal, buildJsonObject {
                put("requestId", "stop-device")
                put("id", "device:two")
                put("expectedVersion", second.getValue("version"))
            })
        assertEquals(setOf("three"), shares.shareToDevices.keys.toSet())
    }

    @Test
    fun shareHistoryDoesNotReturnPathsBearerLinksCredentialsOrHiddenRows(): Unit = runBlocking {
        val kind = DeviceType.entries.first()
        history += FileShareHistory(11L, "report.pdf", "/private", 12, false, true, 123, FileShareStatus.COMPLETED,
            "https://example.invalid?ticket=secret", "/destination", "one", "a", kind, "two", "b", kind)
        history += history.single().copy(id = 12, fileSize = 345_678)
        val response = invoke("shares_history", caller("11"), buildJsonObject { put("limit", 1) })
        assertEquals("11", response.getValue("items").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)
        assertTrue(listOf("private", "345678", "secret", "report.pdf", "destination").none { it in response.toString() })
    }
}
