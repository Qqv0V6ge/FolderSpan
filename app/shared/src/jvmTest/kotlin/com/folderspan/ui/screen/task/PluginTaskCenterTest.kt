package com.folderspan.ui.screen.task

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.data.StatusEnum
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskType
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginTaskCenterTest {
    private val computation = PluginTaskItem(
        pluginId = "io.sample", ref = "opaque-task-ref", title = "Index documents",
        operation = "compute", state = "running", completed = 2, total = 7,
    )

    @Test
    fun onlyComputationsGetAnIndependentCardAndTransfersRequireAnExactMatch() {
        val copy = computation.copy(operation = "copy", ref = "copy-ref")
        val center = PluginTaskCenter(listOf(computation, copy))
        assertEquals(listOf(computation), center.computations)
        val task = Task(TaskType.Copy, status = StatusEnum.LOADING, values = mapOf(
            "pluginDirectoryScoped" to "true", "pluginSubmitter" to copy.pluginId, "pluginRef" to copy.ref,
        ))
        assertEquals(copy, center.transferFor(task))
        assertNull(center.transferFor(task.withValue("pluginSubmitter", "io.other")))
        assertNull(center.transferFor(task.withValue("pluginRef", "other")))
        assertNull(center.transferFor(task.withValue("pluginDirectoryScoped", "false")))
        assertNull(center.transferFor(task.copy(taskType = TaskType.Move)))
        assertTrue(PluginTaskCenter(emptyList()).computations.isEmpty())
        assertEquals(StatusEnum.LOADING, computation.copy(state = "cancelling").status)
        assertEquals(StatusEnum.FAILURE, computation.copy(state = "needsReview").status)
        assertEquals(StatusEnum.PAUSE, computation.copy(state = "paused").status)
        assertEquals(StatusEnum.SUCCESS, computation.copy(state = "succeeded").status)
    }

    @Test
    fun computeControlsExposePauseCancelAndSignedActionsWithoutDisplayingTheHandle() = runComposeUiTest {
        val events = mutableListOf<String>()
        val item = mutableStateOf(computation.copy(
            onPause = { events.add("pause") }, onCancel = { events.add("cancel") },
            commands = listOf(PluginTaskAction("Inspect results") { events.add("inspect") }),
        ))
        setContent {
            MaterialTheme { PluginComputationCard(item.value, selectionMode = false) }
        }
        onNodeWithText(computation.title).assertIsDisplayed()
        onNodeWithText(computation.ref, substring = true).assertDoesNotExist()
        onNodeWithText("2 / 7").assertIsDisplayed()
        onNodeWithText(AppStrings.ui_pause).performClick()
        onNodeWithText(AppStrings.ui_cancel_task).performClick()
        onNodeWithText(AppStrings.plugin_task_actions).performClick()
        onNodeWithText("Inspect results").performClick()
        assertEquals(listOf("pause", "cancel", "inspect"), events)
        item.value = item.value.copy(busy = true)
        onNodeWithText(AppStrings.plugin_task_actions).assertIsNotEnabled()
        onNodeWithText(AppStrings.ui_cancel_task).assertIsNotEnabled()
    }

    @Test
    fun resumeAndRetryAreGuidanceOnlyAndTransferControlsAreNotDuplicated() = runComposeUiTest {
        val item = mutableStateOf(computation.copy(state = "paused", resumeHint = true))
        setContent {
            MaterialTheme { PluginTaskControls(item.value) }
        }
        onNodeWithText(AppStrings.plugin_task_resume_hint).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_continue_task).assertDoesNotExist()
        item.value = computation.copy(
            operation = "move", state = "failed", retryHint = true,
            onPause = { error("native transfer owns pause") }, onCancel = { error("native transfer owns cancel") },
        )
        onNodeWithText(AppStrings.plugin_task_retry_hint).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_cancel_task).assertDoesNotExist()
        onNodeWithText(AppStrings.ui_pause).assertDoesNotExist()
        onNodeWithText(AppStrings.plugin_task_actions).assertDoesNotExist()
    }
}
