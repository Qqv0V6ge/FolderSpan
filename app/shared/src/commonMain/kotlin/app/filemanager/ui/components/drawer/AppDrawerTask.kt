package app.filemanager.ui.components.drawer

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
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.toIcon
import app.filemanager.ui.components.dialog.TaskInfoDialog
import app.filemanager.ui.screen.task.TaskListScreen
import app.filemanager.ui.screen.task.TaskResultScreen
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskState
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

    AppDrawerItem("任务", actions = {
        Icon(
            Icons.Default.ChevronRight,
            "任务列表",
            Modifier.clip(RoundedCornerShape(25.dp))
                .clickable { mainState.pushScreen(TaskListScreen) }
        )
    }) {
        if (tasks.size > 1) {
            NavigationDrawerItem(
                icon = { Icon(Icons.Default.TaskAlt, null) },
                label = {
                    Column {
                        Text("任务(${tasks.size})")
                        Text(
                            "执行中(${tasks.count { item -> item.status == StatusEnum.LOADING }})-暂停中(${tasks.count { item -> item.status == StatusEnum.PAUSE }})-失败(${tasks.count { item -> item.status == StatusEnum.FAILURE }})",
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
