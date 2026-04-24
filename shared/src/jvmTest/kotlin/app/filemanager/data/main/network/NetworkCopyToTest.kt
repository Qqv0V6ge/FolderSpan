package app.filemanager.data.main.network

import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.network.NetworkClient
import app.filemanager.service.network.NetworkFileEntry
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskState
import app.filemanager.ui.state.main.TaskType
import app.filemanager.ui.state.main.TestTaskRuntimePersistenceStore
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class NetworkCopyToTest {
    @Test
    fun localDirectoryUploadCreatesAllFoldersBeforeUploadingFiles() = runBlocking {
        val sourceDir = createTempDirectory(prefix = "network-copy-order-").toFile()
        val nestedDir = File(sourceDir, "nested")
        nestedDir.mkdirs()
        val childFile = File(nestedDir, "file.txt")
        childFile.writeText("hello")

        val localTaskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val fakeClient = FakeNetworkClient()
        val network = buildTestNetwork(fakeClient, localTaskState)
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            protocol = FileProtocol.Local
        )
        localTaskState.addOrUpdate(task)

        val src = FileSimpleInfo.nullFileSimpleInfo().withCopy(
            name = sourceDir.name,
            isDirectory = true,
            path = sourceDir.absolutePath,
            protocol = FileProtocol.Local,
            size = 0L
        )
        val dest = FileSimpleInfo.nullFileSimpleInfo().withCopy(
            name = "remote-root",
            isDirectory = true,
            path = "/remote-root",
            protocol = FileProtocol.Network,
            protocolId = network.protocolId,
            size = 0L
        )

        try {
            val result = network.copyTo(task, src, dest)

            assertTrue(result.isSuccess)
            assertEquals(
                listOf("/remote-root", "/remote-root/nested", "/remote-root/nested/file.txt"),
                fakeClient.recordedPaths
            )
        } finally {
            sourceDir.deleteRecursively()
        }
    }

    @Test
    fun successfulLocalDirectoryUploadDoesNotRetainPerFileProgressResults() = runBlocking {
        val sourceDir = createTempDirectory(prefix = "network-copy-progress-").toFile()
        val childFile = File(sourceDir, "file.txt")
        childFile.writeText("hello")

        val localTaskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val fakeClient = FakeNetworkClient(
            uploadProgressSteps = listOf(2L, 5L)
        )
        val network = buildTestNetwork(fakeClient, localTaskState)
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            protocol = FileProtocol.Local
        )
        localTaskState.addOrUpdate(task)

        val src = FileSimpleInfo.nullFileSimpleInfo().withCopy(
            name = sourceDir.name,
            isDirectory = true,
            path = sourceDir.absolutePath,
            protocol = FileProtocol.Local,
            size = 0L
        )
        val dest = FileSimpleInfo.nullFileSimpleInfo().withCopy(
            name = "remote-root",
            isDirectory = true,
            path = "/remote-root",
            protocol = FileProtocol.Network,
            protocolId = network.protocolId,
            size = 0L
        )

        try {
            val result = network.copyTo(task, src, dest)

            assertTrue(result.isSuccess)
            val storedTask = localTaskState.tasks.first { it.key == task.key }
            assertTrue(storedTask.result.isEmpty())
            assertNull(storedTask.transientResultPath())
            assertNull(storedTask.transientResultMessage())
        } finally {
            sourceDir.deleteRecursively()
        }
    }

    @Test
    fun localDirectoryUploadReturnsFailureAndRecordsChildError() = runBlocking {
        val sourceDir = createTempDirectory(prefix = "network-copy-upload-").toFile()
        val childFile = File(sourceDir, "file.txt")
        childFile.writeText("hello")

        val localTaskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val fakeClient = FakeNetworkClient(
            uploadResult = Result.failure(Exception("S3 查询对象失败: HTTP 403"))
        )
        val network = buildTestNetwork(fakeClient, localTaskState)

        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            protocol = FileProtocol.Local
        )
        localTaskState.addOrUpdate(task)

        val src = FileSimpleInfo.nullFileSimpleInfo().withCopy(
            name = sourceDir.name,
            isDirectory = true,
            path = sourceDir.absolutePath,
            protocol = FileProtocol.Local,
            size = 0L
        )
        val dest = FileSimpleInfo.nullFileSimpleInfo().withCopy(
            name = "remote-root",
            isDirectory = true,
            path = "/remote-root",
            protocol = FileProtocol.Network,
            protocolId = network.protocolId,
            size = 0L
        )

        try {
            val result = network.copyTo(task, src, dest)

            assertTrue(result.isFailure)
            assertNotNull(result.exceptionOrNull())
            assertTrue(result.exceptionOrNull()!!.message!!.contains("批量上传部分失败"))
            assertEquals(listOf("/remote-root", "/remote-root/file.txt"), fakeClient.recordedPaths)

            val storedTask = localTaskState.tasks.first { it.key == task.key }
            assertEquals(
                "S3 查询对象失败: HTTP 403",
                localTaskState.getFailedRetryEntries(storedTask)
                    .first { it.resultPath == "/remote-root/file.txt" }
                    .failureMessage
            )
            assertTrue(storedTask.result["/remote-root"]!!.contains("批量上传部分失败"))
        } finally {
            sourceDir.deleteRecursively()
        }
    }

    @Test
    fun networkDirectoryDownloadReturnsFailureAndSummaryWhenChildTransferFails() = runBlocking {
        val targetRoot = createTempDirectory(prefix = "network-copy-download-").toFile()
        val localTaskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val fakeClient = FakeNetworkClient(
            listedEntries = mapOf(
                "/remote-root" to listOf(
                    NetworkFileEntry(
                        name = "file.txt",
                        path = "/remote-root/file.txt",
                        isDirectory = false,
                        size = 5L,
                    )
                )
            ),
            downloadResults = mapOf(
                "/remote-root/file.txt" to Result.failure(Exception("网络连接已中断"))
            )
        )
        val network = buildTestNetwork(fakeClient, localTaskState)
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            protocol = FileProtocol.Network,
            protocolId = network.protocolId,
        )
        localTaskState.addOrUpdate(task)

        val src = FileSimpleInfo.nullFileSimpleInfo().withCopy(
            name = "remote-root",
            isDirectory = true,
            path = "/remote-root",
            protocol = FileProtocol.Network,
            protocolId = network.protocolId,
            size = 1L,
        )
        val dest = FileSimpleInfo.nullFileSimpleInfo().withCopy(
            name = targetRoot.name,
            isDirectory = true,
            path = targetRoot.absolutePath,
            protocol = FileProtocol.Local,
            size = 0L,
        )

        try {
            val result = network.copyTo(task, src, dest)

            assertTrue(result.isFailure)
            val storedTask = localTaskState.tasks.first { it.key == task.key }
            val childTargetPath = File(targetRoot, "file.txt").absolutePath
            assertEquals(
                "网络连接已中断",
                localTaskState.getFailedRetryEntries(storedTask)
                    .first { it.resultPath == childTargetPath }
                    .failureMessage
            )
            assertTrue(storedTask.result[targetRoot.absolutePath]!!.contains("批量下载部分失败"))
            assertFalse(File(childTargetPath).exists())
        } finally {
            targetRoot.deleteRecursively()
        }
    }

    private fun buildTestNetwork(
        fakeClient: NetworkClient,
        localTaskState: TaskState,
    ): Network {
        return object : Network(
            name = "S3",
            pathSeparator = "/",
            protocol = NetworkProtocol.S3.name,
            host = "http://127.0.0.1:9000",
            username = "minioadmin",
            password = "minioadmin"
        ) {
            override val client: NetworkClient = fakeClient
            override val taskState: TaskState = localTaskState
        }
    }

    private class FakeNetworkClient(
        private val uploadResult: Result<Boolean> = Result.success(true),
        private val listedEntries: Map<String, List<NetworkFileEntry>> = emptyMap(),
        private val downloadResults: Map<String, Result<Boolean>> = emptyMap(),
        private val uploadProgressSteps: List<Long> = emptyList(),
    ) : NetworkClient {
        val recordedPaths = mutableListOf<String>()

        override suspend fun list(
            path: String,
            requestId: String?,
            batchId: String?
        ): Result<List<NetworkFileEntry>> = Result.success(listedEntries[path].orEmpty())

        override suspend fun download(
            remotePath: String,
            localPath: String,
            size: Long,
            onProgress: (Long, Long) -> Unit
        ): Result<Boolean> = downloadResults[remotePath] ?: Result.success(true)

        override suspend fun upload(
            localPath: String,
            remotePath: String,
            size: Long,
            onProgress: (Long, Long) -> Unit
        ): Result<Boolean> {
            recordedPaths += remotePath
            uploadProgressSteps.forEach { doneBytes ->
                onProgress(doneBytes, size)
            }
            return uploadResult
        }

        override suspend fun rename(path: String, newPath: String): Result<Boolean> = Result.success(true)

        override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> = Result.success(true)

        override suspend fun createFolder(path: String): Result<Boolean> {
            recordedPaths += path
            return Result.success(true)
        }

        override suspend fun createFile(path: String): Result<Boolean> = Result.success(true)
    }
}
