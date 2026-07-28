package com.folderspan.ui.components.drawer

import strings.AppStrings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.data.StatusEnum
import com.folderspan.data.file.toIcon
import com.folderspan.ui.components.dialog.TaskInfoDialog
import com.folderspan.ui.screen.task.TaskListScreen
import com.folderspan.ui.screen.task.TaskResultScreen
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskState
import org.koin.compose.koinInject

@Composable
fun AppDrawerTask() {
    val taskState = koinInject<TaskState>()
    val mainState = koinInject<MainState>()
    val tasks = remember(taskState.revision) {
        taskState.tasks.toList()
    }
    var checkedTask by remember {
        mutableStateOf<Task?>(null)
    }

    LaunchedEffect(tasks, checkedTask?.key) {
        val checkedTaskKey = checkedTask?.key ?: return@LaunchedEffect
        if (tasks.none { item -> item.key == checkedTaskKey }) {
            checkedTask = null
        }
    }

    if (tasks.isEmpty()) {
        return
    }

    AppDrawerItem(AppStrings.ui_task, actions = {
        Icon(
            Icons.Default.ChevronRight,
            AppStrings.ui_task_list,
            Modifier.clip(RoundedCornerShape(25.dp))
                .clickable { mainState.pushScreen(TaskListScreen) }
        )
    }) {
        if (tasks.size > 1) {
            NavigationDrawerItem(
                icon = { Icon(Icons.Default.TaskAlt, null) },
                label = {
                    Column {
                        Text(AppStrings.ui_task_arg0.format(arg0 = (tasks.size).toString()))
                        Text(
                            AppStrings.ui_executing_arg0_pausing_arg1_failure_arg2.format(arg0 = (tasks.count { item -> item.status == StatusEnum.LOADING }).toString(), arg1 = (tasks.count { item -> item.status == StatusEnum.PAUSE }).toString(), arg2 = (tasks.count { item -> item.status == StatusEnum.FAILURE }).toString()),
                            style = typography.bodySmall
                        )
                    }
                },
                selected = false,
                onClick = {
                    mainState.pushScreen(TaskListScreen)
                },
                badge = {
                    Icon(Icons.Default.ExpandLess, null, Modifier.rotate(90f))
                },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
            return@AppDrawerItem
        }

        val task = tasks.first()
        NavigationDrawerItem(
            icon = {
                task.ToIcon()
            },
            label = {
                Column {
                    task.ToTitle()
                    Row {
                        task.protocol.toIcon()
                        Text(
                            task.values["path"] ?: "",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = typography.bodySmall
                        )
                    }
                }
            },
            selected = false,
            onClick = {
                checkedTask = task
            },
            badge = {
                when (task.status) {
                    StatusEnum.SUCCESS -> {}
                    StatusEnum.FAILURE -> Row {
                        Icon(
                            Icons.Outlined.ErrorOutline,
                            null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.ExpandLess, null, Modifier.rotate(90f))
                    }

                    StatusEnum.PAUSE -> {
                        Icon(Icons.Default.Stop, null)
                    }

                    StatusEnum.LOADING -> CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 3.dp
                    )
                }
            },
            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
        )
    }
    if (checkedTask != null) {
        TaskInfoDialog(
            checkedTask!!,
            onConfirm = {},
            onDismiss = {
                checkedTask = null
            },
            onToResult = {
                val task = checkedTask ?: return@TaskInfoDialog
                mainState.pushScreen(TaskResultScreen(task))
                checkedTask = null
            }
        )
    }
}
