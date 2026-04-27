package app.filemanager.ui.state.main

import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileProtocol
import kotlin.test.*

class TaskFailureSupportTest {
    @Test
    fun resolveTaskFailureMessageIgnoresTransientProgressMessages() {
        val taskState = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        taskState.addOrUpdate(task)

        taskState.putResult(task, "/target/file.txt", "开始传输")
        taskState.putResult(task, "/target/file.txt", "传输进度 50% (1/2), 速度 1 MB/s, 剩余 1 秒")

        assertTrue(taskState.getTask(task.key)?.result?.isEmpty() == true)
        assertNull(taskState.getMeaningfulResult(task, "/target/file.txt"))
        assertEquals(
            "文件复制失败",
            taskState.resolveTaskFailureMessage(
                task = task,
                preferredPath = "/target/file.txt",
                fallback = "文件复制失败",
            )
        )
    }

    @Test
    fun resolveTaskFailureMessageFallsBackToOtherMeaningfulErrors() {
        val taskState = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        taskState.addOrUpdate(task)

        taskState.putResult(task, "/target/file.txt", "下载进度 50% (1/2), 速度 1 MB/s, 剩余 1 秒")
        taskState.putResult(task, "/target", "设备离线")

        assertEquals(
            "设备离线",
            taskState.resolveTaskFailureMessage(
                task = task,
                preferredPath = "/target/file.txt",
                fallback = "文件复制失败",
            )
        )
    }

    @Test
    fun loadFailureDisplayResultsFallsBackToStoredSummaryWhenFailureFileIsMissing() {
        val store = TestTaskFailureResultStore().apply { fileAvailable = false }
        val taskState = TaskState(store, TestTaskRuntimePersistenceStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.FAILURE,
        ).withFailureSummary(
            failureCount = 1,
            firstFailurePath = "/target/file.txt",
            firstFailureMessage = "设备离线",
        )
        taskState.addOrUpdate(task)

        val displayResults = taskState.loadFailureDisplayResults(task)

        assertEquals(listOf("" to "设备离线"), displayResults)
    }

    @Test
    fun inMemoryFailureMarkersDoNotLoadFailureStore() {
        val store = TestTaskFailureResultStore()
        val taskState = TaskState(store, TestTaskRuntimePersistenceStore())
        val task = Task(
            taskType = TaskType.Delete,
            status = StatusEnum.LOADING,
        )
        val retryEntry = TaskRetryEntry(
            entryKey = "delete|local|/tmp/remove.txt",
            taskType = TaskType.Delete,
            stage = TaskRetryStage.DELETE,
            srcPath = "/tmp/remove.txt",
            srcProtocol = FileProtocol.Local,
        )
        taskState.addOrUpdate(task)

        assertFalse(taskState.hasInMemoryFailureMarkers(task))
        assertEquals(0, store.loadFailuresCount)

        taskState.recordRetryFailure(task, retryEntry, "删除失败", "删除失败")

        assertTrue(taskState.hasInMemoryFailureMarkers(task))
        assertEquals(0, store.loadFailuresCount)
    }

    @Test
    fun clearRetryFailureForRetryHidesOldErrorWhileEntryIsRunningAgain() {
        val taskState = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        val retryEntry = TaskRetryEntry(
            entryKey = "COPY|Local||/source.bin|Local||/target.bin",
            taskType = TaskType.Copy,
            stage = TaskRetryStage.COPY,
            srcPath = "/source.bin",
            srcProtocol = FileProtocol.Local,
            destPath = "/target.bin",
            destProtocol = FileProtocol.Local,
        )
        taskState.addOrUpdate(task)
        taskState.recordRetryFailure(task, retryEntry, "401 Unauthorized，已经终止该请求", "复制失败")
        taskState.putResult(task, retryEntry.resultPath, "401 Unauthorized，已经终止该请求")

        taskState.clearRetryFailureForRetry(task, retryEntry)
        taskState.putTransientResult(task, retryEntry.resultPath, "传输进度 50% (15/30), 速度 1 MB/s, 剩余 1 秒")

        val latestTask = assertNotNull(taskState.getTask(task.key))
        assertEquals(0, taskState.getFailureCount(latestTask))
        assertNull(taskState.getFailureSummary(latestTask))
        assertTrue(taskState.loadFailureDisplayResults(latestTask).isEmpty())
        assertEquals("传输进度 50% (15/30), 速度 1 MB/s, 剩余 1 秒", latestTask.transientResultMessage())
    }

    @Test
    fun formatTaskResultDisplayOmitsPathForEndpointLevelErrors() {
        assertEquals(
            "设备离线",
            formatTaskResultDisplay("/storage/emulated/0/node_modules", "设备离线")
        )
        assertEquals(
            "请求超时，请检查连接状态",
            formatTaskResultDisplay("/storage/emulated/0/node_modules", "请求超时，请检查连接状态")
        )
    }

    @Test
    fun formatTaskResultDisplayKeepsPathForFileSpecificErrors() {
        assertEquals(
            "/storage/emulated/0/node_modules: 写入失败",
            formatTaskResultDisplay("/storage/emulated/0/node_modules", "写入失败")
        )
    }
}
