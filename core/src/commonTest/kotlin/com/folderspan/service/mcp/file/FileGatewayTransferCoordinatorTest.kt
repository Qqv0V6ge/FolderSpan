package com.folderspan.service.mcp.file

import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpActions
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpDeviceShareDto
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.automation.McpFileSharing
import com.folderspan.service.mcp.automation.McpLinkShareDto
import com.folderspan.service.mcp.tools.failurePage
import com.folderspan.service.mcp.tools.retrySelected
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import com.folderspan.ui.state.main.TestTaskFailureResultStore
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FileGatewayTransferCoordinatorTest {
    @Test
    fun everyDirectedEndpointCombinationCopiesThroughBoundedChunks() = runTest {
        val endpoints = listOf(
            FileEndpointRef(FileProtocol.Local),
            FileEndpointRef(FileProtocol.Share, "share"),
            FileEndpointRef(FileProtocol.Device, "device"),
            FileEndpointRef(FileProtocol.Network, "network"),
        )
        endpoints.forEach { sourceEndpoint ->
            endpoints.forEach { targetEndpoint ->
                val source = MemoryGateway(sourceEndpoint).apply { putFile("/payload.bin", ByteArray(19) { it.toByte() }) }
                val target = if (sourceEndpoint == targetEndpoint) source else MemoryGateway(targetEndpoint)
                target.putDirectory("/dest")
                val resolver = resolverFor(source, target)
                val report = FileGatewayTransferCoordinator(resolver, chunkBytes = 4).copy(
                    sources = listOf(FileLocator(sourceEndpoint, "/payload.bin")),
                    targetDirectory = FileLocator(targetEndpoint, "/dest"),
                )

                assertTrue(report.succeeded, "$sourceEndpoint -> $targetEndpoint: $report")
                assertEquals(19, target.fileBytes("/dest/payload.bin")?.size)
                assertTrue(target.maxWriteBytes <= 4)
            }
        }
    }

    @Test
    fun conflictPoliciesArePredictable() = runTest {
        suspend fun execute(policy: FileConflictPolicy): Pair<FileTransferReport, MemoryGateway> {
            val source = MemoryGateway(FileEndpointRef(FileProtocol.Local)).apply { putFile("/a.txt", "new".encodeToByteArray()) }
            val target = MemoryGateway(FileEndpointRef(FileProtocol.Device, "target")).apply {
                putFile("/a.txt", "old".encodeToByteArray())
            }
            val report = FileGatewayTransferCoordinator(resolverFor(source, target)).copy(
                listOf(FileLocator(source.endpoint, "/a.txt")),
                FileLocator(target.endpoint, "/"),
                policy,
            )
            return report to target
        }

        assertEquals(FileTransferItemStatus.Failed, execute(FileConflictPolicy.Error).first.items.single().status)
        assertEquals(FileTransferItemStatus.Skipped, execute(FileConflictPolicy.Skip).first.items.single().status)
        assertEquals("new", execute(FileConflictPolicy.Overwrite).second.fileBytes("/a.txt")?.decodeToString())
        val renamed = execute(FileConflictPolicy.Rename).second
        assertEquals("old", renamed.fileBytes("/a.txt")?.decodeToString())
        assertEquals("new", renamed.fileBytes("/a (1).txt")?.decodeToString())
    }

    @Test
    fun moveNeverDeletesBeforeCopyAndDeleteRetryDoesNotCopyAgain() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putFile("/safe.txt", "safe".encodeToByteArray())
            putFile("/retry.txt", "retry".encodeToByteArray())
        }
        val failingTarget = MemoryGateway(FileEndpointRef(FileProtocol.Share, "failing")).apply {
            failWrites = true
        }
        val failedCopy = FileGatewayTransferCoordinator(resolverFor(source, failingTarget)).move(
            listOf(FileLocator(source.endpoint, "/safe.txt")),
            FileLocator(failingTarget.endpoint, "/"),
        )
        assertEquals(FileTransferItemStatus.Failed, failedCopy.items.single().status)
        assertTrue(source.fileBytes("/safe.txt") != null)
        assertEquals(0, source.deleteCalls)

        val target = MemoryGateway(FileEndpointRef(FileProtocol.Network, "target"))
        source.failDeletes = true
        val coordinator = FileGatewayTransferCoordinator(resolverFor(source, target), chunkBytes = 2)
        val first = coordinator.move(
            listOf(FileLocator(source.endpoint, "/retry.txt")),
            FileLocator(target.endpoint, "/"),
        )
        assertEquals(FileTransferItemStatus.SourceDeleteFailed, first.items.single().status)
        val readsAfterCopy = source.readCalls
        assertEquals("retry", target.fileBytes("/retry.txt")?.decodeToString())

        source.failDeletes = false
        val retried = coordinator.retryDeleteSources(first)
        assertTrue(retried.succeeded)
        assertEquals(readsAfterCopy, source.readCalls, "delete-source retry must not repeat copy")
        assertFalse(source.fileBytes("/retry.txt") != null)
    }

    @Test
    fun deleteReturnsTaskIdBeforeBackgroundDeletionCompletes() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Share, "share")).apply {
            putFile("/delete.txt", "delete".encodeToByteArray())
            deleteGate = CompletableDeferred()
        }
        val resolver = resolverFor(source)
        val taskState = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val submitter = FileGatewayTaskSubmitter(
            taskState = taskState,
            coordinator = FileGatewayTransferCoordinator(resolver),
            scope = backgroundScope,
        )

        val taskId = submitter.submitDelete(listOf(FileLocator(source.endpoint, "/delete.txt")))
        val submitted = assertNotNull(taskState.getTask(taskId))
        assertEquals(TaskType.Delete, submitted.taskType)
        assertTrue(source.fileBytes("/delete.txt") != null)

        withTimeout(3_000) {
            while (source.deleteCalls == 0) yield()
        }
        assertTrue(source.fileBytes("/delete.txt") != null)
        source.deleteGate?.complete(Unit)
        withTimeout(3_000) {
            while (taskState.getTask(taskId)?.status != StatusEnum.SUCCESS) yield()
        }
        assertFalse(source.fileBytes("/delete.txt") != null)
    }

    @Test
    fun scopedTransferUsesItsOwnCoordinatorAndCannotRetryWithHostAuthority() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putFile("/scoped.txt", "scoped".encodeToByteArray())
            failDeletes = true
        }
        val target = MemoryGateway(FileEndpointRef(FileProtocol.Share, "target"))
        val state = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val submitter = FileGatewayTaskSubmitter(state, FileGatewayTransferCoordinator(FileEndpointResolver()), backgroundScope)
        val taskId = submitter.submitMove(listOf(FileLocator(source.endpoint, "/scoped.txt")), FileLocator(target.endpoint, "/"),
            restrictedCoordinator = FileGatewayTransferCoordinator(resolverFor(source, target)))
        assertEquals("true", assertNotNull(state.getTask(taskId)).values["pluginDirectoryScoped"])
        withTimeout(3_000) { while (source.deleteCalls == 0) yield() }
        assertEquals("scoped", target.fileBytes("/scoped.txt")?.decodeToString())
        source.failDeletes = false
        assertFalse(submitter.retryDeleteSources(taskId))
        assertEquals("scoped", source.fileBytes("/scoped.txt")?.decodeToString())
    }

    private fun limitedPrincipal(vararg extra: McpAccessRule) = McpTokenPrincipal(
        "owner", "File manager", setOf(McpTokenScope.FilesRead, McpTokenScope.FilesWrite),
        McpAccessPolicy(listOf(
            McpAccessRule("files.read", "source", McpAccessDecision.Allow, "Device", "/"),
            McpAccessRule("files.create", "target", McpAccessDecision.Allow, "Network", "/"),
            *extra,
        )),
        generation = 3L,
    )

    private val mayDelete = McpAccessRule("files.delete", "source", McpAccessDecision.Allow, "Device", "/")

    @Test
    fun delegatedMoveChecksAllActionsBeforeAdmittingOrWriting() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putFile("/item.txt", "one".encodeToByteArray())
        }
        val target = MemoryGateway(FileEndpointRef(FileProtocol.Network, "target")).apply {
            putFile("/item.txt", "two".encodeToByteArray())
        }
        val state = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val submitter = FileGatewayTaskSubmitter(state, FileGatewayTransferCoordinator(resolverFor(source, target)), backgroundScope)
        val allowOverwrite = McpAccessRule("files.overwrite", "target", McpAccessDecision.Ask, "Network", "/")
        val clients = listOf(
            limitedPrincipal() to "permission_denied",
            limitedPrincipal(mayDelete.copy(decision = McpAccessDecision.Ask)) to "approval_required",
            limitedPrincipal(mayDelete, allowOverwrite) to "approval_required",
        )
        for ((client, code) in clients) {
            val error = assertFailsWith<McpAutomationException> {
                submitter.submitAuthorizedMove(
                    listOf(FileLocator(source.endpoint, "/item.txt")), FileLocator(target.endpoint, "/"),
                    FileConflictPolicy.Overwrite, McpTransferGrant(client) { client },
                )
            }
            assertEquals(code, error.code)
        }
        assertEquals(0, source.readCalls)
        assertEquals(0, source.deleteCalls)
        assertEquals("two", target.fileBytes("/item.txt")?.decodeToString())
    }

    @Test
    fun revocationAfterCopyProtectsSourceAndDisablesUnscopedRetry() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putFile("/item.txt", "payload".encodeToByteArray())
        }
        val target = MemoryGateway(FileEndpointRef(FileProtocol.Network, "target"))
        val state = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val submitter = FileGatewayTaskSubmitter(state, FileGatewayTransferCoordinator(resolverFor(source, target)), backgroundScope)
        val client = limitedPrincipal(mayDelete)
        val grant = McpTransferGrant(client) { if (target.fileBytes("/item.txt") == null) client else null }
        val key = submitter.submitAuthorizedMove(
            listOf(FileLocator(source.endpoint, "/item.txt")), FileLocator(target.endpoint, "/"), FileConflictPolicy.Error, grant,
        )
        withTimeout(3_000) { while (state.getTask(key)?.status != StatusEnum.FAILURE) yield() }
        assertEquals("payload", target.fileBytes("/item.txt")?.decodeToString())
        assertEquals("payload", source.fileBytes("/item.txt")?.decodeToString())
        assertEquals(0, source.deleteCalls)
        assertFalse(submitter.retryDeleteSources(key))
        assertFailsWith<McpAutomationException> { submitter.retryAuthorizedDeleteSources(key, grant) }
        val replacement = client.copy(generation = client.generation + 1)
        assertFalse(submitter.retryAuthorizedDeleteSources(key, McpTransferGrant(replacement) { replacement }))
        assertEquals(0, source.deleteCalls)
    }

    @Test
    fun authorizedRetryChecksSourceVersionAndDoesNotCopyAgain() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putFile("/item.txt", "payload".encodeToByteArray())
            failDeletes = true
        }
        val target = MemoryGateway(FileEndpointRef(FileProtocol.Network, "target"))
        val client = limitedPrincipal(mayDelete)
        val transfer = FileGatewayTransferCoordinator(resolverFor(source, target), delegation = McpTransferGrant(client) { client })
        val first = transfer.move(listOf(FileLocator(source.endpoint, "/item.txt")), FileLocator(target.endpoint, "/"))
        assertEquals(1, first.sourceDeleteFailedCount)
        source.failDeletes = false
        source.putFile("/item.txt", "edited".encodeToByteArray())
        val retry = transfer.retryDeleteSources(first)
        assertEquals(1, retry.sourceDeleteFailedCount)
        assertEquals("edited", source.fileBytes("/item.txt")?.decodeToString())
        assertEquals("payload", target.fileBytes("/item.txt")?.decodeToString())
        assertEquals(1, source.readCalls)
    }

    @Test
    fun delegatedCleanupDoesNotDeleteChangedOrUnownedTargets() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putFile("/item.txt", "payload".encodeToByteArray())
        }
        val target = MemoryGateway(FileEndpointRef(FileProtocol.Network, "target"))
        val client = limitedPrincipal()
        val transfer = FileGatewayTransferCoordinator(
            resolverFor(source, target), chunkBytes = 2,
            delegation = McpTransferGrant(client) { if (source.readCalls == 0) client else null },
        )
        val result = transfer.copy(listOf(FileLocator(source.endpoint, "/item.txt")), FileLocator(target.endpoint, "/"))
        assertEquals(1, result.failedCount)
        assertEquals("permission_denied", result.items.single().errorCode)
        assertEquals(0, target.deleteCalls)
        assertEquals(0, target.maxWriteBytes)
    }

    @Test
    fun transferApprovalRequiresAnUnchangedPlanAndCanExecuteOnlyOnce() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putFile("/one", "A".encodeToByteArray())
            putFile("/two", "B".encodeToByteArray())
        }
        val target = MemoryGateway(FileEndpointRef(FileProtocol.Network, "target"))
        val state = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val submitter = FileGatewayTaskSubmitter(state, FileGatewayTransferCoordinator(resolverFor(source, target)), backgroundScope)
        val caller = limitedPrincipal(
            mayDelete.copy(decision = McpAccessDecision.Ask),
            McpAccessRule("files.list", "source", McpAccessDecision.Allow, "Device", "/"),
            McpAccessRule("files.list", "target", McpAccessDecision.Allow, "Network", "/"),
        )
        val grant = McpTransferGrant(caller) { caller }
        suspend fun prepare() = submitter.prepareTransferApproval(
            caller, listOf(FileLocator(source.endpoint, "/one"), FileLocator(source.endpoint, "/two")),
            FileLocator(target.endpoint, "/"), move = true, policy = FileConflictPolicy.Error,
        )
        val stale = prepare()
        source.metadataTime++
        assertEquals("conflict", assertFailsWith<McpAutomationException> { submitter.submitApproved(stale, grant) }.code)
        assertEquals(0, source.readCalls)
        assertEquals(0, source.deleteCalls)
        assertEquals(0, target.maxWriteBytes)
        val approved = prepare()
        assertTrue(approved.version != stale.version)
        assertTrue(approved.summary.contains("/one") && approved.summary.contains("/two"))
        val key = submitter.submitApproved(approved, grant)
        withTimeout(3_000) { while (state.getTask(key)?.status != StatusEnum.SUCCESS) yield() }
        assertEquals("A", target.fileBytes("/one")?.decodeToString())
        assertEquals("B", target.fileBytes("/two")?.decodeToString())
        assertEquals(2, source.deleteCalls)
        assertFailsWith<McpAutomationException> { submitter.submitApproved(approved, grant) }
        assertEquals(2, source.deleteCalls)
    }

    @Test
    fun directoryApprovalCannotAdoptNewChildrenOrUnverifiableFiles() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putDirectory("/photos")
            putFile("/photos/one", "A".encodeToByteArray())
        }
        val state = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val submitter = FileGatewayTaskSubmitter(state, FileGatewayTransferCoordinator(resolverFor(source)), backgroundScope)
        val caller = limitedPrincipal(
            mayDelete.copy(decision = McpAccessDecision.Ask),
            McpAccessRule("files.list", "source", McpAccessDecision.Allow, "Device", "/"),
        )
        suspend fun prepare() = submitter.prepareTransferApproval(
            caller, listOf(FileLocator(source.endpoint, "/photos")), null, false, FileConflictPolicy.Error,
        )
        val plan = prepare()
        source.putFile("/photos/two", "B".encodeToByteArray())
        assertFailsWith<McpAutomationException> { submitter.submitApproved(plan, McpTransferGrant(caller) { caller }) }
        source.metadataTime = 0
        assertEquals("unsupported", assertFailsWith<McpAutomationException> { prepare() }.code)
        assertEquals(0, source.deleteCalls)
    }

    @Test
    fun retryOneFailedDeleteStagePreservesOtherFailuresAndSkipsDuplicatingWork() = runTest {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putFile("/one", "A".encodeToByteArray())
            putFile("/two", "B".encodeToByteArray())
            failDeletes = true
        }
        val target = MemoryGateway(FileEndpointRef(FileProtocol.Network, "target"))
        val tasks = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val submitter = FileGatewayTaskSubmitter(tasks, FileGatewayTransferCoordinator(resolverFor(source, target)), backgroundScope)
        val client = limitedPrincipal(
            mayDelete, McpAccessRule("tasks.failures", "own", McpAccessDecision.Allow),
            McpAccessRule("tasks.retry", "own", McpAccessDecision.Allow),
        ).copy(scopes = McpActions.legacyScopes + setOf(McpTokenScope.TasksRetry, McpTokenScope.TasksFailures))
        val key = submitter.submitAuthorizedMove(
            listOf(FileLocator(source.endpoint, "/one"), FileLocator(source.endpoint, "/two")),
            FileLocator(target.endpoint, "/"), FileConflictPolicy.Error, McpTransferGrant(client) { client },
        )
        withTimeout(3_000) { while (tasks.getTask(key)?.status != StatusEnum.FAILURE) yield() }
        val until = kotlin.time.Clock.System.now().toEpochMilliseconds() + 1L
        val failures = client.failurePage(tasks, buildJsonObject {
            put("from", until - 3L * 24 * 60 * 60 * 1000)
            put("until", until)
            put("status", "source_delete_failed")
        }).items
        assertEquals(2, failures.size)
        source.failDeletes = false
        fun selections(item: String) = buildJsonArray {
            add(buildJsonObject {
                put("taskId", key)
                put("itemIds", buildJsonArray { add(item) })
            })
        }
        val selection = selections(failures.first().itemId)
        val first = client.retrySelected(tasks, submitter, selection) { client }
        assertEquals("queued", first.single().status)
        withTimeout(3_000) { while (tasks.getTask(key)?.status != StatusEnum.FAILURE) yield() }
        val remaining = client.failurePage(tasks, JsonObject(emptyMap())).items.single()
        assertEquals("invalid_state", client.retrySelected(tasks, submitter, selection) { client }.single().code)
        assertEquals("queued", client.retrySelected(tasks, submitter, selections(remaining.itemId)) { client }.single().status)
        withTimeout(3_000) { while (tasks.getTask(key)?.status != StatusEnum.SUCCESS) yield() }
        assertEquals(2, source.readCalls)
        assertEquals("A", target.fileBytes("/one")?.decodeToString())
        assertEquals("B", target.fileBytes("/two")?.decodeToString())
    }

    @Test
    fun pluginTransferRestrictsMetadataAndKeepsOnlyUntouchedFailuresForRetry() = runTest {
        val fixture = PluginFixture(backgroundScope)
        val state = fixture.state
        try {
            assertFailsWith<IllegalArgumentException> {
                fixture.submit("/a", extra = mapOf("pluginStarted" to "true"))
            }
            assertTrue(state.pluginTasks("example").isEmpty())
            fixture.target.putFile("/a", byteArrayOf(9))
            val key = fixture.submit("/missing", "/a", "/b", policy = FileConflictPolicy.Skip)
            state.awaitPluginTransferStopped(key)
            val task = state.pluginTasks("example").single()
            assertEquals(StatusEnum.FAILURE, task.status)
            assertEquals("true", task.values["pluginStarted"])
            assertEquals("3", task.values["pluginCompleted"])
            assertEquals("0", task.values["pluginRetry"])
            assertEquals("false", task.values["pluginUncertain"])
            assertEquals(task.values["mcpTransferReport"], task.values["pluginReport"])
            val report = Json.decodeFromString<FileTransferReport>(task.values.getValue("pluginReport"))
            assertEquals(1, report.failedCount)
            assertEquals(1, report.skippedCount)
            assertEquals(1, report.copiedCount)
            assertTrue(state.pluginTasks("other").isEmpty())
            assertFalse(state.claimPluginContinuation(task.withValue("pluginOwner", "other"), "next"))
            assertFalse(state.claimPluginContinuation(task.withValue("pluginRef", "other"), "next"))
            assertTrue(state.claimPluginContinuation(task, "next"))
            assertFalse(state.claimPluginContinuation(task, "another"))
            val restarted = TaskState(TestTaskFailureResultStore(), fixture.store)
            try {
                assertEquals("next", restarted.pluginTasks("example").single().values["pluginContinuation"])
                assertFalse(restarted.claimPluginContinuation(task, "again"))
            } finally { restarted.stop() }
        } finally { state.stop() }
    }

    @Test
    fun pluginMoveAndWriteFailuresWithSideEffectsRequireReview() = runTest {
        val fixture = PluginFixture(backgroundScope)
        val state = fixture.state
        try {
            fixture.source.failDeletes = true
            val moved = fixture.submit("/a", move = true)
            state.awaitPluginTransferStopped(moved)
            val receipt = assertNotNull(state.getTask(moved))
            val report = Json.decodeFromString<FileTransferReport>(receipt.values.getValue("pluginReport"))
            assertEquals(1, report.sourceDeleteFailedCount)
            assertEquals("true", receipt.values["pluginUncertain"])
            assertEquals("", receipt.values["pluginRetry"])
            assertFalse(fixture.submitter.retryDeleteSources(moved))
            assertFalse(state.claimPluginContinuation(receipt, "unsafe"))
            fixture.target.failWrites = true
            val copied = fixture.submit("/b", ref = "copy")
            state.awaitPluginTransferStopped(copied)
            val failed = assertNotNull(state.getTask(copied))
            assertEquals("true", failed.values["pluginUncertain"])
            assertEquals("", failed.values["pluginRetry"])
        } finally { state.stop() }
    }

    @Test
    fun pluginPauseWaitsForWriterAndRequiresTheMatchingSessionToResume() = runTest {
        val fixture = PluginFixture(backgroundScope)
        val state = fixture.state
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.target.onWrite = { entered.complete(Unit); release.await() }
        try {
            val key = fixture.submit("/a", "/b")
            entered.await()
            val running = assertNotNull(state.getTask(key))
            assertEquals("true", running.values["pluginUncertain"])
            assertEquals("0", running.values["pluginCompleted"])
            state.requestPause(running)
            assertFalse(state.pluginTransferPaused(key))
            assertFalse(state.resumePluginTransfer(assertNotNull(state.getTask(key))))
            release.complete(Unit)
            withTimeout(3_000) { while (!state.pluginTransferPaused(key)) yield() }
            val paused = assertNotNull(state.getTask(key))
            assertEquals("1", paused.values["pluginCompleted"])
            assertEquals("false", paused.values["pluginUncertain"])
            assertEquals(1, Json.decodeFromString<FileTransferReport>(paused.values.getValue("pluginReport")).copiedCount)
            state.requestResume(paused.copy(values = emptyMap()))
            assertFalse(state.canContinueTask(paused))
            assertFalse(state.claimPluginContinuation(paused, "next"))
            assertFalse(state.resumePluginTransfer(paused.withValue("pluginOwner", "other")))
            assertTrue(state.pluginTransferPaused(key))
            assertTrue(state.resumePluginTransfer(paused))
            state.awaitPluginTransferStopped(key)
            val finished = assertNotNull(fixture.store.loadTaskSnapshot(key))
            assertEquals(StatusEnum.SUCCESS, finished.status)
            assertEquals("2", finished.values["pluginCompleted"])
            assertEquals(finished.values["mcpTransferReport"], finished.values["pluginReport"])
        } finally {
            release.complete(Unit)
            state.stop()
        }
    }

    @Test
    fun pluginCancellationKeepsQueuedReceiptAndWaitsForAnInFlightWrite() = runTest {
        val fixture = PluginFixture(backgroundScope)
        val state = fixture.state
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.target.onWrite = { entered.complete(Unit); withContext(NonCancellable) { release.await() } }
        try {
            val writing = fixture.submit("/a")
            entered.await()
            val queued = fixture.submit("/b", ref = "queued")
            val pending = assertNotNull(fixture.store.loadTaskSnapshot(queued))
            assertEquals("0", pending.values["pluginCompleted"])
            assertEquals("owner", pending.values["pluginOwner"])
            assertEquals("selection", pending.values["pluginSelection"])
            assertEquals("123", pending.values["pluginCreated"])
            assertFalse("pluginStarted" in pending.values)
            state.requestCancel(pending)
            state.awaitPluginTransferStopped(queued)
            val cancelled = assertNotNull(state.getTask(queued))
            assertEquals(StatusEnum.FAILURE, cancelled.status)
            assertEquals("true", cancelled.values["pluginCancelled"])
            assertFalse(state.claimPluginContinuation(cancelled, "cancelled"))
            state.requestCancel(assertNotNull(state.getTask(writing)))
            val stopped = async(start = CoroutineStart.UNDISPATCHED) { state.awaitPluginTransferStopped(writing) }
            assertFalse(stopped.isCompleted)
            release.complete(Unit)
            stopped.await()
            assertEquals("true", assertNotNull(state.getTask(writing)).values["pluginCancelled"])
            assertEquals(2, state.pluginTasks("example").size)
            assertTrue(state.deleteTaskRecordOnly(queued))
            assertEquals(writing, state.pluginTasks("example").single().key)
        } finally {
            release.complete(Unit)
            state.stop()
        }
    }

    @Test
    fun pluginShutdownLeavesQueuedCheckpointWithoutUserCancellation() = runTest {
        val fixture = PluginFixture(backgroundScope)
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        fixture.target.onWrite = { entered.complete(Unit); gate.await() }
        val writing = fixture.submit("/a")
        entered.await()
        val queued = fixture.submit("/b", ref = "waiting")
        fixture.state.stop()
        fixture.state.awaitPluginTransferStopped(queued)
        val restarted = TaskState(TestTaskFailureResultStore(), fixture.store)
        try {
            val waiting = assertNotNull(restarted.getTask(queued))
            assertEquals("0", waiting.values["pluginCompleted"])
            assertFalse("pluginCancelled" in waiting.values)
            val interrupted = assertNotNull(restarted.getTask(writing))
            assertEquals("true", interrupted.values["pluginUncertain"])
            assertFalse("pluginCancelled" in interrupted.values)
        } finally { restarted.stop() }
    }

    private inner class PluginFixture(scope: CoroutineScope) {
        val source = MemoryGateway(FileEndpointRef(FileProtocol.Device, "source")).apply {
            putFile("/a", byteArrayOf(1))
            putFile("/b", byteArrayOf(2))
        }
        val target = MemoryGateway(FileEndpointRef(FileProtocol.Share, "target"))
        val store = TestTaskRuntimePersistenceStore()
        val state = TaskState(TestTaskFailureResultStore(), store)
        val submitter = FileGatewayTaskSubmitter(state, FileGatewayTransferCoordinator(FileEndpointResolver()), scope)
        fun submit(
            vararg paths: String,
            move: Boolean = false,
            policy: FileConflictPolicy = FileConflictPolicy.Error,
            ref: String = "original",
            extra: Map<String, String> = emptyMap(),
        ) = submitter.submitPluginTransfer(
            "example", move, paths.map { FileLocator(source.endpoint, it) }, FileLocator(target.endpoint, "/"),
            policy, FileGatewayTransferCoordinator(resolverFor(source, target)),
            mapOf("pluginRef" to ref, "pluginOwner" to "owner", "pluginSelection" to "selection", "pluginCreated" to "123") + extra,
        )
    }

    @Test
    fun taskSubmitterRejectsProtectedLocalPathBeforeTaskCreation() = runTest {
        val share = MemoryGateway(FileEndpointRef(FileProtocol.Share, "share"))
        val resolver = resolverFor(share)
        val taskState = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val submitter = FileGatewayTaskSubmitter(
            taskState = taskState,
            coordinator = FileGatewayTransferCoordinator(resolver),
            scope = backgroundScope,
        )

        val separator = PathUtils.getPathSeparator()
        val protectedPath = PathUtils.getCachePath().trimEnd('/', '\\') +
            separator + "mcp-file-staging" + separator + "secret.tmp"
        val error = assertFailsWith<FileEndpointException> {
            submitter.submitDelete(
                listOf(FileLocator(FileEndpointRef(FileProtocol.Local), protectedPath))
            )
        }

        assertEquals(FileEndpointErrorCode.PermissionDenied, error.code)
        assertTrue(taskState.tasks.isEmpty())
    }

    @Test
    fun fileFacadeDelegatesLinkAndDeviceSharing() = runTest {
        val gateway = MemoryGateway(FileEndpointRef(FileProtocol.Share, "share"))
        val resolver = resolverFor(gateway)
        val sharing = RecordingFileSharing()
        val facade = McpFileFacade(
            resolver = resolver,
            reader = FileContentReader(resolver),
            submitter = FileGatewayTaskSubmitter(
                taskState = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore()),
                coordinator = FileGatewayTransferCoordinator(resolver),
                scope = backgroundScope,
            ),
            sharing = sharing,
        )
        val locator = FileLocator(gateway.endpoint, "/report.txt")

        val link = facade.shareLink(listOf(locator), allowHidden = true, allowUpload = true)
        val device = facade.shareDevice(listOf(locator), deviceId = "device-a", allowHidden = false)

        assertEquals(listOf("https://192.168.1.2/share"), link.urls)
        assertTrue(link.allowHidden && link.allowUpload)
        assertEquals("device-a", device.deviceId)
        assertEquals("accepted", device.status)
        assertEquals(listOf("link", "device"), sharing.calls)
    }

    private fun resolverFor(vararg gateways: MemoryGateway): FileEndpointResolver {
        val resolver = FileEndpointResolver()
        gateways.groupBy { it.endpoint.protocol }.forEach { (protocol, candidates) ->
            resolver.register(protocol) { sourceId -> candidates.firstOrNull { it.endpoint.sourceId == sourceId } }
        }
        return resolver
    }
}

