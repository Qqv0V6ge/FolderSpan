package com.folderspan.service.mcp.tools

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationStore
import com.folderspan.ui.state.file.CopyDestination
import com.folderspan.ui.state.file.CopyEndpointIdentity
import com.folderspan.ui.state.file.CopyFileSnapshot
import com.folderspan.ui.state.file.DownloadConflictMode
import com.folderspan.ui.state.file.McpDownloadLease
import com.folderspan.ui.state.file.UrlDownloadItem
import com.folderspan.ui.state.file.UrlDownloadManager
import com.folderspan.ui.state.file.UrlDownloadPhase
import com.folderspan.ui.state.file.UrlDownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class McpDownloadToolsTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val db = createMcpHttpTestDatabase(driver)
    private val operations = McpOperationStore(db, driver)
    private val tokens = McpTokenRepository(db, driver)
    private val manager = Downloads()
    private val origin = "https://example.test:443"
    private val name = "folderspan_downloads_create"
    private val scopes = setOf(McpTokenScope.DownloadsCreate, McpTokenScope.FilesWrite,
        McpTokenScope.DownloadsControl, McpTokenScope.DownloadsRead, McpTokenScope.OperationsRead)
    private val args = buildJsonObject {
        put("requestId", "unique")
        put("url", "https://example.test/download?token=private-signature")
        put("fileName", "archive.zip")
        put("startImmediately", false)
        put("target", buildJsonObject {
            put("protocol", "Network")
            put("sourceId", "nas")
            put("path", "/downloads")
        })
    }

    private suspend fun caller(
        decision: McpAccessDecision = McpAccessDecision.Allow,
        expiresAt: Long? = null,
    ) = assertNotNull(tokens.authenticate(tokens.create("test", scopes, McpAccessPolicy(listOf(
        McpAccessRule("downloads.create", origin, decision, expiresAt = expiresAt),
        McpAccessRule("files.create", "nas", McpAccessDecision.Allow, "Network", "/downloads"),
        McpAccessRule("downloads.read", "own", McpAccessDecision.Allow),
        McpAccessRule("downloads.control", "own", McpAccessDecision.Allow),
    ))).token))

    private fun TestScope.access() = McpDownloadAccess({ manager }, backgroundScope, tokens, operations) { _, target ->
        val binding = CopyEndpointIdentity("mcp", target.endpoint, "identity", "/")
        val file = FileSimpleInfo.pathFileSimpleInfo(target.path).copy(
            protocol = target.endpoint.protocol, protocolId = target.endpoint.sourceId, isDirectory = true,
        )
        CopyDestination(CopyFileSnapshot(binding, file), "downloads", "nas")
    }

    @AfterTest
    fun close() = driver.close()

    @Test
    fun concurrentAdmissionDoesNotReadSourcesOrReturnSignedLinksAndOnlyDeliveryIsSuccess() = runTest {
        val caller = caller()
        val access = access()
        val registry = McpToolRegistry(operations = operations, downloads = access)
        val results = List(8) { async { registry.call(name, args, caller) } }.awaitAll()
        assertTrue(results.none { it.isError }, results.toString())
        val id = results.map { it.structuredContent?.get("operationId")?.jsonPrimitive?.content }.distinct().single()
        assertNotNull(id)
        assertEquals(1, manager.enqueued)
        assertEquals(UrlDownloadStatus.WaitingToStart, manager.tasks.value.single().status)
        assertFalse(access.list(caller, buildJsonObject {}).toString().contains("private-signature"))
        assertFalse(access.approvalSummary(args).contains("private-signature"))
        assertFalse(operations.audit().toString().contains("private-signature"))
        assertFalse(access.list(this@McpDownloadToolsTest.caller(), buildJsonObject {}).toString().contains("archive.zip"))
        var operation = assertNotNull(operations.get(caller, id))
        assertEquals("45", operation.details.downloadId)
        for ((state, expected) in listOf(
            UrlDownloadStatus.WaitingToStart to "waiting_conditions",
            UrlDownloadStatus.Running to "running",
            UrlDownloadStatus.NeedsDestination to "waiting_conditions",
            UrlDownloadStatus.Publishing to "running",
            UrlDownloadStatus.NeedsVerification to "uncertain",
            UrlDownloadStatus.Completed to "succeeded",
        )) {
            manager.update(state)
            operation = access.refresh(caller, operation)
            assertEquals(expected, operation.status)
        }
    }

    @Test
    fun lostAdmissionReplyFindsOneCommittedTaskWithoutStartingAgain() = runTest {
        val caller = caller()
        val access = access()
        val operation = operations.begin(caller, name, args, "unique").operation
        assertTrue(operations.transition(caller, operation.operationId, "accepted", "running"))
        access.create(caller, args)
        assertTrue(operations.transition(caller, operation.operationId, "running", "uncertain"))
        val recovered = access.refresh(caller, assertNotNull(operations.get(caller, operation.operationId)))
        assertEquals("45", recovered.details.downloadId)
        assertEquals("waiting_conditions", recovered.status)
        assertEquals(1, manager.enqueued)
    }

    @Test
    fun onlyExplicitApprovalMayAdmitTheTaskAndOnlySameOriginMayReplaceItsUrl() = runTest {
        val caller = caller(McpAccessDecision.Ask)
        val access = access()
        val approvals = McpApprovalQueue(operations, tokens, backgroundScope)
        val registry = McpToolRegistry(operations = operations, approvals = approvals, downloads = access)
        assertEquals("approval_required", assertFailsWith<McpAutomationException> { access.create(caller, args) }.code)
        val result = registry.call(name, args, caller)
        assertEquals("pending_approval", result.structuredContent?.get("status")?.jsonPrimitive?.content)
        assertEquals(0, manager.enqueued)
        assertTrue(approvals.respond(approvals.pending.value.single().operationId, true))
        assertEquals(1, manager.enqueued)
        manager.update(UrlDownloadStatus.NeedsSource)
        val update = buildJsonObject {
            put("requestId", "batch")
            put("items", buildJsonArray {
                for (url in listOf("https://elsewhere.test/archive", "https://example.test/new")) add(buildJsonObject {
                    put("action", "update_source")
                    put("id", "45")
                    put("url", url)
                })
            })
        }
        val response = registry.call("folderspan_downloads_control", update, caller)
        assertEquals("partial", response.structuredContent?.get("status")?.jsonPrimitive?.content)
        assertEquals(listOf("https://example.test/new"), manager.sources)
    }

    @Test
    fun unsupportedOverwriteAndLegacyHostsAreRejectedBeforeEnqueueing() = runTest {
        val caller = caller()
        val access = access()
        val registry = McpToolRegistry(operations = operations, downloads = access)
        val overwrite = buildJsonObject { args.forEach { (key, value) -> put(key, value) }; put("conflictMode", "overwrite") }
        assertEquals("unsupported", assertFailsWith<McpAutomationException> { access.authorizeCreate(caller, overwrite) }.code)
        manager.supportsMcpDelegation = false
        assertTrue(registry.list(caller).none { it.name == name })
        assertTrue(registry.call(name, args, caller).isError)
        assertEquals(0, manager.enqueued)
    }

    @Test
    fun browserLeaseNeverOutlivesRuleAndRevocationNotifiesHostWithoutWaitingForHeartbeat() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val expiry = Clock.System.now().toEpochMilliseconds() + 30_000L
            val caller = caller(expiresAt = expiry)
            manager.hosted = true
            val access = access()
            val registry = McpToolRegistry(operations = operations, downloads = access)
            assertFalse(registry.call(name, args, caller).isError)
            runCurrent()
            assertEquals(expiry, manager.updates.single().expiresAt)
            assertTrue(tokens.setEnabled(caller.lookupId, false))
            runCurrent()
            assertEquals(0L, manager.updates.last().expiresAt)
            assertEquals(manager.updates.first().copy(expiresAt = 0L), manager.updates.last())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun expiryDuringSuspendingAccessCheckCannotTurnIntoAFreshLease() = runTest {
        val started = Clock.System.now().toEpochMilliseconds()
        val caller = caller(expiresAt = started + 1_000L)
        val deadline = caller.webDownloadDeadline(origin, FileProtocol.Network, "nas", false, started)
        assertEquals(started + 1_000L, deadline.activeDownloadDeadline(started + 999L))
        assertEquals(0L, deadline.activeDownloadDeadline(started + 1_000L))
        assertEquals(0L, deadline.activeDownloadDeadline(started + 1_001L))
    }

    @Test
    fun requiresExplicitWebOriginAndRejectsEmbeddedCredentialsOrLoopbackAliases() {
        assertEquals(origin, downloadSourceOrigin("https://EXAMPLE.test/signed?sig=hidden"))
        assertEquals("http://[2001:db8::1]:80", downloadSourceOrigin("http://[2001:db8::1]/file"))
        for (url in listOf("file:///tmp/a", "http://user:pass@example.test", "http://127.0.0.1:9876",
            "http://127.1", "http://0x7f000001", "http://2130706433", "http://localhost.",
            "http://[::1]", "http://[::ffff:7f00:1]")) {
            assertFailsWith<McpAutomationException>(url) { downloadSourceOrigin(url) }
        }
    }

    private class Downloads : UrlDownloadManager {
        override var supportsMcpDelegation = true
        override var hosted = false
        override val tasks = MutableStateFlow<List<UrlDownloadItem>>(emptyList())
        val updates = mutableListOf<McpDownloadLease>()
        val sources = mutableListOf<String>()
        var enqueued = 0

        override fun supportsTarget(desk: DiskBase) = true
        override suspend fun task(id: String) = tasks.value.singleOrNull { it.id == id }
        override suspend fun taskByLease(leaseId: String) = tasks.value.singleOrNull { it.mcpLease?.leaseId == leaseId }
        override suspend fun refreshMcpLease(id: String, lease: McpDownloadLease): Boolean {
            updates += lease
            return true
        }

        override suspend fun enqueue(
            url: String, fileName: String, target: CopyDestination, startImmediately: Boolean,
            requestId: String, cookie: String, authorization: String, connections: Int, headers: Map<String, String>,
            conflictMode: DownloadConflictMode?, mcpLease: McpDownloadLease?,
        ): String {
            enqueued++
            assertFalse(startImmediately)
            assertEquals(DownloadConflictMode.KeepBoth, conflictMode)
            assertEquals(assertNotNull(mcpLease).leaseId, requestId)
            val location = target.directory.location
            tasks.value = listOf(UrlDownloadItem("45", fileName, location.path, "nas", FileProtocol.Network,
                UrlDownloadPhase.Download, UrlDownloadStatus.WaitingToStart, sourceId = location.protocolId, mcpLease = mcpLease))
            return "45"
        }

        fun update(status: UrlDownloadStatus) {
            tasks.value = listOf(tasks.value.single().copy(status = status))
        }

        override suspend fun updateSource(id: String, url: String, cookie: String, authorization: String, connections: Int,
            headers: Map<String, String>): Boolean {
            sources += url
            return true
        }

        override suspend fun startOrResume(id: String, status: UrlDownloadStatus, keepBoth: Boolean) = false
        override suspend fun pause(id: String) = false
        override suspend fun cancel(id: String) = false
        override suspend fun restart(id: String) = false
        override suspend fun openLocation(id: String) = Unit
    }
}
