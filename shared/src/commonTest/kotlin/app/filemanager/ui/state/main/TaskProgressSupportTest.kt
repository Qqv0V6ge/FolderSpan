package app.filemanager.ui.state.main

import app.filemanager.data.StatusEnum
import kotlin.test.Test
import kotlin.test.assertEquals

class TaskProgressSupportTest {
    @Test
    fun putCreatingFolderProgressRecordsConcretePath() {
        val taskState = TaskState()
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
        )
        taskState.addOrUpdate(task)

        taskState.putCreatingFolderProgress(task, "/target/new-folder")

        val storedTask = taskState.tasks.first { it.key == task.key }
        assertEquals("/target/new-folder", storedTask.values["path"])
        assertEquals("正在创建文件夹：/target/new-folder", storedTask.result[""])
    }

    @Test
    fun buildCreatingFolderMessageFallsBackWhenPathIsBlank() {
        assertEquals("正在创建文件夹中...", buildCreatingFolderMessage(""))
    }
}
