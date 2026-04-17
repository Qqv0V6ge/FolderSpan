package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.clipboard.ClipboardContent
import app.filemanager.clipboard.parseClipboardContent
import app.filemanager.clipboard.readClipboardContent
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.Local
import app.filemanager.extensions.replaceLast
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.HomeState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.tooling.preview.Preview

@Stable
internal class ClipboardOpenState(
    private val fileState: FileState,
    private val homeState: HomeState,
    private val scope: CoroutineScope
) {
    var showDialog by mutableStateOf(false)
        private set
    var candidates by mutableStateOf<List<ClipboardPathCandidate>>(emptyList())
        private set

    fun openFromClipboard() {
        scope.launch {
            val content = readClipboardContent() ?: return@launch
            logClipboardContent(content)
            val parsed = parseClipboardContent(content)
            parsed.urls.forEach { url -> LogKit.i("Clipboard URL: $url") }

            val resolvedCandidates = withContext(Dispatchers.Default) {
                resolveClipboardCandidates(parsed.paths)
            }

            when (resolvedCandidates.size) {
                0 -> Unit
                1 -> resolvedCandidates.first().let { candidate ->
                    openPathWithCheckedFiles(listOf(candidate.fileInfo), candidate.openPath)
                }

                else -> {
                    val uniqueOpenPaths = resolvedCandidates
                        .map { item ->  normalizeOpenPath(item.openPath) }
                        .distinct()
                    if (uniqueOpenPaths.size == 1) {
                        val openPath = resolvedCandidates.first().openPath
                        val highlightFiles = resolvedCandidates.map { item ->  item.fileInfo }
                        openPathWithCheckedFiles(highlightFiles, openPath)
                    } else {
                        candidates = resolvedCandidates
                        showDialog = true
                    }
                }
            }
        }
    }

    fun selectCandidate(candidate: ClipboardPathCandidate) {
        showDialog = false
        candidates = emptyList()
        openPathWithCheckedFiles(listOf(candidate.fileInfo), candidate.openPath)
    }

    fun dismissDialog() {
        showDialog = false
        candidates = emptyList()
    }

    private fun openPathWithCheckedFiles(files: Collection<FileSimpleInfo>, openPath: String) {
        homeState.applyAutoHighlight(files)
        scope.launch(Dispatchers.Default) {
            if (fileState.deskType.value is Local) {
                fileState.updatePath(openPath)
            } else {
                fileState.updateDesk(FileProtocol.Local, Local(), pathOverride = openPath)
            }
        }
    }

    private fun resolveClipboardCandidates(paths: List<String>): List<ClipboardPathCandidate> {
        val result = LinkedHashMap<String, ClipboardPathCandidate>()
        paths.forEach { rawPath ->
            val info = FileUtils.getFile(rawPath).getOrNull() ?: return@forEach
            val parentPath = info.path.replaceLast(info.name, "")
            val openPath = parentPath.ifBlank { info.path }
            if (openPath.isNotBlank() && info.path.isNotBlank()) {
                val displayPath = info.path
                if (!result.containsKey(displayPath)) {
                    result[displayPath] = ClipboardPathCandidate(
                        displayPath = displayPath,
                        openPath = openPath,
                        fileInfo = info
                    )
                }
            }
        }
        return result.values.toList()
    }

    private fun logClipboardContent(content: ClipboardContent) {
        content.texts.forEach { text ->
            LogKit.i("Clipboard text: $text")
        }
        content.filePaths.forEach { path ->
            LogKit.i("Clipboard file: $path")
        }
    }
}

@Composable
internal fun rememberClipboardOpenState(
    fileState: FileState,
    homeState: HomeState,
    scope: CoroutineScope = rememberCoroutineScope()
): ClipboardOpenState {
    return remember(fileState, homeState, scope) {
        ClipboardOpenState(fileState, homeState, scope)
    }
}

@Composable
internal fun ClipboardPathDialog(
    candidates: List<ClipboardPathCandidate>,
    onSelect: (ClipboardPathCandidate) -> Unit,
    onDismiss: () -> Unit
) {
    val listState = rememberLazyListState()

    LaunchedEffect(candidates) {
        if (candidates.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择要打开的目录") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .heightIn(max = 320.dp)
                    .clip(RoundedCornerShape(12.dp)),
                state = listState,
                contentPadding = PaddingValues(8.dp),
            ) {
                itemsIndexed(
                    items = candidates,
                    key = { _, candidate -> candidate.displayPath }
                ) { index, candidate ->
                    ListItem(
                        headlineContent = {
                            Text(
                                candidate.displayPath,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingContent = {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null
                            )
                        },
                        trailingContent = {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null
                            )
                        },
                        colors = ListItemDefaults.colors(
                            containerColor = Color.Transparent
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(candidate) }
                    )
                    if (index != candidates.lastIndex) {
                        HorizontalDivider(modifier = Modifier.padding(start = 56.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Preview
@Composable
private fun ClipboardPathDialogPreview() {
    ClipboardPathDialog(
        candidates = listOf(
            ClipboardPathCandidate(
                displayPath = "/Documents/Work",
                openPath = "/Documents/Work",
                fileInfo = FileSimpleInfo(
                    name = "Work",
                    isDirectory = true,
                    isHidden = false,
                    path = "/Documents/Work",
                    mineType = "",
                    size = 0,
                    createdDate = 0,
                    updatedDate = 0
                )
            ),
            ClipboardPathCandidate(
                displayPath = "/Downloads",
                openPath = "/Downloads",
                fileInfo = FileSimpleInfo(
                    name = "Downloads",
                    isDirectory = true,
                    isHidden = false,
                    path = "/Downloads",
                    mineType = "",
                    size = 0,
                    createdDate = 0,
                    updatedDate = 0
                )
            )
        ),
        onSelect = { _ -> },
        onDismiss = {}
    )
}

internal data class ClipboardPathCandidate(
    val displayPath: String,
    val openPath: String,
    val fileInfo: FileSimpleInfo
)

private fun normalizeOpenPath(path: String): String {
    val separator = PathUtils.getPathSeparator()
    var normalized = path.trim()
    if (normalized == separator) return separator
    while (normalized.endsWith(separator) && normalized.length > separator.length) {
        normalized = normalized.dropLast(separator.length)
    }
    return normalized
}
