package com.folderspan.ui.state.file

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadEngine
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import korlibs.crypto.sha256
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UrlDownloadMcpQueueTest {
    private val origin = "https://files.test:443"
    private val lease = McpDownloadLease("b".repeat(64), 1L, "a".repeat(32), Long.MAX_VALUE, origin, false)
    private val target = UrlDownloadDestination("desktop",
        TaskRuntimeEndpointRef(FileProtocol.Network, "nas", "/downloads"), "archive.zip")
    private val source = UrlDownloadSource("https://files.test/archive?sig=secret", cookie = "session=secret")

    @Test
    fun delayedAdmissionIsUniqueAndRedirectNeverContactsAnotherOrigin(): Unit = runBlocking {
        val folder = Files.createTempDirectory("mcp-download-test").toString().toPath()
        val store = UrlDownloadRecordStore(FileSystem.SYSTEM, folder, UrlDownloadSourceStore(null))
        val state = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val requestedHosts = mutableListOf<String>()
        val engine = ClipboardUrlDownloadEngine(clientProvider = {
            HttpClient(MockEngine { request ->
                requestedHosts += request.url.host
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://127.0.0.1/management"))
            }) { followRedirects = false }
        })
        val queue = UrlDownloadQueue(store, state, Dispatchers.Default,
            checkAccess = { record, _ -> check(record.mcpLease == lease) },
        ) { execution -> execution.fetchSource(engine) }
        try {
            queue.restore()
            val ids = (1L..8L).map { async { queue.enqueue(it, target, source, false, lease).id } }.awaitAll()
            val id = ids.distinct().single()
            assertTrue(requestedHosts.isEmpty())
            assertEquals(UrlDownloadStatus.WaitingToStart, queue.tasks.value.single().status)
            assertEquals(lease, store.findLease(lease.leaseId)?.mcpLease)
            assertFalse(store.find(id).toString().contains("sig=secret"))
            assertFailsWith<McpAutomationException> {
                queue.enqueue(9, target.copy(fileName = "changed.zip"), source, false, lease)
            }
            assertTrue(queue.control(id, UrlDownloadAction.Start))
            // Ktor's mock engine uses real time for IO, so use the same clock for the timeout.
            withTimeout(15_000) {
                queue.tasks.first { rows -> rows.none { it.status == UrlDownloadStatus.Running || it.status == UrlDownloadStatus.Queued } }
            }
            assertTrue(requestedHosts.isNotEmpty())
            assertTrue(requestedHosts.all { it == "files.test" })
            assertEquals(UrlDownloadStatus.Failed, store.find(id)?.status)
        } finally {
            queue.stop()
            state.stop()
            FileSystem.SYSTEM.deleteRecursively(folder)
        }
    }

    @Test
    fun offlineDeliveryResumesWithoutRefetchingAndMissingReceiptNeverPublishesTwice() = runTest {
        val folder = Files.createTempDirectory("mcp-delivery-test").toString().toPath()
        val store = UrlDownloadRecordStore(FileSystem.SYSTEM, folder, UrlDownloadSourceStore(null))
        val state = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        var online = false
        var fetched = 0
        var published = 0
        val bytes = "downloaded".encodeToByteArray()
        val receipt = UrlDownloadPublicationReceipt("archive.zip", ".folderspan-download-1", "stable",
            bytes.size.toLong(), bytes.sha256().hexLower)
        val queue = UrlDownloadQueue(store, state, StandardTestDispatcher(testScheduler),
            checkAccess = { record, _ -> check(record.mcpLease == lease) },
        ) { stage ->
            when {
                stage.record.phase == UrlDownloadPhase.Download -> {
                    fetched++
                    FileSystem.SYSTEM.write(folder / "verified") { write(bytes) }
                    UrlDownloadAction.SourceVerified
                }
                !online -> UrlDownloadAction.WaitForDestination
                else -> {
                    check(stage.beginPublication(receipt))
                    published++
                    FileSystem.SYSTEM.atomicMove(folder / "verified", folder / receipt.finalName)
                    UrlDownloadAction.PublicationUncertain
                }
            }
        }
        try {
            queue.restore()
            val id = queue.enqueue(41L, target, source, true, lease).id
            testScheduler.advanceUntilIdle()
            assertEquals(1, fetched)
            assertEquals(0, published)
            assertEquals(UrlDownloadStatus.NeedsDestination, store.find(id)?.status)
            online = true
            assertTrue(queue.control(id, UrlDownloadAction.Resume))
            testScheduler.advanceUntilIdle()
            assertEquals(UrlDownloadStatus.NeedsVerification, store.find(id)?.status)
            assertFalse(queue.control(id, UrlDownloadAction.Resume))
            assertTrue(queue.verify(id) { record ->
                val delivered = FileSystem.SYSTEM.read(folder / receipt.finalName) { readByteArray() }
                check(delivered.sha256().hexLower == record.publication?.sha256)
                UrlDownloadAction.PublicationConfirmed
            })
            testScheduler.advanceUntilIdle()
            assertEquals(UrlDownloadStatus.Completed, store.find(id)?.status)
            assertEquals(1, fetched)
            assertEquals(1, published)
            assertFalse(store.find(id).toString().contains("sig=secret"))
        } finally {
            queue.stop()
            state.stop()
            FileSystem.SYSTEM.deleteRecursively(folder)
        }
    }

    @Test
    fun tokenRevocationBlocksResumeAndFilesCannotBeRetargetedOrOverwritten() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val tokens = McpTokenRepository(createMcpHttpTestDatabase(driver), driver)
        val token = tokens.create("test", setOf(McpTokenScope.DownloadsCreate, McpTokenScope.FilesWrite),
            McpAccessPolicy(listOf(
                McpAccessRule("files.create", "nas", McpAccessDecision.Allow, "Network", "/downloads"),
                McpAccessRule("downloads.create", origin, McpAccessDecision.Allow),
            )))
        val owner = assertNotNull(tokens.authenticate(token.token))
        val grant = lease.copy(owner = owner.lookupId.encodeToByteArray().sha256().hexLower, generation = owner.generation)
        val folder = Files.createTempDirectory("mcp-download-revoke").toString().toPath()
        val store = UrlDownloadRecordStore(FileSystem.SYSTEM, folder, UrlDownloadSourceStore(null))
        val state = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val queue = UrlDownloadQueue(store, state, StandardTestDispatcher(testScheduler),
            checkAccess = { record, name -> tokens.checkDownload(record, name) },
        ) { error("Revoked transfer must not start") }
        try {
            queue.restore()
            val record = queue.enqueue(1L, target, source, false, grant)
            tokens.checkDownload(record, target.fileName)
            assertFailsWith<McpAutomationException> {
                tokens.checkDownload(record.copy(destination = target.copy(
                    directory = target.directory.copy(protocolId = "other-nas"))), target.fileName)
            }
            assertFailsWith<McpAutomationException> {
                tokens.checkDownload(record.copy(destination = target.copy(
                    conflictMode = DownloadConflictMode.Overwrite)), target.fileName)
            }
            assertTrue(tokens.setEnabled(owner.lookupId, false))
            assertFailsWith<McpAutomationException> { queue.control(1L, UrlDownloadAction.Start) }
            assertEquals(UrlDownloadStatus.WaitingToStart, store.find(1L)?.status)
            assertTrue(queue.control(1L, UrlDownloadAction.Cancel))
        } finally {
            queue.stop()
            state.stop()
            driver.close()
            FileSystem.SYSTEM.deleteRecursively(folder)
        }
    }
}
