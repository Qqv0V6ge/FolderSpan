package app.filemanager.ui.state.main

import app.filemanager.data.StatusEnum
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds

class TaskProgressSupportTest {
    @Test
    fun putCreatingFolderProgressRecordsConcretePath() {
        val taskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        taskState.addOrUpdate(task)

        taskState.putCreatingFolderProgress(task, "/target/new-folder")

        val storedTask = taskState.tasks.first { it.key == task.key }
        assertEquals("/target/new-folder", storedTask.values["path"])
        assertEquals("", storedTask.transientResultPath())
        assertEquals("正在创建文件夹：/target/new-folder", storedTask.transientResultMessage())
        assertNull(storedTask.result[""])
    }

    @Test
    fun buildCreatingFolderMessageFallsBackWhenPathIsBlank() {
        assertEquals("正在创建文件夹中...", buildCreatingFolderMessage(""))
    }

    @Test
    fun removeResultAlsoClearsTransientMessageForMatchingPath() {
        val taskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        taskState.addOrUpdate(task)

        taskState.putResult(task, "/target/a.txt", "开始传输")
        taskState.removeResult(task, "/target/a.txt")

        val storedTask = taskState.tasks.first { it.key == task.key }
        assertNull(storedTask.transientResultPath())
        assertNull(storedTask.transientResultMessage())
    }

    @Test
    fun byteRuntimeMetricsExposeSpeedEtaAndParallelCount() {
        runBlocking {
            val taskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
            val task = Task(
                taskType = TaskType.Copy,
                status = StatusEnum.LOADING,
            )
            taskState.addOrUpdate(task)

            taskState.beginRuntimeByteMetrics(task, 1_000L)
            taskState.startRuntimeByteItem(task, "/target/a.txt", 1_000L)
            taskState.putTransientResult(task, "/target/a.txt", "开始传输")
            delay(250.milliseconds)
            taskState.putRuntimeByteProgress(task, "/target/a.txt", 500L)
            taskState.updateRuntimeByteMetrics(task, 2_000L)

            val storedTask = taskState.tasks.first { it.key == task.key }
            assertNotNull(storedTask.runtimeMetricSpeedText())
            assertNotNull(storedTask.runtimeMetricRemainingText())
            assertEquals(1, storedTask.activeParallelCount())
        }
    }

    @Test
    fun itemRuntimeMetricsExposeSpeedAndEta() {
        runBlocking {
            val taskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
            val task = Task(
                taskType = TaskType.Delete,
                status = StatusEnum.LOADING,
            )
            taskState.addOrUpdate(task)

            taskState.beginRuntimeItemMetrics(task, completed = 0, total = 4)
            delay(250.milliseconds)
            taskState.putRuntimeItemProgress(task, completed = 1, total = 4)

            val storedTask = taskState.tasks.first { it.key == task.key }
            assertNotNull(storedTask.runtimeMetricSpeedText())
            assertNotNull(storedTask.runtimeMetricRemainingText())
        }
    }
}
