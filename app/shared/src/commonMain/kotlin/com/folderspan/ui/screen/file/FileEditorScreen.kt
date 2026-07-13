package com.folderspan.ui.screen.file

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.editor.FileEditorDocument
import com.folderspan.editor.FileEditorDocumentState
import com.folderspan.editor.FileEditorMode
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.file.FileState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

private const val EDITOR_PAGE_SIZE = 32 * 1024
private const val MAX_CACHED_EDITOR_PAGES = 3
private const val HEX_BYTES_PER_ROW = 16
private const val MAX_SEARCH_QUERY_LENGTH = 256

internal data class EditorSearchMatch(
    val start: Int,
    val length: Int,
)

class FileEditorScreen(
    private val file: FileSimpleInfo,
    private val canWrite: Boolean,
) : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val fileState = koinInject<FileState>()
        var document by remember(file, canWrite) { mutableStateOf<FileEditorDocument?>(null) }
        var openingError by remember(file, canWrite) { mutableStateOf<String?>(null) }
        var openAttempt by remember(file, canWrite) { mutableIntStateOf(0) }

        LaunchedEffect(file, canWrite, openAttempt) {
            document = null
            openingError = null
            fileState.openEditorContent(file, canWrite)
                .onSuccess { source ->
                    document = FileEditorDocument(
                        source = source,
                        initialMode = FileEditorMode.Text,
                        pageSize = EDITOR_PAGE_SIZE,
                        maxCachedPages = MAX_CACHED_EDITOR_PAGES,
                    )
                }
                .onFailure { error ->
                    openingError = error.message ?: "无法打开文件"
                }
        }

        val currentDocument = document
        if (currentDocument == null) {
            FileEditorOpeningScreen(
                fileName = file.name,
                error = openingError,
                onBack = navigator::pop,
                onRetry = { openAttempt++ },
            )
            return
        }

        FileEditorDocumentScreen(
            fileName = file.name,
            document = currentDocument,
            onBack = navigator::pop,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileEditorOpeningScreen(
    fileName: String,
    error: String?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = fileName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (error == null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "正在打开文件"
                    },
                ) {
                    CircularProgressIndicator()
                    Text("正在打开文件…")
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                ) {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(onClick = onRetry) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("重试")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileEditorDocumentScreen(
    fileName: String,
    document: FileEditorDocument,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by document.state.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var localError by remember(document) { mutableStateOf<String?>(null) }
    var showDiscardDialog by remember(document) { mutableStateOf(false) }

    fun reportFailure(result: Result<Unit>) {
        result.exceptionOrNull()?.let { error ->
            localError = error.message ?: "操作失败"
        }
    }

    LaunchedEffect(document) {
        try {
            document.initialize().also(::reportFailure)
            awaitCancellation()
        } finally {
            withContext(NonCancellable) {
                document.close()
            }
        }
    }

    fun save(onSuccess: (() -> Unit)? = null) {
        scope.launch {
            localError = null
            document.save()
                .onSuccess {
                    snackbarHostState.showSnackbar("文件已保存")
                    onSuccess?.invoke()
                }
                .also(::reportFailure)
        }
    }

    fun requestBack() {
        if (state.isDirty && state.canWrite) {
            showDiscardDialog = true
        } else {
            onBack()
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = fileName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (state.canWrite) {
                                if (state.isDirty) "有未保存更改" else "已保存"
                            } else {
                                "只读"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = ::requestBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            if (state.canWrite) {
                ExtendedFloatingActionButton(
                    onClick = {
                        if (!state.isLoading && !state.isSaving) save()
                    },
                    icon = {
                        if (state.isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Default.Save, contentDescription = null)
                        }
                    },
                    text = { Text(if (state.isSaving) "保存中" else "保存") },
                    modifier = Modifier.semantics {
                        contentDescription = if (state.isSaving) "正在保存文件" else "保存文件"
                    },
                )
            }
        },
    ) { paddingValues ->
        FileEditorContent(
            state = state,
            error = localError ?: state.error,
            onModeChange = { mode ->
                scope.launch {
                    localError = null
                    document.setMode(mode).also(::reportFailure)
                }
            },
            onForceTextMode = {
                scope.launch {
                    localError = null
                    document.forceTextMode().also(::reportFailure)
                }
            },
            onTextChange = { text ->
                localError = null
                document.updateText(text).also(::reportFailure).isSuccess
            },
            onBytesChange = { bytes ->
                localError = null
                document.updateBytes(bytes).also(::reportFailure)
            },
            onPreviousPage = {
                scope.launch {
                    localError = null
                    document.goToPage(state.pageIndex - 1L).also(::reportFailure)
                }
            },
            onNextPage = {
                scope.launch {
                    localError = null
                    document.goToPage(state.pageIndex + 1L).also(::reportFailure)
                }
            },
            onPageSelected = { pageIndex ->
                scope.launch {
                    localError = null
                    document.goToPage(pageIndex).also(::reportFailure)
                }
            },
            onRetry = {
                if (state.isDirty && state.canWrite) {
                    save()
                } else {
                    scope.launch {
                        localError = null
                        val result =
                            if (state.pageCount <= 0L) {
                                document.initialize()
                            } else {
                                document.goToPage(state.pageIndex)
                            }
                        result.also(::reportFailure)
                    }
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(bottom = if (state.canWrite) 80.dp else 0.dp),
        )
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("有未保存更改") },
            text = { Text("返回将丢弃当前文件中尚未保存的更改。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    },
                ) {
                    Text("放弃更改")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showDiscardDialog = false }) {
                        Text("继续编辑")
                    }
                    TextButton(
                        onClick = {
                            showDiscardDialog = false
                            save(onSuccess = onBack)
                        },
                    ) {
                        Text("保存并返回")
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileEditorContent(
    state: FileEditorDocumentState,
    error: String?,
    onModeChange: (FileEditorMode) -> Unit,
    onForceTextMode: () -> Unit,
    onTextChange: (String) -> Boolean,
    onBytesChange: (ByteArray) -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onPageSelected: (Long) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionEnabled = !state.isLoading && !state.isSaving
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeMatchIndex by remember { mutableIntStateOf(0) }
    val searchMatches = remember(state.mode, state.text, state.bytes, searchQuery) {
        findCurrentPageMatches(state, searchQuery)
    }
    val activeMatch = searchMatches.getOrNull(activeMatchIndex)

    LaunchedEffect(state.pageIndex, state.mode, searchQuery, searchMatches.size) {
        activeMatchIndex = 0
    }

    Column(modifier = modifier) {
        if (!state.canWrite) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null)
                    Text(
                        text = "只读模式：可以浏览文件，但无法修改或保存。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        if (state.isSaving) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "正在保存，进度 ${(state.saveProgress * 100).toInt()}%"
                    },
            ) {
                LinearProgressIndicator(
                    progress = { state.saveProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "正在保存 ${(state.saveProgress.coerceIn(0f, 1f) * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        if (error != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Assertive },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetry, enabled = interactionEnabled) {
                        Text("重试")
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (shouldShowFileEditorModeSwitcher(state.supportsTextMode, state.isTextModeForced)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                    FileEditorMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = state.mode == mode,
                            onClick = { onModeChange(mode) },
                            enabled = interactionEnabled,
                            shape = SegmentedButtonDefaults.itemShape(index, FileEditorMode.entries.size),
                            label = {
                                Text(
                                    when (mode) {
                                        FileEditorMode.Text -> "文本"
                                        FileEditorMode.Hex -> "十六进制"
                                    }
                                )
                            },
                        )
                    }
                }
            } else {
                TextButton(
                    onClick = onForceTextMode,
                    enabled = interactionEnabled,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("强制以文本打开")
                }
            }

            IconButton(onClick = { searchExpanded = !searchExpanded }) {
                Icon(
                    imageVector = if (searchExpanded) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = if (searchExpanded) "关闭当前页搜索" else "搜索当前页",
                )
            }
        }

        if (state.isTextModeForced) {
            Text(
                text = "已强制使用文本模式，无效字节会显示为替换字符。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        if (searchExpanded) {
            CurrentPageSearchBar(
                query = searchQuery,
                activeMatchIndex = activeMatchIndex,
                matchCount = searchMatches.size,
                onQueryChange = { searchQuery = it.take(MAX_SEARCH_QUERY_LENGTH) },
                onPrevious = {
                    if (searchMatches.isNotEmpty()) {
                        activeMatchIndex = (activeMatchIndex - 1 + searchMatches.size) % searchMatches.size
                    }
                },
                onNext = {
                    if (searchMatches.isNotEmpty()) {
                        activeMatchIndex = (activeMatchIndex + 1) % searchMatches.size
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        HorizontalDivider()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            when (state.mode) {
                FileEditorMode.Text -> TextPageEditor(
                    text = state.text,
                    readOnly = !state.canWrite || !interactionEnabled,
                    searchMatch = activeMatch,
                    onTextChange = onTextChange,
                    modifier = Modifier.fillMaxSize(),
                )

                FileEditorMode.Hex -> HexPageEditor(
                    bytes = state.bytes,
                    pageStartOffset = state.pageStartOffset,
                    readOnly = !state.canWrite || !interactionEnabled,
                    searchMatches = searchMatches,
                    activeSearchMatch = activeMatch,
                    onBytesChange = onBytesChange,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (state.isLoading) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.semantics {
                                liveRegion = LiveRegionMode.Polite
                                contentDescription = "正在读取文件分页"
                            },
                        ) {
                            CircularProgressIndicator()
                            Text("正在读取当前页…")
                        }
                    }
                }
            }
        }

        if (shouldShowFileEditorPageNavigation(state.pageCount)) {
            HorizontalDivider()
            PageNavigationBar(
                currentPage = state.pageIndex,
                pageCount = state.pageCount,
                pageStartOffset = state.pageStartOffset,
                pageEndOffsetExclusive = state.pageEndOffsetExclusive,
                enabled = interactionEnabled,
                onPreviousPage = onPreviousPage,
                onNextPage = onNextPage,
                onPageSelected = onPageSelected,
            )
        }
    }
}

@Composable
private fun CurrentPageSearchBar(
    query: String,
    activeMatchIndex: Int,
    matchCount: Int,
    onQueryChange: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            label = { Text("搜索当前页") },
            placeholder = { Text("文本或 0xFF0A") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            supportingText = {
                Text(
                    when {
                        query.isBlank() -> "输入内容开始搜索"
                        matchCount == 0 -> "未找到"
                        else -> "${activeMatchIndex + 1} / $matchCount"
                    }
                )
            },
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onPrevious, enabled = matchCount > 0) {
            Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = "上一个匹配项")
        }
        IconButton(onClick = onNext, enabled = matchCount > 0) {
            Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = "下一个匹配项")
        }
    }
}

@Composable
private fun TextPageEditor(
    text: String,
    readOnly: Boolean,
    searchMatch: EditorSearchMatch?,
    onTextChange: (String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val textStyle = MaterialTheme.typography.bodyMedium.copy(
        color = MaterialTheme.colorScheme.onSurface,
        fontFamily = FontFamily.Monospace,
    )
    var fieldValue by remember { mutableStateOf(TextFieldValue(text)) }

    LaunchedEffect(text) {
        if (fieldValue.text != text) fieldValue = TextFieldValue(text)
    }
    LaunchedEffect(searchMatch) {
        searchMatch?.let { match ->
            fieldValue = fieldValue.copy(
                selection = TextRange(
                    start = match.start.coerceIn(0, fieldValue.text.length),
                    end = (match.start + match.length).coerceIn(0, fieldValue.text.length),
                )
            )
        }
    }

    BasicTextField(
        value = fieldValue,
        onValueChange = { updated ->
            if (readOnly || onTextChange(updated.text)) fieldValue = updated
        },
        readOnly = readOnly,
        textStyle = textStyle,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface)
            .padding(16.dp)
            .semantics {
                contentDescription = if (readOnly) "文本内容，只读" else "文本内容编辑器"
            },
    )
}

@Composable
private fun HexPageEditor(
    bytes: ByteArray,
    pageStartOffset: Long,
    readOnly: Boolean,
    searchMatches: List<EditorSearchMatch>,
    activeSearchMatch: EditorSearchMatch?,
    onBytesChange: (ByteArray) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lineCount = (bytes.size + HEX_BYTES_PER_ROW - 1) / HEX_BYTES_PER_ROW
    val listState = rememberLazyListState()
    val matchedRows = remember(searchMatches) {
        buildSet {
            searchMatches.forEach { match ->
                val firstRow = match.start / HEX_BYTES_PER_ROW
                val lastRow = (match.start + match.length - 1).coerceAtLeast(match.start) /
                        HEX_BYTES_PER_ROW
                for (row in firstRow..lastRow) add(row)
            }
        }
    }
    val activeMatchedRow = activeSearchMatch?.start?.div(HEX_BYTES_PER_ROW)

    LaunchedEffect(activeSearchMatch) {
        activeSearchMatch?.let { match ->
            listState.animateScrollToItem(match.start / HEX_BYTES_PER_ROW)
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val showAscii = maxWidth >= 600.dp
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
        ) {
            items(
                count = lineCount,
                key = { lineIndex -> pageStartOffset + lineIndex * HEX_BYTES_PER_ROW.toLong() },
                contentType = { "hex-row" },
            ) { lineIndex ->
                val startIndex = lineIndex * HEX_BYTES_PER_ROW
                val endIndex = (startIndex + HEX_BYTES_PER_ROW).coerceAtMost(bytes.size)
                val hasSearchMatch = lineIndex in matchedRows
                val hasActiveSearchMatch = lineIndex == activeMatchedRow
                HexEditorRow(
                    offset = pageStartOffset + startIndex,
                    bytes = bytes.copyOfRange(startIndex, endIndex),
                    readOnly = readOnly,
                    showAscii = showAscii,
                    onLineChange = { lineBytes ->
                        if (lineBytes.size == endIndex - startIndex) {
                            val updated = bytes.copyOf()
                            lineBytes.copyInto(updated, destinationOffset = startIndex)
                            onBytesChange(updated)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            when {
                                hasActiveSearchMatch -> MaterialTheme.colorScheme.primaryContainer
                                hasSearchMatch -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.surface
                            }
                        ),
                )
            }
        }
    }
}

@Composable
private fun HexEditorRow(
    offset: Long,
    bytes: ByteArray,
    readOnly: Boolean,
    showAscii: Boolean,
    onLineChange: (ByteArray) -> Unit,
    modifier: Modifier = Modifier,
) {
    val canonicalText = bytes.toHexText()
    var draft by remember(offset, canonicalText) { mutableStateOf(canonicalText) }
    var isFocused by remember(offset) { mutableStateOf(false) }
    val textStyle = MaterialTheme.typography.bodySmall.copy(
        color = MaterialTheme.colorScheme.onSurface,
        fontFamily = FontFamily.Monospace,
    )

    Row(
        modifier = modifier
            .height(48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = offset.toHexOffset(),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(88.dp),
        )
        BasicTextField(
            value = draft,
            onValueChange = { input ->
                val digits = input.filter(Char::isHexDigit).uppercase()
                if (digits.length > HEX_BYTES_PER_ROW * 2) return@BasicTextField
                draft = digits.toSpacedHex()
                if (digits.length == bytes.size * 2 && digits.length % 2 == 0) {
                    digits.parseHexBytes()?.let(onLineChange)
                }
            },
            readOnly = readOnly,
            singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .onFocusChanged { focusState ->
                    val wasFocused = isFocused
                    isFocused = focusState.isFocused
                    if (wasFocused && !focusState.isFocused) {
                        val digits = draft.filter(Char::isHexDigit)
                        if (digits.length != bytes.size * 2) {
                            draft = canonicalText
                        }
                    }
                }
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 8.dp, vertical = 10.dp)
                .semantics {
                    contentDescription = if (readOnly) {
                        "偏移 ${offset.toHexOffset()} 的十六进制内容，只读"
                    } else {
                        "编辑偏移 ${offset.toHexOffset()} 的十六进制内容"
                    }
                },
        )
        if (showAscii) {
            Text(
                text = bytes.toAsciiPreview(),
                style = textStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .width(152.dp)
                    .padding(start = 12.dp),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PageNavigationBar(
    currentPage: Long,
    pageCount: Long,
    pageStartOffset: Long,
    pageEndOffsetExclusive: Long,
    enabled: Boolean,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onPageSelected: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val normalizedPageCount = pageCount.coerceAtLeast(1L)
    val displayPage = (currentPage + 1L).coerceIn(1L, normalizedPageCount)
    var showJumpDialog by remember { mutableStateOf(false) }
    var pageInput by remember(displayPage) { mutableStateOf(displayPage.toString()) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(
            onClick = onPreviousPage,
            enabled = enabled && currentPage > 0L,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
                contentDescription = "上一页",
            )
        }
        TextButton(
            onClick = { showJumpDialog = true },
            enabled = enabled,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "第 $displayPage / $normalizedPageCount 页",
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    text = "字节 $pageStartOffset–$pageEndOffsetExclusive · 点击跳转",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(
            onClick = onNextPage,
            enabled = enabled && currentPage + 1L < pageCount,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                contentDescription = "下一页",
            )
        }
    }

    if (showJumpDialog) {
        val targetPage = pageInput.toLongOrNull()
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            title = { Text("跳转到页面") },
            text = {
                OutlinedTextField(
                    value = pageInput,
                    onValueChange = { input -> pageInput = input.filter(Char::isDigit).take(18) },
                    label = { Text("页码（1–$normalizedPageCount）") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        targetPage?.let { page -> onPageSelected(page - 1L) }
                        showJumpDialog = false
                    },
                    enabled = targetPage != null && targetPage in 1L..normalizedPageCount,
                ) {
                    Text("跳转")
                }
            },
            dismissButton = {
                TextButton(onClick = { showJumpDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}

private fun Char.isHexDigit(): Boolean =
    this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

internal fun shouldShowFileEditorModeSwitcher(
    supportsTextMode: Boolean,
    isTextModeForced: Boolean,
): Boolean = supportsTextMode || isTextModeForced

internal fun shouldShowFileEditorPageNavigation(pageCount: Long): Boolean = pageCount > 1L

private fun findCurrentPageMatches(
    state: FileEditorDocumentState,
    query: String,
): List<EditorSearchMatch> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return emptyList()
    return when (state.mode) {
        FileEditorMode.Text -> findTextMatches(state.text, normalizedQuery)
        FileEditorMode.Hex -> findByteMatches(state.bytes, normalizedQuery.toSearchBytes())
    }
}

internal fun findTextMatches(text: String, query: String): List<EditorSearchMatch> = buildList {
    var searchFrom = 0
    while (searchFrom <= text.length - query.length) {
        val matchStart = text.indexOf(query, startIndex = searchFrom, ignoreCase = true)
        if (matchStart < 0) break
        add(EditorSearchMatch(matchStart, query.length))
        searchFrom = matchStart + query.length.coerceAtLeast(1)
    }
}

internal fun String.toSearchBytes(): ByteArray {
    val trimmed = trim()
    val explicitHex = trimmed.startsWith("0x", ignoreCase = true) || trimmed.any(Char::isWhitespace)
    if (!explicitHex) return trimmed.encodeToByteArray()
    val hexDigits = trimmed
        .removePrefix("0x")
        .removePrefix("0X")
        .filterNot(Char::isWhitespace)
    return if (hexDigits.isNotEmpty() && hexDigits.length % 2 == 0 && hexDigits.all(Char::isHexDigit)) {
        hexDigits.parseHexBytes() ?: byteArrayOf()
    } else {
        trimmed.encodeToByteArray()
    }
}

internal fun findByteMatches(bytes: ByteArray, query: ByteArray): List<EditorSearchMatch> = buildList {
    if (query.isEmpty() || query.size > bytes.size) return@buildList
    var index = 0
    while (index <= bytes.size - query.size) {
        var queryIndex = 0
        while (queryIndex < query.size && bytes[index + queryIndex] == query[queryIndex]) {
            queryIndex += 1
        }
        if (queryIndex == query.size) {
            add(EditorSearchMatch(index, query.size))
            index += query.size
        } else {
            index += 1
        }
    }
}

private fun ByteArray.toHexText(): String = joinToString(separator = " ") { byte ->
    val value = byte.toInt() and 0xFF
    buildString(2) {
        append(HEX_DIGITS[value ushr 4])
        append(HEX_DIGITS[value and 0x0F])
    }
}

private fun String.toSpacedHex(): String = chunked(2).joinToString(" ")

private fun String.parseHexBytes(): ByteArray? {
    if (length % 2 != 0) return null
    return ByteArray(length / 2) { byteIndex ->
        val high = HEX_DIGITS.indexOf(this[byteIndex * 2].uppercaseChar())
        val low = HEX_DIGITS.indexOf(this[byteIndex * 2 + 1].uppercaseChar())
        if (high < 0 || low < 0) return null
        ((high shl 4) or low).toByte()
    }
}

private fun ByteArray.toAsciiPreview(): String = buildString(size) {
    this@toAsciiPreview.forEach { byte ->
        val value = byte.toInt() and 0xFF
        append(if (value in 0x20..0x7E) value.toChar() else '.')
    }
}

private fun Long.toHexOffset(): String {
    if (this < 0L) return "-$this"
    val hex = toString(16).uppercase()
    return "0x${hex.padStart(8, '0')}"
}

private const val HEX_DIGITS = "0123456789ABCDEF"
