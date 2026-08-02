package com.folderspan.data.main.network

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.network.NetworkClient
import com.folderspan.service.network.NetworkFileEntry
import com.folderspan.test.runSuspendTest
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkEditorTransferTest {
    @Test
    fun editorTransfersDelegateWithoutBufferingWholeFile() = runSuspendTest {
        val separator = PathUtils.getPathSeparator()
        val testRoot = PathUtils.getCachePath().trimEnd('/', '\\') +
            separator + "folderspan-network-editor-transfer-test"
        PathUtils.deleteDirectory(testRoot)
        PathUtils.createDirectoryIfNotExists(testRoot)
        val downloadPath = testRoot + separator + "editor-large.txt"
        val uploadPath = testRoot + separator + "editor-save.txt"
        val client = RecordingNetworkClient()
        val network = object : Network(
            name = "S3",
            pathSeparator = "/",
            protocol = NetworkProtocol.S3.name,
            host = "https://example.invalid",
            username = "",
            password = "",
        ) {
            override val client: NetworkClient = client
        }
        val file = FileSimpleInfo(
            name = "large.txt",
            isDirectory = false,
            isHidden = false,
            path = "/large.txt",
            mineType = ".txt",
            size = 128L * 1024 * 1024,
            createdDate = 0L,
            updatedDate = 0L,
            protocol = FileProtocol.Network,
            protocolId = network.protocolId,
        )
        val downloadProgress = mutableListOf<Pair<Long, Long>>()

        try {
            val download = network.downloadFileToLocal(file, downloadPath) { completed, total ->
                downloadProgress += completed to total
            }
            val upload = network.uploadFileFromLocal(
                localPath = uploadPath,
                remotePath = file.path,
                size = file.size,
            )

            assertTrue(download.getOrThrow())
            assertTrue(upload.getOrThrow())
            val downloadCall = requireNotNull(client.downloadCall)
            assertEquals(file.path, downloadCall.remotePath)
            assertEquals(file.size, downloadCall.size)
            assertTrue(downloadCall.localPath.startsWith(testRoot + separator + ".folderspan-download-"))
            assertTrue(downloadCall.localPath.endsWith(".part"))
            assertFalse(PathUtils.exists(downloadCall.localPath))
            assertEquals(file.size, FileUtils.getFile(downloadPath).getOrThrow().size)
            assertEquals(
                UploadCall(uploadPath, file.path, file.size),
                client.uploadCall,
            )
            assertEquals(listOf(file.size / 2 to file.size, file.size to file.size), downloadProgress)
        } finally {
            PathUtils.deleteDirectory(testRoot)
        }
    }

    private data class DownloadCall(val remotePath: String, val localPath: String, val size: Long)
    private data class UploadCall(val localPath: String, val remotePath: String, val size: Long)

    private class RecordingNetworkClient : NetworkClient {
        var downloadCall: DownloadCall? = null
        var uploadCall: UploadCall? = null

        override suspend fun list(
            path: String,
            requestId: String?,
            batchId: String?,
        ): Result<List<NetworkFileEntry>> = Result.success(emptyList())

        override suspend fun download(
            remotePath: String,
            localPath: String,
            size: Long,
            onProgress: (Long, Long) -> Unit,
        ): Result<Boolean> {
            downloadCall = DownloadCall(remotePath, localPath, size)
            if (size > 0L) {
                FileUtils.writeBytes(localPath, size, byteArrayOf(0), size - 1L).getOrThrow()
            } else {
                FileUtils.createFile(localPath).getOrThrow()
            }
            onProgress(size / 2, size)
            onProgress(size, size)
            return Result.success(true)
        }

        override suspend fun upload(
            localPath: String,
            remotePath: String,
            size: Long,
            onProgress: (Long, Long) -> Unit,
        ): Result<Boolean> {
            uploadCall = UploadCall(localPath, remotePath, size)
            return Result.success(true)
        }

        override suspend fun rename(path: String, newPath: String): Result<Boolean> = Result.success(true)

        override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> = Result.success(true)

        override suspend fun createFolder(path: String): Result<Boolean> = Result.success(true)

        override suspend fun createFile(path: String): Result<Boolean> = Result.success(true)
    }
}
