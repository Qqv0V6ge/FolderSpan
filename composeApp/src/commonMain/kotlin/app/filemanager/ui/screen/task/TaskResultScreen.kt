package app.filemanager.ui.screen.task

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CodeOff
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.error.ErrorEmptyData
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.components.text.HighlightedText
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

class TaskResultScreen(
    private val task: Task
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow

        val taskState = koinInject<TaskState>()
        val fileState = koinInject<FileState>()

        val revision = taskState.revision
        val currentTask = remember(revision) { taskState.tasks.firstOrNull { item ->  item.key == task.key } }
        val displayTask = currentTask ?: task
        val displayResults by produceState(
            initialValue = emptyList<Pair<String, String>>(),
            key1 = displayTask.key,
            key2 = revision,
        ) {
            value = withContext(Dispatchers.Default) {
                taskState.loadFailureDisplayResults(displayTask)
            }
        }
        val canRetryFailedItems by produceState(
            initialValue = taskState.hasLoadableRetryFailures(displayTask),
            key1 = displayTask.key,
            key2 = revision,
        ) {
            value = withContext(Dispatchers.Default) {
                taskState.hasLoadableRetryFailures(displayTask)
            }
        }

        // 搜索输入草稿
        var searchInputText by remember { mutableStateOf("") }
        var useRegexInput by remember { mutableStateOf(false) }
        // 已应用搜索条件（仅点击搜索按钮后更新）
        var appliedSearchText by remember { mutableStateOf("") }
        var appliedUseRegex by remember { mutableStateOf(false) }

        // 预设错误类型示例，可根据项目实际情况进行调整
        val errorTypes = displayResults.map { it.second }.toSet()

        // 多选 Chips 用到的状态
        var selectedErrorTypes by remember { mutableStateOf(setOf<String>()) }

        val inputSearchRegex = remember(searchInputText, useRegexInput) {
            if (!useRegexInput || searchInputText.isEmpty()) {
                null
            } else {
                runCatching { Regex(searchInputText, RegexOption.IGNORE_CASE) }.getOrNull()
            }
        }
        val searchErrorText = if (useRegexInput && searchInputText.isNotEmpty() && inputSearchRegex == null) {
            "正则表达式错误"
        } else {
            ""
        }
        val appliedSearchRegex = remember(appliedSearchText, appliedUseRegex) {
            if (!appliedUseRegex || appliedSearchText.isEmpty()) {
                null
            } else {
                runCatching { Regex(appliedSearchText, RegexOption.IGNORE_CASE) }.getOrNull()
            }
        }

        // 按照输入和多选过滤
        val filteredResults = displayResults.filter { (dir, errorType) ->
            val matchesSearch = when {
                appliedSearchText.isEmpty() -> true
                appliedUseRegex -> appliedSearchRegex?.containsMatchIn(dir) ?: false
                else -> dir.contains(appliedSearchText, ignoreCase = true)
            }
            // 判断目录名是否匹配搜索框中的文本
            matchesSearch &&
                    // 如果没有选中任何错误类型，则不过滤。如果有选中，则只显示被选中的类型
                    (selectedErrorTypes.isEmpty() || errorType in selectedErrorTypes)
        }

        // 用于滚动的状态
        val scrollState = rememberScrollState()

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("任务结果") },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                navigator.pop()
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        if (canRetryFailedItems) {
                            TextButton(
                                onClick = { fileState.retryFailedTask(displayTask) }
                            ) {
                                Text("重试失败项")
                            }
                        }
                    },
                )
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 8.dp)
            ) {
                // 过滤功能区域
                TextField(
                    value = searchInputText,
                    isError = searchInputText.isNotEmpty() && searchErrorText.isNotEmpty(),
                    singleLine = true,
                    onValueChange = { newText -> searchInputText = newText },
                    label = { Text("搜索目录") },
                    leadingIcon = {
                        IconButton(onClick = { useRegexInput = !useRegexInput }) {
                            Icon(
                                if (useRegexInput) Icons.Default.Code else Icons.Default.CodeOff,
                                contentDescription = "启用正则",
                            )
                        }
                    },
                    trailingIcon = {
                        IconButton(onClick = { searchInputText = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "清除")
                        }
                    },
                    supportingText = { Text(searchErrorText) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = {
                            if (useRegexInput && searchInputText.isNotEmpty() && inputSearchRegex == null) {
                                return@Button
                            }
                            appliedSearchText = searchInputText
                            appliedUseRegex = useRegexInput
                        }
                    ) {
                        Text("搜索")
                    }
                }
                // 多选 Chips：用于选择错误类型
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    errorTypes.forEach { type ->
                        FilterChip(
                            leadingIcon = { Icon(Icons.Default.Error, null) },
                            selected = type in selectedErrorTypes,
                            onClick = {
                                selectedErrorTypes = if (type in selectedErrorTypes) {
                                    selectedErrorTypes - type
                                } else {
                                    selectedErrorTypes + type
                                }
                            },
                            shape = RoundedCornerShape(25.dp),
                            label = { Text(type) }
                        )
                    }
                }

                // 根据过滤后结果展示表格
                if (filteredResults.isEmpty()) {
                    ErrorEmptyData()
                    return@Column
                }

                // 表头
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "目录",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "错误信息",
                        style = MaterialTheme.typography.titleMedium
                    )
                }

                // 遍历过滤后的 Map 条目
                filteredResults.forEach { (dir, error) ->
                    SelectionContainer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Row {
                            HighlightedText(
                                text = dir,
                                keyword = appliedSearchText,
                                useRegex = appliedUseRegex,
                                modifier = Modifier.weight(1f),
                            )
                            Text(text = error)
                        }
                    }
                }
            }
        }
    }
}
