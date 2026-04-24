package app.filemanager.ui.state.main

import app.filemanager.data.StatusEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
