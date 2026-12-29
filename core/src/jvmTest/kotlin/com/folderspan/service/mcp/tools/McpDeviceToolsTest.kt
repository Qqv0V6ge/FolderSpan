package com.folderspan.service.mcp.tools

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.message.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DevicePermissionState
import com.folderspan.ui.state.device.DeviceRoleState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class McpDeviceToolsTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val db = createMcpHttpTestDatabase(driver)
    private val certificates = DeviceCertificateState(db)
    private val caller = McpTokenPrincipal(
        "owner", "test", setOf(McpTokenScope.DevicesRoles, McpTokenScope.DevicesPermissions),
        McpAccessPolicy(listOf(
            McpAccessRule("devices.permissions", "create", McpAccessDecision.Ask),
            McpAccessRule("devices.permissions", "role:3", McpAccessDecision.Ask),
            McpAccessRule("devices.roles", "role:3", McpAccessDecision.Allow),
        )),
    )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        driver.close()
    }

    @Test
    fun messagesStayOnTheSelectedPeerAndConnection(): Unit = runBlocking {
        val live = DeviceMessageLiveEndpointRegistry()
        val sent = mutableListOf<DeviceMessageEndpointIdentity>()
        suspend fun register(peer: String, route: DeviceTransportType, id: String): DeviceMessageEndpointIdentity {
            val key = DeviceMessageEndpointIdentity(peer, DeviceMessageTransport.Session, id, route)
            val client = object : DeviceMessageClient {
                override val endpointIdentity = key
                override val maxChunkBytes = 1024
                override suspend fun send(metadata: DeviceMessageMetadata, bodyChunks: Flow<ByteArray>): Result<DeviceMessageReceipt> {
                    sent += key
                    return Result.success(DeviceMessageReceipt(metadata.messageId, 100))
                }
            }
            live.register(DeviceMessageLiveEndpoint(key, client) { true })
            return key
        }
        val session = DeviceTransportType.Session
        register("left", session, "one")
        val right = register("right", session, "two")
        for (route in DeviceTransportType.entries.filterNot { it == session }) {
            val peer = register("right", route, "another")
            assertEquals(peer, live.resolve("right", route))
        }
        val target = checkNotNull(live.resolve("right", session))
        live.withLiveEndpoint(target) {
            it.client.send(DeviceMessageMetadata("id", 1, 1, "test"), flowOf(byteArrayOf(1))).getOrThrow()
        }
        assertEquals(listOf(right), sent)
        live.unregister(right)
        assertEquals(null, live.resolve("right", session))
        register("right", session, "replacement")
        assertFailsWith<DeviceMessageTransferException> { live.withLiveEndpoint(target) { error("stale") } }
        register("right", session, "duplicate")
        assertEquals(null, live.resolve("right", session))
        assertEquals(listOf(right), sent)
    }

    @Test
    fun neverPicksPeersByNameAndRejectsStaleOrAmbiguousConnections() {
        val left = SocketDevice("first", "Phone", "/", type = DeviceType.JVM)
        val right = SocketDevice("second", "Phone", "/", type = DeviceType.JVM)
        val session = DeviceTransportType.Session
        assertEquals("second", resolveMcpDevice(listOf(left, right), "second", session, false).id)
        assertFailsWith<McpAutomationException> { resolveMcpDevice(listOf(left, right), "Phone", session, false) }
        assertFailsWith<McpAutomationException> { resolveMcpDevice(listOf(left, left), "first", session, false) }
        for (state in listOf(ConnectType.New, ConnectType.Loading, ConnectType.Connect, ConnectType.Rejected)) {
            left.connectType = state
            assertFailsWith<McpAutomationException> { resolveMcpDevice(listOf(left), "first", session, true) }
        }
    }

    private suspend fun service(): McpDeviceAccessService {
        val roles = DeviceRoleState(db, driver)
        val rules = DevicePermissionState(db)
        withTimeout(3_000) { while (roles.roles.isEmpty() || rules.permissions.isEmpty()) delay(5) }
        return McpDeviceAccessService(db, driver, roles, rules, certificates)
    }

    private fun role(name: String, id: Long? = null) = buildJsonObject {
        put("requestId", "id")
        put("operation", if (id == null) "create_role" else "update_role")
        if (id != null) put("id", id)
        put("name", name)
        put("permissionIds", JsonArray(emptyList()))
    }

    @Test
    fun onlyApplyTheReviewedRoleAndNeverGrantAgainstAnUnknownSession(): Unit = runBlocking {
        val service = service()
        val initial = role("Camera")
        val plan = service.plan(caller, initial)
        assertFailsWith<McpAutomationException> { service.apply(caller, initial) }
        assertEquals("conflict", assertFailsWith<McpAutomationException> {
            service.apply(caller, role("Changed"), plan.version)
        }.code)
        assertEquals(2, db.deviceRoleQueries.selectAll().executeAsList().size)
        val id = service.apply(caller, initial, plan.version).long("id")
        assertEquals(3L, id)
        assertEquals(1, (service.list(caller, JsonObject(emptyMap()))["items"] as JsonArray).size)
        val edit = role("New", 3)
        val pending = service.plan(caller, edit)
        certificates.setTokenPermission("temporary", 3)
        assertEquals("permission_denied", assertFailsWith<McpAutomationException> {
            service.apply(caller, edit, pending.version)
        }.code)
        assertEquals("Camera", db.deviceRoleQueries.selectById(3).executeAsOne().name)
        assertTrue("temporary" !in pending.summary)
    }

    @Test
    fun roleVersionConflictsAndMissingScopesAreDenied(): Unit = runBlocking {
        val service = service()
        val initial = role("Old")
        service.apply(caller, initial, service.plan(caller, initial).version)
        val edit = role("Next", 3)
        val pending = service.plan(caller, edit)
        db.deviceRoleQueries.updateRoleById("User", null, 3).await()
        assertEquals("conflict", assertFailsWith<McpAutomationException> {
            service.apply(caller, edit, pending.version)
        }.code)
        assertEquals("permission_denied", assertFailsWith<McpAutomationException> {
            service.plan(caller.copy(scopes = setOf(McpTokenScope.DevicesRoles)), edit)
        }.code)
        assertEquals("User", db.deviceRoleQueries.selectById(3).executeAsOne().name)
    }
}
