package com.folderspan.ui.screen.task

import strings.AppStrings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CodeOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.security.compileSafeUserRegex
import com.folderspan.ui.components.error.ErrorEmptyData
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.components.text.HighlightedText
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

internal data class TaskResultListItem(
    val stableKey: String,
    val path: String,
    val message: String,
)

internal fun buildTaskResultListItems(results: List<Pair<String, String>>): List<TaskResultListItem> {
    val pathOccurrences = mutableMapOf<String, Int>()
    return results.map { (path, message) ->
        val occurrence = pathOccurrences.getOrElse(path) { 0 }
        pathOccurrences[path] = occurrence + 1
        TaskResultListItem(
            stableKey = "task-result:$path\u0000$occurrence",
            path = path,
            message = message,
        )
    }
}

internal fun filterTaskResultListItems(
    items: List<TaskResultListItem>,
    searchText: String,
    useRegex: Boolean,
    searchRegex: Regex?,
    selectedMessageTypes: Set<String>,
): List<TaskResultListItem> = items.filter { item ->
    val matchesSearch = when {
        searchText.isEmpty() -> true
        useRegex -> item.path.length <= 4_096 && (searchRegex?.containsMatchIn(item.path) ?: false)
        else -> item.path.contains(searchText, ignoreCase = true)
    }
    matchesSearch &&
        (selectedMessageTypes.isEmpty() || item.message in selectedMessageTypes)
}

class TaskResultScreen(
    private val task: Task
) : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow

        val taskState = koinInject<TaskState>()

        val revision = taskState.revision
        val currentTask = remember(revision) { taskState.tasks.firstOrNull { item -> item.key == task.key } }
        val displayTask = currentTask ?: task
        val displayResults by produceState(
            initialValue = emptyList(),
            key1 = displayTask.key,
            key2 = revision,
        ) {
            value = withContext(Dispatchers.Default) {
                taskState.loadTaskDisplayResultsSnapshot(displayTask)
            }
        }
        // 搜索输入草稿
        var searchInputText by remember { mutableStateOf("") }
        var useRegexInput by remember { mutableStateOf(false) }
        // 已应用搜索条件（仅点击搜索按钮后更新）
        var appliedSearchText by remember { mutableStateOf("") }
        var appliedUseRegex by remember { mutableStateOf(false) }

        val resultItems = remember(displayResults) {
            buildTaskResultListItems(displayResults)
        }
        val messageTypes = remember(resultItems) {
            resultItems.mapTo(linkedSetOf()) { item -> item.message }
        }
        val messageTypeItems = remember(messageTypes) { messageTypes.toList() }

        // 多选 Chips 用到的状态
        var selectedMessageTypes by remember { mutableStateOf(setOf<String>()) }

        val inputSearchRegex = remember(searchInputText, useRegexInput) {
            if (!useRegexInput || searchInputText.isEmpty()) {
                null
            } else {
                runCatching {
                    compileSafeUserRegex(searchInputText, setOf(RegexOption.IGNORE_CASE))
                }.getOrNull()
            }
        }
        val searchErrorText = if (useRegexInput && searchInputText.isNotEmpty() && inputSearchRegex == null) {
            AppStrings.ui_regular_expression_error
        } else {
            ""
        }
        val appliedSearchRegex = remember(appliedSearchText, appliedUseRegex) {
            if (!appliedUseRegex || appliedSearchText.isEmpty()) {
                null
            } else {
                runCatching {
                    compileSafeUserRegex(appliedSearchText, setOf(RegexOption.IGNORE_CASE))
                }.getOrNull()
            }
        }

        // 按照输入和多选过滤
        val filteredResults = remember(
            resultItems,
            appliedSearchText,
            appliedUseRegex,
            appliedSearchRegex,
            selectedMessageTypes,
        ) {
            filterTaskResultListItems(
                items = resultItems,
                searchText = appliedSearchText,
                useRegex = appliedUseRegex,
                searchRegex = appliedSearchRegex,
                selectedMessageTypes = selectedMessageTypes,
            )
        }

        // 用于滚动的状态
        val listState = rememberLazyListState()

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(AppStrings.ui_task_results) },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                navigator.pop()
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                )
            }
        ) { paddingValues ->
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxSize()
                    .padding(horizontal = 8.dp)
            ) {
                // 过滤功能区域
                item(
                    key = "task-result-filters",
                    contentType = "filters",
                ) {
                    Column {
                        TextField(
                            value = searchInputText,
                            isError = searchInputText.isNotEmpty() && searchErrorText.isNotEmpty(),
                            singleLine = true,
                            onValueChange = { newText -> searchInputText = newText },
                            label = { Text(AppStrings.ui_search_path) },
                            leadingIcon = {
                                IconButton(onClick = { useRegexInput = !useRegexInput }) {
                                    Icon(
                                        if (useRegexInput) Icons.Default.Code else Icons.Default.CodeOff,
                                        contentDescription = AppStrings.ui_enable_regex,
                                    )
                                }
                            },
                            trailingIcon = {
                                IconButton(onClick = { searchInputText = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = AppStrings.ui_clear_7b15e5e8)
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
                                Text(AppStrings.ui_search)
                            }
                        }
                        // 多选 Chips：用于选择信息类型
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = messageTypeItems,
                                key = { type -> type },
                                contentType = { "message-type" },
                            ) { type ->
                                FilterChip(
                                    leadingIcon = { Icon(Icons.Default.Info, null) },
                                    selected = type in selectedMessageTypes,
                                    onClick = {
                                        selectedMessageTypes = if (type in selectedMessageTypes) {
                                            selectedMessageTypes - type
                                        } else {
                                            selectedMessageTypes + type
                                        }
                                    },
                                    shape = RoundedCornerShape(25.dp),
                                    label = { Text(type) }
                                )
                            }
                        }
                    }
                }

                // 根据过滤后结果展示表格
                if (filteredResults.isEmpty()) {
                    item(
                        key = "task-result-empty",
                        contentType = "empty",
                    ) {
                        ErrorEmptyData()
                    }
                } else {
                    // 表头
                    item(
                        key = "task-result-table-header",
                        contentType = "table-header",
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = AppStrings.ui_path,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = AppStrings.ui_information,
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }

                    // 仅组合当前视口附近的结果条目
                    items(
                        items = filteredResults,
                        key = { item -> item.stableKey },
                        contentType = { "result" },
                    ) { item ->
                        SelectionContainer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Row {
                                HighlightedText(
                                    text = item.path,
                                    keyword = appliedSearchText,
                                    useRegex = appliedUseRegex,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(text = item.message)
                            }
                        }
                    }
                }
            }
        }
    }
}
