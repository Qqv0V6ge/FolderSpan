package app.filemanager.ui.state.main

import app.filemanager.data.StatusEnum
import kotlin.test.*

class TaskFailureSupportTest {
    @Test
    fun resolveTaskFailureMessageIgnoresTransientProgressMessages() {
        val taskState = TaskState(TestTaskFailureResultStore())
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
        val taskState = TaskState(TestTaskFailureResultStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        taskState.addOrUpdate(task)

        taskState.putResult(task, "/target/file.txt", "下载进度 50% (1/2), 速度 1 MB/s, 剩余 1 秒")
        taskState.putResult(task, "/target", "目标设备已断开连接")

        assertEquals(
            "目标设备已断开连接",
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
        val taskState = TaskState(store)
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.FAILURE,
        ).withFailureSummary(
            failureCount = 1,
            firstFailurePath = "/target/file.txt",
            firstFailureMessage = "目标设备已断开连接",
        )
        taskState.addOrUpdate(task)

        val displayResults = taskState.loadFailureDisplayResults(task)

        assertEquals(listOf("/target/file.txt" to "目标设备已断开连接"), displayResults)
        assertFalse(taskState.hasLoadableRetryFailures(task))
    }
}
