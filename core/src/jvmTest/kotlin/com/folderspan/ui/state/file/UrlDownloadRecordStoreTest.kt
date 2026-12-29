package com.folderspan.ui.state.file

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.download.db.DownloadDatabase
import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.network.StorageContentEntryReference
import com.folderspan.service.network.StorageReference
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef
import com.folderspan.ui.state.main.TaskType
import com.folderspan.settings.MemoryStringSecretVault
import com.folderspan.settings.SensitiveSettings
import com.folderspan.test.createInMemorySettings
import com.folderspan.utils.ProtoBufCodec
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class UrlDownloadRecordStoreTest {
    private val fileSystem = FileSystem.SYSTEM
    private val plaintext = createInMemorySettings()
    private val vault = MemoryStringSecretVault()
    private val protectedSettings = SensitiveSettings(plaintext, vault)
    private val source = UrlDownloadSource(
        url = "https://example.test/archive.zip?token=source-token",
        cookie = "session=secret-cookie",
        authorization = "Bearer secret-authorization",
    )
    private val target = UrlDownloadDestination(
        runtimeId = "desktop",
        directory = TaskRuntimeEndpointRef(FileProtocol.Device, "device-42", "/allowed/folder"),
        fileName = "archive.zip",
    )

    @Test
    fun waitingTaskStaysIdleAfterRestartAndKeepsExactDestination() = withStoreDirectory { directory ->
        val original = open(directory).create(12, target, startImmediately = false, source = source)
        val reopened = open(directory)
        assertEquals(listOf(original), reopened.restore())
        assertNull(reopened.transition(12, UrlDownloadAction.Dispatch))
        assertEquals(UrlDownloadStatus.Queued, reopened.transition(12, UrlDownloadAction.Start)?.status)
        assertEquals(target, assertNotNull(reopened.transition(12, UrlDownloadAction.Dispatch)).destination)
    }

    @Test
    fun storageReferenceRoundTripsThroughSqlite() = withStoreDirectory { directory ->
        val reference = StorageReference("id:folder", parentId = "id:parent",
            content = StorageContentEntryReference("vault", "entry"))
        val destination = target.copy(directory = target.directory.copy(
            protocol = FileProtocol.Network, storageReference = reference,
        ))
        val store = open(directory)
        store.create(12, destination, startImmediately = false, source = source)
        store.close()
        val reopened = open(directory)
        try {
            assertEquals(destination, reopened.restore().single().destination)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun deliveryRestoresAndRequiresConfirmationAfterInterruptedPublication() = withStoreDirectory { directory ->
        val store = open(directory)
        store.create(12, target, startImmediately = true, source = source)
        assertNotNull(store.transition(12, UrlDownloadAction.Dispatch))
        assertNull(store.transition(12, UrlDownloadAction.BeginPublication))
        assertNotNull(store.transition(12, UrlDownloadAction.SourceVerified))
        assertNotNull(store.transition(12, UrlDownloadAction.Dispatch))
        assertNotNull(store.transition(12, UrlDownloadAction.BeginPublication))

        val reopened = open(directory)
        val recovered = reopened.restore().single()
        assertEquals(UrlDownloadPhase.Delivery, recovered.phase)
        assertEquals(UrlDownloadStatus.NeedsVerification, recovered.status)
        assertNull(reopened.transition(12, UrlDownloadAction.Cancel))
        assertEquals(UrlDownloadStatus.Completed, reopened.transition(12, UrlDownloadAction.PublicationConfirmed)?.status)
    }

    @Test
    fun nameConflictWaitsForAnExplicitSupportedChoiceAfterRestart() = withStoreDirectory { directory ->
        val store = open(directory)
        store.create(12, target.copy(conflictMode = DownloadConflictMode.Ask), startImmediately = true, source = source)
        assertNotNull(store.transition(12, UrlDownloadAction.Dispatch))
        assertNotNull(store.transition(12, UrlDownloadAction.SourceVerified))
        assertNotNull(store.transition(12, UrlDownloadAction.Dispatch))
        assertTrue(assertNotNull(store.transition(12, UrlDownloadAction.WaitForNameConflict)).nameConflict)

        val reopened = open(directory)
        val waiting = reopened.restore().single()
        assertTrue(waiting.nameConflict)
        assertEquals(UrlDownloadStatus.NeedsDestination, waiting.status)
        assertEquals(DownloadConflictMode.Ask, waiting.destination.conflictMode)
        assertNull(reopened.transition(12, UrlDownloadAction.Resume))
        assertNull(reopened.resolveNameConflict(12, DownloadConflictMode.Overwrite))
        val queued = assertNotNull(reopened.resolveNameConflict(12, DownloadConflictMode.KeepBoth))
        assertFalse(queued.nameConflict)
        assertEquals(UrlDownloadStatus.Queued, queued.status)
        assertEquals(UrlDownloadPhase.Delivery, queued.phase)
        assertEquals(DownloadConflictMode.KeepBoth, queued.destination.conflictMode)
    }

    @Test
    fun interruptedDownloadPausesAndDoesNotChangeLegacyTaskSnapshot() = withStoreDirectory { directory ->
        // TaskType.Copy, key 7, StatusEnum.SUCCESS in the released protobuf layout.
        val snapshot = byteArrayOf(8, 0, 16, 7, 24, 0)
        val legacy = directory / "released-task.pb"
        fileSystem.write(legacy) { write(snapshot) }
        val downloads = directory / "downloads"
        val store = open(downloads)
        store.create(12, target, startImmediately = true, source = source)
        assertNotNull(store.transition(12, UrlDownloadAction.Dispatch))
        assertEquals(UrlDownloadStatus.Paused, open(downloads).restore().single().status)
        val bytes = fileSystem.read(legacy) { readByteArray() }
        assertContentEquals(snapshot, bytes)
        assertEquals(Task(TaskType.Copy, key = 7, status = StatusEnum.SUCCESS), ProtoBufCodec.decode<Task>(bytes))
    }

    @Test
    fun refusesToReplaceAnExistingRecord() = withStoreDirectory { directory ->
        val store = open(directory)
        val original = store.create(12, target, startImmediately = false, source = source)
        assertFails { store.create(12, target.copy(fileName = "other.zip"), startImmediately = true, source = source) }
        assertEquals(listOf(original), open(directory).restore())
    }

    @Test
    fun sourceSecretsAreRestoredOnlyFromTheProtectedStoreAndClearedOnCancellation() =
        withStoreDirectory { directory ->
            val original = open(directory)
            original.create(12, target, startImmediately = true, source = source)
            val recordText = fileSystem.read(directory / DOWNLOAD_DATABASE_NAME) { readByteArray().decodeToString() }
            for (secret in listOf(source.url, source.cookie, source.authorization)) {
                assertFalse(recordText.contains(secret))
                assertFalse(source.toString().contains(secret))
            }
            assertTrue(plaintext.keys.isEmpty())
            assertEquals(1, vault.keys().size)
            val reopened = open(directory)
            assertNotNull(reopened.transition(12, UrlDownloadAction.Dispatch))
            assertEquals(source.url, reopened.loadSource(12)?.url)
            assertEquals(source.cookie, reopened.loadSource(12)?.cookie)
            assertEquals(source.authorization, reopened.loadSource(12)?.authorization)
            assertNotNull(reopened.transition(12, UrlDownloadAction.Cancel))
            assertNull(reopened.loadSource(12))
            assertTrue(vault.keys().isEmpty())
        }

    @Test
    fun unavailableProtectionRequiresUserInputAfterRestart() = withStoreDirectory { directory ->
        fun openWithoutProtection() = UrlDownloadRecordStore(fileSystem, directory, UrlDownloadSourceStore(null))
        openWithoutProtection().create(12, target, startImmediately = true, source = source)

        val reopened = openWithoutProtection()
        assertEquals(UrlDownloadStatus.NeedsSource, reopened.transition(12, UrlDownloadAction.Dispatch)?.status)
        assertNull(reopened.loadSource(12))
        assertNotNull(reopened.supplySource(12, source))
        assertNotNull(reopened.transition(12, UrlDownloadAction.Resume))
        assertEquals(UrlDownloadStatus.Running, reopened.transition(12, UrlDownloadAction.Dispatch)?.status)
        assertEquals(source.url, reopened.loadSource(12)?.url)
        assertNotNull(reopened.transition(12, UrlDownloadAction.SourceVerified))
        assertNull(reopened.loadSource(12))
    }

    @Test
    fun sourceReplacementKeepsOldBytesUntilRestartIsConfirmed() = withStoreDirectory { directory ->
        val original = open(directory)
        original.create(12, target, startImmediately = true, source = source)
        assertNotNull(original.transition(12, UrlDownloadAction.Dispatch))
        val parts = original.rangeStore(12).partsDirectory
        val untouched = original.rangeStore(13).partsDirectory
        fileSystem.createDirectories(parts)
        fileSystem.createDirectories(untouched)
        assertNotNull(original.transition(12, UrlDownloadAction.RequireRestart))

        val reopened = open(directory)
        assertEquals(UrlDownloadStatus.NeedsRestart, reopened.restore().single().status)
        val replacement = UrlDownloadSource("https://example.test/new.zip")
        assertNotNull(reopened.supplySource(12, replacement))
        assertNull(reopened.transition(12, UrlDownloadAction.Resume))
        assertTrue(fileSystem.exists(parts))
        assertEquals(UrlDownloadStatus.Queued, reopened.transition(12, UrlDownloadAction.ConfirmRestart)?.status)
        assertFalse(fileSystem.exists(parts))
        assertTrue(fileSystem.exists(untouched))
        assertEquals(replacement.url, reopened.loadSource(12)?.url)
    }

    @Test
    fun rollbackReaderCannotActivateDelegatedWorkOrDiscardItAsHistory() = withStoreDirectory { directory ->
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        DownloadDatabase.Schema.create(driver)
        val raw = DownloadDatabase(driver).downloadsQueries
        val sources = UrlDownloadSourceStore(null)
        val store = UrlDownloadRecordStore(fileSystem, directory, sources, driver)
        val lease = McpDownloadLease("a".repeat(64), 3, "c".repeat(32), Long.MAX_VALUE, "https://example.test:443", false)
        try {
            val ordinary = store.create(1L, target, false, source)
            val delegated = store.create(2L, target, false, source, lease)
            assertEquals("WaitingToStart", raw.task(1L).executeAsOne().status)
            fun checkLegacyView() {
                val row = raw.task(2L).executeAsOne()
                val legacy = delegated.copy(status = UrlDownloadStatus.valueOf(row.status),
                    phase = UrlDownloadPhase.valueOf(row.phase), mcpLease = null)
                assertEquals(UrlDownloadStatus.Cancelled, legacy.afterRestart().status)
                for (action in listOf(UrlDownloadAction.Start, UrlDownloadAction.Resume, UrlDownloadAction.Dispatch,
                    UrlDownloadAction.ConfirmRestart, UrlDownloadAction.BeginPublication, UrlDownloadAction.PublicationAbsent)) {
                    assertNull(legacy.transition(action), action.name)
                }
                assertNull(row.history_order)
                assertTrue(raw.pendingCleanup().executeAsList().isEmpty())
                assertEquals(0L, store.historyCounts().cancelled)
            }
            checkLegacyView()
            assertEquals(delegated, store.find(2L))
            assertNotNull(store.transition(2L, UrlDownloadAction.Start))
            assertNotNull(store.transition(2L, UrlDownloadAction.Dispatch))
            checkLegacyView()
            val recovered = store.restore()
            assertEquals(ordinary, recovered.single { it.id == 1L })
            assertEquals(UrlDownloadStatus.Paused, recovered.single { it.id == 2L }.status)
            assertNotNull(store.transition(2L, UrlDownloadAction.Resume))
            assertNotNull(store.transition(2L, UrlDownloadAction.Dispatch))
            assertNotNull(store.transition(2L, UrlDownloadAction.SourceVerified))
            assertNotNull(store.transition(2L, UrlDownloadAction.Dispatch))
            assertNotNull(store.transition(2L, UrlDownloadAction.BeginPublication))
            checkLegacyView()
            val verify = store.restore().single { it.id == 2L }
            assertEquals(UrlDownloadStatus.NeedsVerification, verify.status)
            assertEquals(lease, verify.mcpLease)
            checkLegacyView()
            assertNotNull(store.transition(2L, UrlDownloadAction.PublicationConfirmed))
            assertEquals(UrlDownloadStatus.Completed, store.find(2L)?.status)
            assertEquals(1L, store.historyCounts().completed)
            assertEquals(0L, store.historyCounts().cancelled)
        } finally {
            store.close()
        }
    }

    @Test
    fun previewDownloadsKeepTheirIdentityWhenTheCompatibilityGuardIsApplied() = withStoreDirectory { directory ->
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        DownloadDatabase.Schema.create(driver)
        val sources = UrlDownloadSourceStore(null)
        val initial = UrlDownloadRecordStore(fileSystem, directory, sources, driver)
        val grant = McpDownloadLease("a".repeat(64), 4, "b".repeat(32), Long.MAX_VALUE, "https://example.test:443", false)
        val ordinary = initial.create(1L, target, false, source)
        val scenarios = listOf(UrlDownloadStatus.WaitingToStart, UrlDownloadStatus.Queued, UrlDownloadStatus.Running,
            UrlDownloadStatus.Paused, UrlDownloadStatus.Publishing)
        val expected = scenarios.mapIndexed { index, status ->
            val id = 9L + index
            val phase = if (status == UrlDownloadStatus.Publishing) UrlDownloadPhase.Delivery else UrlDownloadPhase.Download
            val lease = grant.copy(leaseId = id.toString().padStart(32, '0'))
            val draft = initial.create(id, target, false, source, lease)
            // Earlier preview builds saved the real status and the plain lease JSON.
            driver.execute(null, "UPDATE download_task SET status='${status.name}', phase='${phase.name}', " +
                "mcp_lease=substr(mcp_lease, instr(mcp_lease, ':') + 1) WHERE id=$id", 0)
            draft.copy(status = status, phase = phase).afterRestart()
        }
        initial.create(18L, target, false, source, grant)
        driver.execute(null, "UPDATE download_task SET status='Queued', mcp_lease='{invalid' WHERE id=18", 0)
        try {
            repeat(2) {
                val reopened = UrlDownloadRecordStore(fileSystem, directory, sources, driver)
                for (record in expected) {
                    assertEquals(record, reopened.findLease(assertNotNull(record.mcpLease).leaseId))
                    assertEquals("Cancelled", DownloadDatabase(driver).downloadsQueries.task(record.id).executeAsOne().status)
                }
                assertEquals(listOf(ordinary) + expected, reopened.restore())
                assertNull(reopened.find(18L))
                assertNotNull(DownloadDatabase(driver).downloadsQueries.task(18L).executeAsOneOrNull())
            }
        } finally {
            initial.close()
        }
    }

    @Test
    fun historyUsesStableCursorsAndFiltersAcrossTenThousandRecords() = withStoreDirectory { directory ->
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        DownloadDatabase.Schema.create(driver)
        val store = UrlDownloadRecordStore(fileSystem, directory, UrlDownloadSourceStore(null), driver)
        try {
            for (id in 1L..10_000L) {
                val fileName = if (id % 100 == 0L) "特例-$id.bin" else "regular-$id.bin"
                store.create(id, target.copy(fileName = fileName), false, source)
                store.transition(id, UrlDownloadAction.Cancel)
            }
            val first = store.history(UrlDownloadHistoryFilter(), null, 50)
            assertEquals((10_000L downTo 9_951L).toList(), first.records.map { it.id })
            assertEquals(emptyList(), store.restore())
            val filter = UrlDownloadHistoryFilter("特例-", setOf(UrlDownloadStatus.Cancelled), setOf(FileProtocol.Device))
            val page = store.history(filter, null, 50)
            val cursor = assertNotNull(page.nextCursor)
            store.create(10_001, target.copy(fileName = "特例-new.bin"), false, source)
            store.transition(10_001, UrlDownloadAction.Cancel)
            val remaining = store.history(filter, cursor, 50)
            assertEquals((10_000L downTo 100L step 100).toList(), (page.records + remaining.records).map { it.id })
            assertNull(remaining.nextCursor)
            assertEquals(100L, store.find(100)?.id)
        } finally {
            store.close()
        }
    }

    private fun open(directory: Path) =
        UrlDownloadRecordStore(fileSystem, directory, UrlDownloadSourceStore(protectedSettings))

    private inline fun withStoreDirectory(block: (Path) -> Unit) {
        val directory = Files.createTempDirectory("url-download-records").toString().toPath()
        try {
            block(directory)
        } finally {
            fileSystem.deleteRecursively(directory)
        }
    }
}
