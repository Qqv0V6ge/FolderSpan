package app.filemanager.ui.state.main

import app.filemanager.data.StatusEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TaskFailureSupportTest {
    @Test
    fun resolveTaskFailureMessageIgnoresTransientProgressMessages() {
        val taskState = TaskState()
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        taskState.addOrUpdate(task)

        taskState.putResult(task, "/target/file.txt", "开始传输")
        taskState.putResult(task, "/target/file.txt", "传输进度 50% (1/2), 速度 1 MB/s, 剩余 1 秒")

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
        val taskState = TaskState()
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
}
