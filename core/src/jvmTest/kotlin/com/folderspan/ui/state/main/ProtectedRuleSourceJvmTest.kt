package com.folderspan.ui.state.main

import com.folderspan.sync.rules.SyncRuleExtraction
import com.folderspan.sync.rules.SyncRulePackageError
import com.folderspan.sync.rules.SyncRulePackageException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProtectedRuleSourceJvmTest {
    private val source = ProtectedRuleSource("rule-1", "1.5.0", "artifact-2", "a".repeat(64))

    private fun task(id: Long = 0L) = SyncTask(
        id, "Archive", sourceType = SyncEndpointType.Local, sourcePath = "/private-source",
        targetType = SyncEndpointType.Local, targetPath = "/private-target",
        ownerDeviceId = "device", protectedRuleSource = source,
    )

    @Test
    fun localStoreEditsPatchesAndCopiesKeepOriginAndCannotBecomePersonalRules(): Unit = runBlocking {
        val directory = Files.createTempDirectory("rule-source")
        val store = TempSyncTaskStore(directory.resolve("state").toString())
        val state = SyncState(store) { SyncDeviceIdentity("device", "Desktop") }
        try {
            val original = store.saveTask(task().copy(
                sourcePath = Files.createDirectory(directory.resolve("source")).toString(),
                targetPath = Files.createDirectory(directory.resolve("target")).toString(),
            ))
            assertEquals(source, store.loadTasks().single().protectedRuleSource)
            state.tasks.add(original)
            val changed = state.createOrUpdateTask(original.copy(name = "Renamed", protectedRuleSource = null)).getOrThrow()
            assertEquals(source, changed.protectedRuleSource)
            val patched = store.updateOwnedSyncTask(changed) { it.copy(protectedRuleSource = null) }
            assertEquals(source, patched?.protectedRuleSource)
            state.duplicateTask(changed.id)
            withTimeout(5_000) { while (store.loadTasks().size != 2) delay(10) }
            for (copy in store.loadTasks()) {
                assertEquals(source, copy.protectedRuleSource)
                assertEquals(SyncRulePackageError.Protected,
                    assertFailsWith<SyncRulePackageException> { SyncRuleExtraction.extract(copy) }.error)
            }
        } finally {
            state.stop()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun missingReferenceAndCollidingOrdinaryIdNeverRemoveOrRescheduleProtectedLocalTasks() {
        val paid = task(3).copy(nextRunAt = 654, lastRunAt = 123, lastMessage = "local only")
        val ordinary = task(4).copy(protectedRuleSource = null)
        val collision = ordinary.copy(id = paid.id)
        val merged = mergeSyncTaskSnapshot(listOf(paid, ordinary), listOf(collision), "device", 999)
        assertEquals(listOf(paid), merged.tasks)
        assertEquals(setOf(4L), merged.deletedTaskIds)
        assertEquals(setOf(4L), merged.clearedRunTaskIds)
        assertTrue(mergeSyncTaskSnapshot(listOf(paid), emptyList(), "device", 999).deletedTaskIds.isEmpty())
        assertFailsWith<IllegalArgumentException> { mergeSyncTaskSnapshot(emptyList(), listOf(paid), "device", 999) }
    }

    @Test
    fun referenceFieldsRejectRawPathsAndUnscopedAccounts() {
        assertFailsWith<IllegalArgumentException> { source.copy(accountScope = "name@example.com") }
        assertFailsWith<IllegalArgumentException> { source.copy(artifactId = "/private/file.fsrule") }
        assertFailsWith<IllegalArgumentException> { source.copy(version = "bad/path") }
    }
}
