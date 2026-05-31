package app.filemanager.ui.state.main

import app.filemanager.data.StatusEnum
import app.filemanager.test.runSuspendTest
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class TaskRuntimeMetricModeTest {
    @Test
    fun ensureRuntimeByteMetricsDoesNotResetExistingTaskTotal() {
        val taskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        taskState.addOrUpdate(task)

        taskState.beginRuntimeByteMetrics(task, 10_000L)
        taskState.ensureRuntimeByteMetrics(task, 1_000L)

        val storedTask = taskState.tasks.first { item -> item.key == task.key }
        assertEquals("bytes", storedTask.values["__runtime_metric_kind"])
        assertEquals("10000", storedTask.values["__runtime_metric_total"])
    }

    @Test
    fun itemRuntimeMetricsIgnoreNestedByteItemUpdates() = runSuspendTest {
        val taskState = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        taskState.addOrUpdate(task)

        taskState.beginRuntimeItemMetrics(task, completed = 0, total = 4)
        taskState.startRuntimeByteItem(task, "/target/a.txt", 128L)
        taskState.finishRuntimeByteItem(task, "/target/a.txt", 128L)
        delay(250.milliseconds)
        taskState.putRuntimeItemProgress(task, completed = 1, total = 4)

        val storedTask = taskState.tasks.first { item -> item.key == task.key }
        assertEquals("items", storedTask.values["__runtime_metric_kind"])
        assertEquals("1", storedTask.values["__runtime_metric_completed"])
        assertEquals("4", storedTask.values["__runtime_metric_total"])
        assertTrue(storedTask.runtimeMetricSpeedText()?.endsWith(" 项/s") == true)
    }
}
