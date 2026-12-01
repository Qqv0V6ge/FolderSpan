package com.folderspan.service.http.clipboard

import com.folderspan.download.db.DownloadDatabase
import com.folderspan.ui.state.file.openDownloadDatabaseDriver
import com.folderspan.ui.state.file.UrlDownloadAction
import com.folderspan.ui.state.file.UrlDownloadDestination
import com.folderspan.ui.state.file.UrlDownloadExecution
import com.folderspan.ui.state.file.UrlDownloadRecordStore
import com.folderspan.ui.state.file.UrlDownloadSource
import com.folderspan.ui.state.file.UrlDownloadSourceStore
import com.folderspan.ui.state.file.fetchSource
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertIs
import kotlin.test.assertTrue

class UrlDownloadRecoveryJvmTest {
    @Test
    fun restartRequestsOnlyMissingBytesAndPreservesFinalHash(): Unit = runBlocking {
        withWorkspace { workspace ->
            val requests = mutableListOf<LongRange>()
            val first = download(workspace, requests, interruptAfterFirstRange = true)
            assertEquals(ClipboardUrlDownloadError.TransportInterrupted, assertIs<ClipboardUrlDownloadResult.Failure>(first).error)
            val verified = requests[1]

            requests.clear()
            val result = assertIs<ClipboardUrlDownloadResult.Success>(
                download(workspace, requests, url = "https://example.com/equivalent.bin")
            )
            assertEquals(0L..0L, requests.first())
            assertEquals(verified.last + 1, requests[1].first)
            assertEquals(body.lastIndex.toLong(), requests.last().last)
            assertEquals(body.size - verified.count(), requests.drop(1).sumOf { it.count() })
            val bytes = FileSystem.SYSTEM.read(requireNotNull(result.staged.localPath).toPath()) { readByteString() }
            assertEquals(body.toByteString().sha256(), bytes.sha256())
        }
    }

    @Test
    fun expiredOrChangedSourceLeavesExistingCheckpointIntact(): Unit = runBlocking {
        withWorkspace { workspace ->
            val requests = mutableListOf<LongRange>()
            assertIs<ClipboardUrlDownloadResult.Failure>(download(workspace, requests, interruptAfterFirstRange = true))
            val snapshot = workspace.segments()

            for ((status, url, etag) in listOf(
                Triple(HttpStatusCode.Forbidden, SOURCE, ETAG),
                Triple(HttpStatusCode.PartialContent, SOURCE, "\"new\""),
                Triple(HttpStatusCode.PartialContent, "https://example.com/different.bin?token=fresh", ETAG),
            )) {
                requests.clear()
                val failure = assertIs<ClipboardUrlDownloadResult.Failure>(
                    download(workspace, requests, status = status, url = url, etag = etag)
                )
                val expected = if (status == HttpStatusCode.Forbidden) ClipboardUrlDownloadError.AuthenticationRequired
                    else ClipboardUrlDownloadError.ResponseChanged
                assertEquals(expected, failure.error)
                assertEquals("", failure.rawText)
                assertEquals(listOf(0L..0L), requests)
                assertEquals(snapshot, workspace.segments())
            }
        }
    }

    @Test
    fun corruptedBytesAreRequestedAgainAndMismatchedRangeCannotReplaceCheckpoint(): Unit = runBlocking {
        withWorkspace { workspace ->
            val requests = mutableListOf<LongRange>()
            assertIs<ClipboardUrlDownloadResult.Failure>(download(workspace, requests, interruptAfterFirstRange = true))
            val verified = requests[1]
            val badRange = assertIs<ClipboardUrlDownloadResult.Failure>(
                download(workspace, mutableListOf(), invalidRange = true)
            )
            assertEquals(ClipboardUrlDownloadError.ResponseChanged, badRange.error)

            FileSystem.SYSTEM.write(clipboardDownloadPartPath(workspace.root / "parts", 0)) {
                write(ByteArray(verified.count()))
            }
            requests.clear()
            val result = assertIs<ClipboardUrlDownloadResult.Success>(download(workspace, requests))
            assertEquals(verified, requests[1])
            val bytes = FileSystem.SYSTEM.read(requireNotNull(result.staged.localPath).toPath()) { readByteArray() }
            assertContentEquals(body, bytes)
        }
    }

    @Test
    fun completedPlatformRangeIsRetainedWithoutRefetchingVerifiedBytes(): Unit = runBlocking {
        withWorkspace { workspace ->
            val fileSystem = FileSystem.SYSTEM
            val store = workspace.rangeStore()
            store.createBatch()
            val size = body.size.toLong()
            val first = ClipboardByteRange(0, 0, size / 2 - 1)
            val validator = assertNotNull(clipboardRangeValidator(ETAG, null))
            val representation = assertNotNull(UrlDownloadRepresentation.from(SOURCE, validator, size))
            fileSystem.write(clipboardDownloadPartPath(store.partsDirectory, first.index)) {
                write(body.copyOfRange(0, first.length.toInt()))
            }
            store.confirm(representation, first)
            val writes = mutableListOf<ClipboardByteRange>()
            val files = object : ClipboardBackgroundRangeFiles {
                override fun canTransfer(config: ClipboardUrlDownloadTaskConfig, finalUrl: String) = true

                override suspend fun fetch(url: String, representation: UrlDownloadRepresentation,
                    validator: ClipboardRangeValidator, range: ClipboardByteRange, onProgress: suspend (Long) -> Unit): Path {
                    assertEquals(SOURCE, url)
                    writes += range
                    return (workspace.root / "platform.part").also { file ->
                        fileSystem.write(file) {
                            write(body.copyOfRange(range.first.toInt(), (range.last + 1).toInt()))
                        }
                    }
                }
            }
            val requests = mutableListOf<LongRange>()
            val result = assertIs<ClipboardUrlDownloadResult.Success>(
                download(workspace, requests, threads = 2, backgroundFiles = files),
            )
            assertEquals(listOf(0L..0L), requests)
            assertEquals(listOf(ClipboardByteRange(1, size / 2, size - 1)), writes)
            assertEquals(listOf(first, writes.single()), store.confirmedRanges())
            val resultPath = assertNotNull(result.staged.localPath).toPath()
            assertContentEquals(body, fileSystem.read(resultPath) { readByteArray() })
        }
    }

