package com.folderspan.ui.screen.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.data.StatusEnum
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.isPluginTransfer
import strings.AppStrings

internal data class PluginTaskAction(val title: String, val invoke: () -> Unit)

/** Transient UI projection only. No plugin request or checkpoint is stored in screen state. */
internal data class PluginTaskItem(
    val pluginId: String,
    val ref: String,
    val title: String,
    val operation: String,
    val state: String,
    val completed: Int,
    val total: Int,
    val busy: Boolean = false,
    val onPause: (() -> Unit)? = null,
    val onCancel: (() -> Unit)? = null,
    val resumeHint: Boolean = false,
    val retryHint: Boolean = false,
    val commands: List<PluginTaskAction> = emptyList(),
) {
    val status: StatusEnum get() = when (state) {
        "queued", "running", "cancelling" -> StatusEnum.LOADING
        "paused" -> StatusEnum.PAUSE
        "succeeded" -> StatusEnum.SUCCESS
        else -> StatusEnum.FAILURE
    }

    val statusLabel: String get() = when (state) {
        "queued" -> AppStrings.ui_queuing
        "running" -> AppStrings.ui_executing
        "cancelling" -> AppStrings.plugin_task_cancelling
        "paused" -> AppStrings.ui_suspended
        "succeeded" -> AppStrings.ui_completed
        "cancelled" -> AppStrings.ui_canceled
        "failed" -> AppStrings.ui_failed
        else -> AppStrings.plugin_task_needs_review
    }
}

internal class PluginTaskCenter(items: List<PluginTaskItem>) {
    val computations = items.filter { it.operation == "compute" }
    private val transfers = items.filter { it.operation == "copy" || it.operation == "move" }
        .associateBy { it.pluginId to it.ref }

    fun transferFor(task: Task): PluginTaskItem? {
        if (!task.isPluginTransfer) return null
        val pluginId = task.values["pluginSubmitter"] ?: return null
        val ref = task.values["pluginRef"] ?: return null
        return transfers[pluginId to ref]?.takeIf { it.operation == task.taskType.name.lowercase() }
    }
}

@Composable
internal fun PluginComputationCard(
    item: PluginTaskItem,
    selectionMode: Boolean,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(item.pluginId, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val completed = item.completed.coerceIn(0, item.total.coerceAtLeast(0))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.statusLabel, style = MaterialTheme.typography.bodyMedium)
                if (item.total > 0) {
                    Text("$completed / ${item.total}", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (item.total > 0) {
                LinearProgressIndicator(progress = { completed.toFloat() / item.total }, modifier = Modifier.fillMaxWidth())
            } else if (item.status == StatusEnum.LOADING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (!selectionMode) PluginTaskControls(item)
        }
    }
}

@Composable
internal fun PluginTaskControls(item: PluginTaskItem, modifier: Modifier = Modifier) {
    val compute = item.operation == "compute"
    val hint = when {
        item.state == "needsReview" -> AppStrings.plugin_task_needs_review
        item.retryHint -> AppStrings.plugin_task_retry_hint
        item.resumeHint -> AppStrings.plugin_task_resume_hint
        else -> null
    }
    if (hint != null && (!compute || item.state != "needsReview")) {
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // File transfers already have native pause and cancel controls on the same row.
    if (item.commands.isEmpty() && (!compute || item.onPause == null && item.onCancel == null)) return
    FlowRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (compute) {
            item.onPause?.let { pause ->
                TextButton(onClick = pause, enabled = !item.busy) { Text(AppStrings.ui_pause) }
            }
            item.onCancel?.let { cancel ->
                TextButton(onClick = cancel, enabled = !item.busy) { Text(AppStrings.ui_cancel_task) }
            }
        }
        if (item.commands.isNotEmpty()) {
            var expanded by remember(item.pluginId, item.ref) { mutableStateOf(false) }
            Box {
                TextButton(onClick = { expanded = true }, enabled = !item.busy) { Text(AppStrings.plugin_task_actions) }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    item.commands.forEach { command ->
                        DropdownMenuItem(
                            text = { Text(command.title) },
                            enabled = !item.busy,
                            onClick = {
                                expanded = false
                                command.invoke()
                            },
                        )
                    }
                }
            }
        }
    }
}
