package app.filemanager.ui.state.main

import androidx.compose.runtime.snapshotFlow
import app.filemanager.data.StatusEnum
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.*

class TaskStateCompletionCleanupTest {
    @Test
    fun successfulTaskCompletionClearsRuntimeStateButKeepsPath() = runBlocking {
        withTimeout(5_000L) {
            val taskState = TaskState()
            val task = Task(
                taskType = TaskType.Copy,
                key = 401L,
                status = StatusEnum.LOADING,
                values = mapOf("path" to "/target"),
            )
            taskState.addOrUpdate(task)
            taskState.replaceRetryEntries(
                task,
                listOf(
                    TaskRetryEntry(
                        entryKey = "retry-1",
                        taskType = TaskType.Copy,
                        stage = TaskRetryStage.COPY,
                        srcPath = "/source/file.txt",
                        srcProtocol = task.protocol,
                        srcProtocolId = task.protocolId,
                        destPath = "/target/file.txt",
                        destProtocol = task.protocol,
                        destProtocolId = task.protocolId,
                        state = TaskRetryState.FAILURE,
                        failureMessage = "旧失败",
                        isDirectory = false,
                        size = 1L,
                    )
                )
            )

            taskState.registerTaskHandler(task) {
                taskState.putValues(
                    task,
                    listOf(
                        "progressCur" to "3",
                        "progressMax" to "10",
                        "protocolLabel" to "S3",
                        "endpoint" to "device://peer",
                        "sourcePath" to "/source",
                        "targetPath" to "/target",
                    )
                )
                taskState.putResult(task, "/target/file.txt", "完成校验")
                taskState.putTransientResult(task, "/target/file.txt", "上传进度 100%")
                taskState.updateStatus(task, StatusEnum.SUCCESS)
            }

            snapshotFlow { taskState.revision }
                .first {
                    val storedTask = taskState.getTask(task.key)
                    storedTask != null &&
                        storedTask.status == StatusEnum.SUCCESS &&
                        storedTask.result.isEmpty() &&
                        storedTask.retryEntries.isEmpty() &&
                        storedTask.values["progressCur"] == null &&
                        storedTask.values["progressMax"] == null &&
                        storedTask.transientResultMessage() == null
                }

            val storedTask = assertNotNull(taskState.getTask(task.key))
            assertEquals(StatusEnum.SUCCESS, storedTask.status)
            assertEquals("/target", storedTask.values["path"])
            assertNull(storedTask.values["progressCur"])
            assertNull(storedTask.values["progressMax"])
            assertNull(storedTask.values["protocolLabel"])
            assertNull(storedTask.values["endpoint"])
            assertNull(storedTask.values["sourcePath"])
            assertNull(storedTask.values["targetPath"])
            assertNull(storedTask.transientResultPath())
            assertNull(storedTask.transientResultMessage())
            assertTrue(storedTask.result.isEmpty())
            assertTrue(storedTask.retryEntries.isEmpty())
        }
    }

    @Test
    fun withValuesReturnsSameTaskWhenEntriesAreUnchanged() {
        val task = Task(
            taskType = TaskType.Copy,
            key = 402L,
            status = StatusEnum.LOADING,
            values = mapOf(
                "progressCur" to "1",
                "progressMax" to "10",
            ),
        )

        val updated = task.withValues(
            listOf(
                "progressCur" to "1",
                "progressMax" to "10",
            )
        )

        assertSame(task, updated)
    }
}