    @Test
    fun sourceExecutionRetainsVerifiedBytesForAnIndependentDeliveryPhase(): Unit = runBlocking {
        withWorkspace { workspace ->
            val store = UrlDownloadRecordStore(FileSystem.SYSTEM, workspace.root, UrlDownloadSourceStore(null))
            val target = UrlDownloadDestination("desktop", TaskRuntimeEndpointRef(path = "/downloads"), "fixture.bin")
            store.create(12, target, startImmediately = true, UrlDownloadSource(SOURCE, authorization = "Bearer fixture"))
            val task = assertNotNull(store.transition(12, UrlDownloadAction.Dispatch))
            val execution = UrlDownloadExecution(task, store.loadSource(12), store.rangeStore(12), { false }, { _, _ -> })
            val engine = ClipboardUrlDownloadEngine(clientProvider = {
                HttpClient(MockEngine { request ->
                    assertEquals("Bearer fixture", request.headers[HttpHeaders.Authorization])
                    respond(
                        ByteReadChannel(body),
                        HttpStatusCode.OK,
                        headersOf(
                            HttpHeaders.ContentType to listOf("application/octet-stream"),
                            HttpHeaders.ContentLength to listOf(body.size.toString()),
                        ),
                    )
                }) {
                    expectSuccess = false
                    followRedirects = false
                }
            })

            val result = execution.fetchSource(engine)
            assertEquals(UrlDownloadAction.SourceVerified, result)
            assertNotNull(store.transition(12, result))
            val reopened = UrlDownloadRecordStore(FileSystem.SYSTEM, workspace.root, UrlDownloadSourceStore(null))
            val (path, artifact) = assertNotNull(reopened.rangeStore(12).artifact())
            assertEquals(body.size.toLong(), artifact.size)
            assertEquals(body.toByteString().sha256().hex(), artifact.sha256)
            assertContentEquals(body, FileSystem.SYSTEM.read(path) { readByteArray() })
        }
    }

    private suspend fun withWorkspace(block: suspend (Workspace) -> Unit) {
        val root = Files.createTempDirectory("url-recovery-").toString().toPath()
        try {
            val workspace = Workspace(root)
            try {
                block(workspace)
            } finally {
                workspace.close()
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(root)
        }
    }

    private suspend fun download(
        workspace: Workspace,
        requests: MutableList<LongRange>,
        interruptAfterFirstRange: Boolean = false,
        status: HttpStatusCode = HttpStatusCode.PartialContent,
        url: String = SOURCE,
        etag: String = ETAG,
        invalidRange: Boolean = false,
        threads: Int = 1,
        backgroundFiles: ClipboardBackgroundRangeFiles? = null,
    ): ClipboardUrlDownloadResult {
        val engine = ClipboardUrlDownloadEngine(clientProvider = {
            HttpClient(MockEngine { request ->
                if (request.url.encodedPath == "/equivalent.bin") {
                    return@MockEngine respond(
                        ByteReadChannel.Empty,
                        HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, SOURCE),
                    )
                }
                val (first, last) = requireNotNull(request.headers[HttpHeaders.Range])
                    .removePrefix("bytes=").split('-').map(String::toLong)
                requests += first..last
                if (interruptAfterFirstRange && requests.size > 2) throw IOException("offline")
                val responseRange = if (invalidRange && first > 0) "bytes 0-0/${body.size}"
                    else "bytes $first-$last/${body.size}"
                respond(
                    ByteReadChannel(body.copyOfRange(first.toInt(), last.toInt() + 1)),
                    status,
                    headersOf(
                        HttpHeaders.ContentType to listOf("application/octet-stream"),
                        HttpHeaders.ContentRange to listOf(responseRange),
                        HttpHeaders.ETag to listOf(etag),
                    ),
                )
            }) {
                expectSuccess = false
                followRedirects = false
            }
        })
        val config = ClipboardUrlDownloadTaskConfig(
            url = url,
            rawText = url,
            retries = 0,
            cookie = "",
            userAgent = "",
            automaticHeaders = true,
            threads = threads,
            capabilities = ClipboardUrlDownloadPlatformCapabilities("JVM", true, true, true, false),
        )
        return engine.download(config, workspace.rangeStore(), backgroundFiles = backgroundFiles)
    }

    private class Workspace(val root: okio.Path) {
        private val driver = openDownloadDatabaseDriver(root)
        private val database = DownloadDatabase(driver)

        fun rangeStore() = UrlDownloadRangeStore(FileSystem.SYSTEM, root, database, 1)
        fun segments() = database.downloadsQueries.segments(1).executeAsList()
        fun close() = driver.close()
    }

    private companion object {
        const val SOURCE = "https://example.com/payload.bin?token=secret"
        const val ETAG = "\"v1\""
        val body = ByteArray(900 * 1024) { (it % 251).toByte() }
    }
}
