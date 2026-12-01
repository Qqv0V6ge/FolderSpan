package com.folderspan.ui.state.file

import androidx.test.platform.app.InstrumentationRegistry
import com.folderspan.AndroidContextHolder
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.http.clipboard.ClipboardByteRange
import com.folderspan.service.http.clipboard.ClipboardStagedDownload
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadEngine
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadPlatformCapabilities
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadResult
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadTaskConfig
import com.folderspan.service.http.clipboard.clipboardRangeValidator
import com.folderspan.service.http.clipboard.UrlDownloadRepresentation
import com.folderspan.service.http.clipboard.UrlDownloadRepresentationChanged
import com.folderspan.service.http.clipboard.clipboardDownloadPartPath
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class UrlDownloadDatabaseAndroidTest {
    @Test
    fun completedRecordAndVerifiedRangesSurviveReopeningTheDatabase() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            AndroidContextHolder.initialize(context)
            val root = context.cacheDir.absolutePath.toPath() / "download-sqlite-${System.nanoTime()}"
            val fs = FileSystem.SYSTEM
            fun open() = UrlDownloadRecordStore(fs, root, UrlDownloadSourceStore(null))
            val source = UrlDownloadSource("https://example.test/test.bin", "", "")
            val destination = UrlDownloadDestination(
                "android-test", TaskRuntimeEndpointRef(FileProtocol.Local, path = context.filesDir.path), "safe.bin",
            )
            val receipt = UrlDownloadPublicationReceipt(
                "safe (1).bin", ".folderspan-download-test", null, 8_388_608, "0".repeat(64),
            )
            val etag = "\"v1\""
            val validator = assertNotNull(clipboardRangeValidator(etag, null))
            val representation = assertNotNull(UrlDownloadRepresentation.from(source.url, validator, 8))
            val first = ClipboardByteRange(0, 0, 3)
            val second = ClipboardByteRange(1, 4, 7)
            try {
                val original = open()
                try {
                    original.create(1, destination, true, source)
                    original.transition(1, UrlDownloadAction.Dispatch)
                    original.transition(1, UrlDownloadAction.SourceVerified)
                    original.transition(1, UrlDownloadAction.Dispatch)
                    original.transition(1, UrlDownloadAction.BeginPublication, receipt)
                    original.transition(1, UrlDownloadAction.PublicationConfirmed)

                    original.create(2, destination, true, source)
                    original.transition(2, UrlDownloadAction.Dispatch)
                    val ranges = original.rangeStore(2)
                    ranges.createBatch()
                    fs.write(clipboardDownloadPartPath(ranges.partsDirectory, 0)) { writeUtf8("abcd") }
                    ranges.confirm(representation, first)

                    original.create(3, destination, true, source)
                    original.transition(3, UrlDownloadAction.Dispatch)
                    val output = root / "3" / "output" / "safe.bin"
                    fs.createDirectories(checkNotNull(output.parent))
                    fs.write(output) { writeUtf8("verified") }
                    original.rangeStore(3).retainArtifact(
                        ClipboardStagedDownload("3", "safe.bin", 8, null, output.toString(), release = {}),
                    )
                    original.transition(3, UrlDownloadAction.SourceVerified)
                } finally {
                    original.close()
                }

                val reopened = open()
                try {
                    val recovered = reopened.restore().associateBy { it.id }
                    assertEquals(UrlDownloadStatus.Paused, recovered.getValue(2).status)
                    assertEquals(UrlDownloadPhase.Delivery, recovered.getValue(3).phase)
                    assertEquals("safe.bin", reopened.rangeStore(3).artifact()?.second?.fileName)
                    val saved = reopened.history(UrlDownloadHistoryFilter(query = "SAFE (1)"), null, 50).records.single()
                    assertEquals(UrlDownloadStatus.Completed, saved.status)
                    assertEquals(receipt, saved.publication)
                    val ranges = reopened.rangeStore(2)
                    assertEquals(listOf(first), ranges.recover(representation))
                    assertFailsWith<UrlDownloadRepresentationChanged> {
                        ranges.recover(representation.copy(validatorHash = "changed"))
                    }
                    val requests = mutableListOf<LongRange>()
                    val payload = "abcdefgh".encodeToByteArray()
                    val engine = ClipboardUrlDownloadEngine(clientProvider = {
                        HttpClient(MockEngine { request ->
                            val (start, end) = requireNotNull(request.headers[HttpHeaders.Range])
                                .removePrefix("bytes=").split('-').map(String::toLong)
                            requests += start..end
                            respond(ByteReadChannel(payload.copyOfRange(start.toInt(), end.toInt() + 1)),
                                HttpStatusCode.PartialContent, headersOf(
                                    HttpHeaders.ContentType to listOf("application/octet-stream"),
                                    HttpHeaders.ContentRange to listOf("bytes $start-$end/${payload.size}"),
                                    HttpHeaders.ETag to listOf(etag),
                                ))
                        }) { expectSuccess = false }
                    })
                    val config = ClipboardUrlDownloadTaskConfig(
                        url = source.url, rawText = source.url, retries = 0, cookie = "", userAgent = "",
                        automaticHeaders = true, threads = 1,
                        capabilities = ClipboardUrlDownloadPlatformCapabilities("Android", true, true, true, false),
                    )
                    val result = assertIs<ClipboardUrlDownloadResult.Success>(engine.download(config, ranges))
                    assertEquals(listOf(0L..0L, 4L..7L), requests)
                    assertEquals("abcdefgh", fs.read(assertNotNull(result.staged.localPath).toPath()) { readUtf8() })
                    assertEquals(listOf(first, second), ranges.recover(representation))
                    fs.write(clipboardDownloadPartPath(ranges.partsDirectory, 0)) { writeUtf8("xxxx") }
                    assertEquals(listOf(second), ranges.recover(representation))
                    assertTrue(fs.exists(root / DOWNLOAD_DATABASE_NAME))
                } finally {
                    reopened.close()
                }
            } finally {
                fs.deleteRecursively(root, mustExist = false)
            }
        }
    }
}
