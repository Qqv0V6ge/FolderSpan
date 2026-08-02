package com.folderspan.routes

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.service.data.ListRequest
import com.folderspan.service.data.ReadBytesRequest
import com.folderspan.service.data.ShareStreamFileRequest
import com.folderspan.service.http.archive.FolderSpanArchiveCodec
import com.folderspan.service.http.archive.FolderSpanArchiveDownloadRequest
import com.folderspan.service.http.archive.FolderSpanArchiveEntryRequest
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.ShareDeviceToken
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.utils.ProtoBufCodec
import kotlinx.coroutines.runBlocking
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class RawHttpShareSymlinkContainmentTest {
    @Test
    fun shareListRejectsSymlinkBelowAuthorizedRoot() = runBlocking {
        withSymlinkShare { fixture ->
            val response = fixture.dispatcher.dispatch(
                fixture.request(
                    route = "/api/share/list",
                    body = ListRequest(fixture.escapeDirectoryRequestPath),
                )
            )

            assertEquals(400, response.statusCode)
        }
    }

    @Test
    fun shareReadBytesRejectsSymlinkBelowAuthorizedRoot() = runBlocking {
        withSymlinkShare { fixture ->
            val response = fixture.dispatcher.dispatch(
                fixture.request(
                    route = "/api/share/read-bytes",
                    body = ReadBytesRequest(
                        path = fixture.escapeFileRequestPath,
                        startOffset = 0L,
                        endOffset = fixture.secretBytes.size.toLong(),
                    ),
                )
            )

            assertEquals(400, response.statusCode)
        }
    }

    @Test
    fun shareStreamFileRejectsSymlinkBelowAuthorizedRoot() = runBlocking {
        withSymlinkShare { fixture ->
            val response = fixture.dispatcher.dispatch(
                fixture.request(
                    route = "/api/share/stream-file",
                    body = ShareStreamFileRequest(
                        path = fixture.escapeFileRequestPath,
                        startOffset = 0L,
                        endOffset = fixture.secretBytes.size.toLong(),
                    ),
                )
            )

            assertEquals(400, response.statusCode)
        }
    }

    @Test
    fun shareArchiveDownloadRejectsSymlinkBelowAuthorizedRootBeforeFileBytes() = runBlocking {
        withSymlinkShare { fixture ->
            val response = fixture.dispatcher.dispatch(
                fixture.request(
                    route = "/api/share/archive-download",
                    body = FolderSpanArchiveDownloadRequest(
                        entries = listOf(
                            FolderSpanArchiveEntryRequest(
                                sourcePath = fixture.escapeFileRequestPath,
                                relativePath = "secret.txt",
                                size = fixture.secretBytes.size.toLong(),
                            )
                        ),
                    ),
                )
            )
            val stream = assertIs<RawHttpBody.Stream>(response.body)
            val writer = RecordingBodyWriter()

            val error = runCatching { stream.writer.invoke(writer) }.exceptionOrNull()

            assertIs<SecurityBoundaryException>(error)
            assertContentEquals(FolderSpanArchiveCodec.MAGIC, writer.toByteArray())
        }
    }

    private suspend fun withSymlinkShare(block: suspend (SymlinkShareFixture) -> Unit) {
        stopKoin()
        val sharedRoot = Files.createTempDirectory("raw-http-share-root-")
        val outsideRoot = Files.createTempDirectory("raw-http-share-outside-")
        val link = sharedRoot.resolve("escape")
        val secretBytes = "outside-secret".encodeToByteArray()
        Files.write(outsideRoot.resolve("secret.txt"), secretBytes)
        Files.createSymbolicLink(link, outsideRoot)
        val shareState = FileShareState()
        val fingerprint = ShareTokenFingerprint(CLIENT_IP, USER_AGENT)
        shareState.shareToDevices[DEVICE_ID] = true to listOf(sharedDirectory(sharedRoot))
        shareState.deviceToken[TOKEN] = ShareDeviceToken(DEVICE_ID, fingerprint)
        startKoin {
            modules(
                module {
                    single { shareState }
                }
            )
        }
        try {
            block(
                SymlinkShareFixture(
                    dispatcher = RawHttpApiDispatcher(),
                    sharedRoot = sharedRoot,
                    secretBytes = secretBytes,
                )
            )
        } finally {
            stopKoin()
            Files.deleteIfExists(link)
            sharedRoot.toFile().deleteRecursively()
            outsideRoot.toFile().deleteRecursively()
        }
    }

    private fun sharedDirectory(path: Path): FileSimpleInfo {
        return FileSimpleInfo(
            name = path.fileName.toString(),
            isDirectory = true,
            isHidden = false,
            path = path.toString(),
            mineType = "",
            size = 0L,
            createdDate = 0L,
            updatedDate = 0L,
        )
    }

    private data class SymlinkShareFixture(
        val dispatcher: RawHttpApiDispatcher,
        val sharedRoot: Path,
        val secretBytes: ByteArray,
    ) {
        val escapeDirectoryRequestPath: String
            get() = "/${sharedRoot.fileName}/escape"

        val escapeFileRequestPath: String
            get() = "$escapeDirectoryRequestPath/secret.txt"

        inline fun <reified T> request(route: String, body: T): RawHttpRequest {
            return RawHttpRequest(
                method = "POST",
                path = route,
                headers = mapOf(
                    "content-type" to PROTOBUF_CONTENT_TYPE,
                    "authorization" to "Bearer $TOKEN",
                    "user-agent" to USER_AGENT,
                ),
                body = ProtoBufCodec.encode(body),
                remoteHost = CLIENT_IP,
            )
        }
    }

    private class RecordingBodyWriter : RawHttpResponseBodyWriter {
        private val output = ByteArrayOutputStream()

        override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
            output.write(bytes, offset, length)
        }

        override suspend fun flush() = Unit

        fun toByteArray(): ByteArray = output.toByteArray()
    }

    private companion object {
        const val TOKEN = "share-token"
        const val DEVICE_ID = "share-device"
        const val CLIENT_IP = "127.0.0.1"
        const val USER_AGENT = "FolderSpan Symlink Test"
    }
}
