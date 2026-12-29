package com.folderspan.ui.state.main

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.utils.ProtoBufCodec
import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class McpSyncDelegationTest {
    private val caller = McpTokenPrincipal(
        "local-token-identifier", "AI",
        setOf(McpTokenScope.SyncManage, McpTokenScope.SyncRun, McpTokenScope.SyncDetails,
            McpTokenScope.FilesRead, McpTokenScope.FilesWrite),
        McpAccessPolicy(listOf(
            McpAccessRule("sync.manage", "create", McpAccessDecision.Allow),
            McpAccessRule("sync.run", "create", McpAccessDecision.Allow),
            McpAccessRule("sync.details", "own", McpAccessDecision.Allow),
            McpAccessRule("files.list", "phone", McpAccessDecision.Allow, "Device", "/photos"),
            McpAccessRule("files.read", "phone", McpAccessDecision.Allow, "Device", "/photos"),
            McpAccessRule("files.list", "nas", McpAccessDecision.Allow, "Network", "/backup"),
            McpAccessRule("files.create", "nas", McpAccessDecision.Allow, "Network", "/backup"),
        )), 2L,
    )
    private val definition = SyncTask(
        id = 0L, name = "Daily", sourceType = SyncEndpointType.Device, sourceRef = "phone", sourcePath = "/photos",
        targetType = SyncEndpointType.Network, targetRef = "nas", targetPath = "/backup",
        scheduleType = SyncScheduleType.Daily, scheduleTimeMinutes = 1320, requireWifi = true,
        conflictPolicy = SyncConflictPolicy.Skip, ownerDeviceId = "here",
    )

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun rollbackReaderSkipsDelegatedSchedulesAndStillLoadsTheOriginalTask(): Unit = runBlocking {
        val root = Files.createTempDirectory("mcp-upgrade")
        val store = TempSyncTaskStore(root.toString())
        val state = SyncState(store) { SyncDeviceIdentity("here", "Local") }
        try {
            val directory = Files.createDirectories(root.resolve("tasks"))
            // Published v1.0.1 fixture, not a task serialized by the current model.
            val old = "CAcSBmxlZ2FjeRgBIAAqADIHL3NvdXJjZTgAQgBKBy90YXJnZXRQAVgBYgBoAHgAgAEBiAE8kAEAmAHSCaABAKoBALABCrgBFA=="
            val original = Files.writeString(directory.resolve("task-7.pb64"), old)
            assertEquals("legacy", store.loadTasks().single().name)
            val delegated = state.bindMcpTask(definition, caller, recurring = true).sealMcpDefinition()
            val saved = store.saveTask(delegated)
            val delegatedFile = directory.resolve("task-${saved.id}.pb64")
            val bytes = Files.readString(delegatedFile)
            fun legacyRead(text: String) = runCatching {
                ProtoBufCodec.decode<SyncTask>(Base64.decode(text.trim()))
            }.getOrNull()
            assertEquals(listOf(7L), listOf(original, delegatedFile).mapNotNull {
                legacyRead(Files.readString(it))?.id
            })
            val upgraded = TempSyncTaskStore(root.toString()).loadTasks()
            assertEquals(setOf(7L, saved.id), upgraded.map { it.id }.toSet())
            assertEquals(saved, upgraded.single { it.id == saved.id })
            val grant = checkNotNull(saved.mcpDelegation)
            for (oneTime in listOf(grant.copy(temporary = true), grant.copy(operationId = "preview-request"))) {
                assertFailsWith<IllegalArgumentException> { store.saveTask(saved.copy(mcpDelegation = oneTime)) }
            }
            assertEquals(bytes, Files.readString(delegatedFile))
            Files.writeString(delegatedFile, "mcp1:invalid-metadata:" + bytes.substringAfterLast(':'))
            assertEquals(7L, store.loadTasks().single().id)
            assertEquals(old, Files.readString(original))
            Files.delete(root.resolve("meta.pb64"))
            val restored = store.saveTask(definition.copy(enabled = false))
            assertNotEquals(saved.id, restored.id)
            assertTrue(Files.readString(delegatedFile).startsWith("mcp1:invalid-metadata:"))
        } finally {
            state.stop()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun localGrantSurvivesRestartButNotExportOrDefinitionChanges(): Unit = runBlocking {
        val root = Files.createTempDirectory("delegated-sync")
        try {
            val store = TempSyncTaskStore(root.toString())
            val state = SyncState(store) { SyncDeviceIdentity("here", "Local") }
            val draft = state.bindMcpTask(definition, caller, recurring = true)
            val saved = store.saveTask(draft.sealMcpDefinition())
            val restored = TempSyncTaskStore(root.toString()).loadTasks().single()
            assertTrue(saved.id > 0L)
            assertEquals(saved, restored)
            assertEquals(restored.mcpFingerprint(), restored.mcpDelegation?.fingerprint)
            assertNotEquals(restored.mcpFingerprint(), restored.copy(targetRef = "other").mcpFingerprint())
            assertFalse(Json.encodeToString(restored).contains(caller.lookupId))
            assertEquals(McpAccessDecision.Allow, caller.syncDecision("sync.run", restored))
            assertEquals(McpAccessDecision.Allow, caller.syncDecision("sync.details", restored))
            assertEquals(McpAccessDecision.Deny, caller.copy(generation = 3L).syncDecision("sync.run", restored))
            val replacement = restored.copy(targetRef = "remote", mcpDelegation = null)
            val merged = mergeSyncTaskSnapshot(listOf(restored), listOf(replacement), "here", 1_000L)
            assertEquals(listOf(restored), merged.tasks)
            assertTrue(merged.deletedTaskIds.isEmpty())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun oneTimeConsentCannotStartAnAutomaticPlanOrBypassNestedDenials(): Unit = runBlocking {
        val root = Files.createTempDirectory("one-time-sync")
        try {
            val state = SyncState(TempSyncTaskStore(root.toString())) { SyncDeviceIdentity("here", "Local") }
            assertFalse(state.bindMcpTask(definition, caller, recurring = false).enabled)
            for (change in listOf(
                definition.copy(conflictPolicy = SyncConflictPolicy.Replace),
                definition.copy(mode = SyncMode.Mirror),
                definition.copy(targetRef = "other"),
                definition.copy(sourcePath = "/photos-other"),
            )) {
                assertFailsWith<McpAutomationException> { state.bindMcpTask(change, caller, recurring = true) }
            }
            val denial = McpAccessRule("files.read", "phone", McpAccessDecision.Deny, "Device", "/photos/private")
            val limited = caller.copy(policy = McpAccessPolicy(caller.policy.rules + denial))
            assertFailsWith<McpAutomationException> { state.bindMcpTask(definition, limited, recurring = true) }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
