package com.folderspan.ui.state.file

import com.folderspan.service.network.StorageContentFileProtection
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

class UrlDownloadLocalPublicationTest {
    @Test
    fun sameNameConcurrentStageHasExactlyOneCommitAndLeavesTheWinnerIntact(): Unit = runBlocking {
        withDirectory { directory ->
            val a = prepare(directory, "first")
            val b = prepare(directory, "second")
            val results = coroutineScope {
                val first = async(Dispatchers.IO) { a.publish() }
                val second = async(Dispatchers.IO) { b.publish() }
                listOf(first.await(), second.await())
            }

            assertEquals(1, results.count { it })
            val winner = if (results[0]) a else b
            val loser = if (results[0]) b else a
            assertTrue(winner.copy().hasCommitted())
            assertFalse(loser.hasCommitted())
            a.discardTemporaryFile()
            b.discardTemporaryFile()
            assertTrue(winner.hasCommitted())
            assertEquals(if (results[0]) "first" else "second", FileSystem.SYSTEM.read(winner.destination) { readUtf8() })
        }
    }

    @Test
    fun badPayloadOrStaleOverwriteAuthorizationLeavesExistingFileIntact(): Unit = runBlocking {
        withDirectory { directory ->
            val path = directory / "file.bin"
            FileSystem.SYSTEM.write(path) { writeUtf8("existing") }
            val old = checkNotNull(StorageContentFileProtection.fileIdentity(path))
            val prepared = prepare(directory, "new file")

            val other = directory / "other.bin"
            FileSystem.SYSTEM.write(other) { writeUtf8("different") }
            FileSystem.SYSTEM.atomicMove(other, path)
            assertFalse(prepared.publish(replaceIdentity = old))
            assertEquals("different", FileSystem.SYSTEM.read(path) { readUtf8() })
            assertFailsWith<IllegalStateException> {
                UrlDownloadLocalPublication.prepare(
                    prepared.temporaryFile, prepared.bytes, "incorrect".encodeUtf8().sha256(), directory, "file.bin",
                )
            }
            assertEquals("different", FileSystem.SYSTEM.read(path) { readUtf8() })
            assertEquals(listOf(prepared.temporaryFile), FileSystem.SYSTEM.list(directory).filter { it.name.endsWith(".part") })

            val current = checkNotNull(StorageContentFileProtection.fileIdentity(path))
            assertTrue(prepared.publish(replaceIdentity = current))
            assertTrue(prepared.hasCommitted())
        }
    }

    @Test
    fun invalidDirectoryAndInterruptedStagingPreserveExistingFile(): Unit = runBlocking {
        withDirectory { directory ->
            val source = directory / "source"
            val existing = directory / "file.bin"
            val data = "source bytes".encodeUtf8()
            FileSystem.SYSTEM.write(source) { write(data) }
            FileSystem.SYSTEM.write(existing) { writeUtf8("original") }

            assertFailsWith<IllegalArgumentException> {
                UrlDownloadLocalPublication.prepare(source, data.size.toLong(), data.sha256(), existing, "file.bin")
            }
            assertFailsWith<java.io.IOException> {
                UrlDownloadLocalPublication.prepare(source, data.size.toLong(), data.sha256(), directory, "file.bin") {
                    throw java.io.IOException("No space left on device")
                }
            }
            assertEquals("original", FileSystem.SYSTEM.read(existing) { readUtf8() })
            assertEquals(setOf("source", "file.bin"), FileSystem.SYSTEM.list(directory).map { it.name }.toSet())
        }
    }

    @Test
    fun committedNativeFileCanBeRecognizedFromPersistedPublicationReceipt(): Unit = runBlocking {
        withDirectory { directory ->
            val prepared = prepare(directory, "managed payload")
            val root = directory / "records"
            val store = UrlDownloadRecordStore(FileSystem.SYSTEM, root, UrlDownloadSourceStore(null))
            val target = UrlDownloadDestination("native", TaskRuntimeEndpointRef(path = directory.toString()), "file.bin")
            store.create(1, target, startImmediately = true, UrlDownloadSource("https://example.test/file.bin"))
            store.transition(1, UrlDownloadAction.Dispatch)
            store.transition(1, UrlDownloadAction.SourceVerified)
            store.transition(1, UrlDownloadAction.Dispatch)
            val receipt = UrlDownloadPublicationReceipt(
                prepared.destination.name, prepared.temporaryFile.name, prepared.fileIdentity,
                prepared.bytes, prepared.sha256.hex(),
            )
            store.transition(1, UrlDownloadAction.BeginPublication, receipt)
            assertTrue(prepared.publish())
            prepared.discardTemporaryFile()

            val reopened = UrlDownloadRecordStore(FileSystem.SYSTEM, root, UrlDownloadSourceStore(null))
            val recovered = reopened.restore().single()
            assertEquals(UrlDownloadStatus.NeedsVerification, recovered.status)
            val saved = checkNotNull(recovered.publication)
            val reconstructed = UrlDownloadLocalPublication(
                directory / saved.temporaryName, directory / saved.finalName, checkNotNull(saved.fileIdentity),
                saved.size, saved.sha256.decodeHex(),
            )
            assertTrue(reconstructed.hasCommitted())
            assertEquals(UrlDownloadStatus.Completed, reopened.transition(1, UrlDownloadAction.PublicationConfirmed)?.status)
        }
    }

    private suspend fun prepare(directory: Path, text: String): UrlDownloadLocalPublication {
        val data = text.encodeUtf8()
        val source = directory / "$text.source"
        FileSystem.SYSTEM.write(source) { write(data) }
        return UrlDownloadLocalPublication.prepare(source, data.size.toLong(), data.sha256(), directory, "file.bin")
    }

    private suspend fun withDirectory(block: suspend (Path) -> Unit) {
        val fs = FileSystem.SYSTEM
        val directory = fs.canonicalize(Files.createTempDirectory("url-publication-").toString().toPath())
        try {
            block(directory)
        } finally {
            fs.deleteRecursively(directory)
        }
    }
}