private class MemoryGateway(
    override val endpoint: FileEndpointRef,
) : FileEndpointGateway {
    override val pathSeparator: String = "/"
    override val permissions = FileEndpointPermissions(true, true, true, true, true)
    private val files = mutableMapOf<String, ByteArray>()
    private val directories = mutableSetOf("/")
    var failWrites = false
    var onWrite: suspend () -> Unit = {}
    var failDeletes = false
    var deleteGate: CompletableDeferred<Unit>? = null
    var readCalls = 0
    var deleteCalls = 0
    var maxWriteBytes = 0
    var metadataTime = 10L

    fun putFile(path: String, bytes: ByteArray) {
        files[path] = bytes
    }

    fun putDirectory(path: String) {
        directories += path
    }

    fun fileBytes(path: String): ByteArray? = files[path]

    override suspend fun list(path: String): Result<List<FileEndpointEntry>> = runCatching {
        if (path !in directories) error("not found")
        val prefix = path.trimEnd('/') + "/"
        val children = buildList {
            directories.filter { it != path && it.startsWith(prefix) && !it.removePrefix(prefix).contains('/') }
                .forEach { add(entry(it, true, 0L)) }
            files.filterKeys { it.startsWith(prefix) && !it.removePrefix(prefix).contains('/') }
                .forEach { (child, bytes) -> add(entry(child, false, bytes.size.toLong())) }
        }
        children.sortedBy { it.name }
    }

    override suspend fun info(path: String): Result<FileEndpointEntry> = runCatching {
        when {
            path in directories -> entry(path, true, 0L)
            path in files -> entry(path, false, files.getValue(path).size.toLong())
            else -> throw FileEndpointException(FileEndpointErrorCode.NotFound, "file not found")
        }
    }

    override suspend fun readRange(path: String, offset: Long, length: Int): Result<FileRangeResult> = runCatching {
        readCalls++
        val bytes = files.getValue(path)
        val end = minOf(bytes.size, offset.toInt() + length)
        FileRangeResult(bytes.copyOfRange(offset.toInt(), end), bytes.size.toLong(), offset)
    }

    override suspend fun rename(path: String, newName: String): Result<FileEndpointEntry> = Result.failure(UnsupportedOperationException())

    override suspend fun createDirectory(path: String): Result<FileEndpointEntry> = runCatching {
        if (!directories.add(path)) error("exists")
        entry(path, true, 0L)
    }

    override suspend fun createFile(path: String): Result<FileEndpointEntry> = runCatching {
        if (path in files || path in directories) error("exists")
        files[path] = byteArrayOf()
        entry(path, false, 0L)
    }

    override suspend fun delete(path: String): Result<Boolean> = runCatching {
        deleteCalls++
        deleteGate?.await()
        if (failDeletes) error("delete failed")
        files.remove(path) != null || directories.remove(path)
    }

    override suspend fun writeRange(path: String, fileSize: Long, offset: Long, bytes: ByteArray): Result<Boolean> = runCatching {
        onWrite()
        if (failWrites) error("write failed")
        maxWriteBytes = maxOf(maxWriteBytes, bytes.size)
        val target = files.getOrPut(path) { ByteArray(fileSize.toInt()) }
        bytes.copyInto(target, offset.toInt())
        true
    }

    private fun entry(path: String, directory: Boolean, size: Long): FileEndpointEntry = FileEndpointEntry(
        name = if (path == "/") "/" else path.substringAfterLast('/'),
        path = path,
        isDirectory = directory,
        mimeType = "",
        size = if (directory) -1L else size,
        createdAt = 0L,
        updatedAt = metadataTime,
        endpoint = endpoint,
        permissions = permissions,
        isHidden = false,
        isSymbolicLink = false,
        isSymbolicLinkKnown = true,
    )
}

private class RecordingFileSharing : McpFileSharing {
    val calls = mutableListOf<String>()

    override suspend fun shareLink(
        locators: List<FileLocator>,
        allowHidden: Boolean,
        allowUpload: Boolean,
    ): McpLinkShareDto {
        calls += "link"
        return McpLinkShareDto(
            urls = listOf("https://192.168.1.2/share"),
            expiresAt = 1L,
            allowHidden = allowHidden,
            allowUpload = allowUpload,
            fileCount = locators.size,
            tlsFingerprintSha256 = "fingerprint",
        )
    }

    override suspend fun shareDevice(
        locators: List<FileLocator>,
        deviceId: String,
        allowHidden: Boolean,
    ): McpDeviceShareDto {
        calls += "device"
        return McpDeviceShareDto(
            operationId = "share-1",
            deviceId = deviceId,
            status = "accepted",
            fileCount = locators.size,
        )
    }
}
