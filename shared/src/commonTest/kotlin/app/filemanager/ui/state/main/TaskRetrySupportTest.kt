package app.filemanager.ui.state.main

import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaskRetrySupportTest {
    @Test
    fun buildRetryFileSimpleInfoKeepsStoredFileSize() {
        val info = buildRetryFileSimpleInfo(
            path = "/src/a.txt",
            protocol = FileProtocol.Local,
            protocolId = "",
            isDirectory = false,
            size = 2048L,
        )

        assertEquals(2048L, info.size)
    }

    @Test
    fun recordRetryFailureStoresFailureEntryMessage() {
        val taskState = TaskState(TestTaskFailureResultStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.FAILURE,
        )
        taskState.addOrUpdate(task)

        val entry = TaskRetryEntry(
            entryKey = "copy|a",
            taskType = TaskType.Copy,
            stage = TaskRetryStage.COPY,
            srcPath = "/src/a.txt",
            srcProtocol = FileProtocol.Local,
            destPath = "/dest/a.txt",
            destProtocol = FileProtocol.Local,
            isDirectory = false,
            size = 128L,
        )

        val message = taskState.recordRetryFailure(task, entry, "写入失败", "复制失败")

        assertEquals("写入失败", message)
        assertTrue(taskState.hasFailedRetryEntries(task))
        assertFalse(taskState.getTask(task.key)?.result?.containsKey("/dest/a.txt") == true)
        val failedEntry = taskState.getFailedRetryEntries(task).first()
        assertEquals(TaskRetryState.FAILURE, failedEntry.state)
        assertEquals("写入失败", failedEntry.failureMessage)
        assertEquals(1, taskState.getFailureCount(task))
    }

    @Test
    fun recordRetrySuccessClearsDisplayedFailure() {
        val taskState = TaskState(TestTaskFailureResultStore())
        val task = Task(
            taskType = TaskType.Delete,
            status = StatusEnum.FAILURE,
        )
        taskState.addOrUpdate(task)

        val entry = TaskRetryEntry(
            entryKey = "delete|a",
            taskType = TaskType.Delete,
            stage = TaskRetryStage.DELETE,
            srcPath = "/tmp/a.txt",
            srcProtocol = FileProtocol.Local,
            isDirectory = false,
            state = TaskRetryState.FAILURE,
        )

        taskState.recordRetryFailure(task, entry, "删除失败", "删除失败")
        taskState.putResult(task, "/tmp/a.txt", "删除失败")
        taskState.recordRetrySuccess(task, entry)

        val latest = taskState.getTask(task.key)!!
        assertFalse(latest.result.containsKey("/tmp/a.txt"))
        assertTrue(taskState.getFailedRetryEntries(task).isEmpty())
        assertEquals(0, taskState.getFailureCount(task))
    }

    @Test
    fun resetRetryEntriesMovesFailureBackToPending() {
        val taskState = TaskState(TestTaskFailureResultStore())
        val task = Task(
            taskType = TaskType.Move,
            status = StatusEnum.FAILURE,
            retryEntries = listOf(
                TaskRetryEntry(
                    entryKey = "copy|a",
                    taskType = TaskType.Move,
                    stage = TaskRetryStage.COPY,
                    srcPath = "/src/a.txt",
                    srcProtocol = FileProtocol.Local,
                    destPath = "/dest/a.txt",
                    destProtocol = FileProtocol.Local,
                    isDirectory = false,
                    size = 1024L,
                    state = TaskRetryState.FAILURE,
                ),
                TaskRetryEntry(
                    entryKey = "delete|a",
                    taskType = TaskType.Move,
                    stage = TaskRetryStage.DELETE_SOURCE,
                    srcPath = "/src/a.txt",
                    srcProtocol = FileProtocol.Local,
                    isDirectory = false,
                    state = TaskRetryState.FAILURE,
                )
            )
        )
        taskState.addOrUpdate(task)

        taskState.resetRetryEntries(task, listOf("copy|a"))

        val latest = taskState.getTask(task.key)!!
        assertEquals(TaskRetryState.PENDING, latest.retryEntries.first { it.entryKey == "copy|a" }.state)
        assertEquals(TaskRetryState.FAILURE, latest.retryEntries.first { it.entryKey == "delete|a" }.state)
    }
}
