package com.folderspan.ui.screen.file

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Velocity
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.editor.EditorEncodingConfidence
import com.folderspan.editor.ApplicationPrivateEditorLineIndexCache
import com.folderspan.editor.ApplicationPrivateEditorBackupStore
import com.folderspan.editor.ApplicationPrivateEditorRecoveryJournalStore
import com.folderspan.editor.EditorNewlineKind
import com.folderspan.editor.EditorModification
import com.folderspan.editor.EditorModificationKind
import com.folderspan.editor.EditorSearchMode
import com.folderspan.editor.EditorSearchDirection
import com.folderspan.editor.EditorSearchHistoryEntry
import com.folderspan.editor.EditorSearchHistoryStore
import com.folderspan.editor.EditorSearchRange
import com.folderspan.editor.EditorSearchRequest
import com.folderspan.editor.EditorSearchResult
import com.folderspan.editor.EditorReplaceRequest
import com.folderspan.editor.EditorSavePreview
import com.folderspan.editor.EditorBackupMode
import com.folderspan.editor.EditorTextEncoding
import com.folderspan.editor.EditorStatisticsRequest
import com.folderspan.editor.EditorStatisticsScope
import com.folderspan.editor.editorFileInformation
import com.folderspan.editor.FileEditorDocument
import com.folderspan.editor.FileEditorDocumentState
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.components.dialog.EditorDialog
import com.folderspan.ui.components.dialog.EditorDialogAction
import com.folderspan.ui.components.dialog.EditorDialogPropertyRow
import com.folderspan.ui.components.dialog.EditorDialogSection
import com.folderspan.ui.components.dialog.EditorDialogSectionTone
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.file.FileState
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import com.folderspan.extensions.formatFileSize
import com.folderspan.extensions.timestampToSyncDate
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.russhwolf.settings.Settings
import org.koin.compose.koinInject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val EDITOR_PAGE_SIZE = 32 * 1024
private const val MAX_CACHED_EDITOR_PAGES = 3
private const val MAX_SEARCH_QUERY_LENGTH = 256
private const val EDITOR_PAGE_TURN_COOLDOWN_MILLIS = 350L
private const val EDITOR_PAGE_TURN_WHEEL_IDLE_MILLIS = 160L
internal const val EDITOR_SEARCH_DIALOG_ALWAYS_FULL_SCREEN = true

private val EditorPageTurnThreshold = 48.dp

private enum class EditorJumpTarget {
    Page,
    Line,
    ByteOffset,
    Percentage,
}

private enum class EditorSearchScope {
    CurrentPage,
    Selection,
    WholeFile,
}

@Stable
internal class FileEditorPresentationState(
    readBoolean: (String, Boolean) -> Boolean = { _, defaultValue -> defaultValue },
    private val writeBoolean: (String, Boolean) -> Unit = { _, _ -> },
) {
    var searchExpanded by mutableStateOf(false)
        private set
    var showEncodingDialog by mutableStateOf(false)
    var showNewlineDialog by mutableStateOf(false)
    var showLineNumbers by mutableStateOf(
        readBoolean(SettingsUtils.KEY_EDITOR_SHOW_LINE_NUMBERS, true)
    )
        private set
    var automaticWrap by mutableStateOf(
        readBoolean(SettingsUtils.KEY_EDITOR_AUTOMATIC_WRAP, true)
    )
        private set
    var showInvisibleCharacters by mutableStateOf(false)

    fun toggleSearch() {
        searchExpanded = !searchExpanded
    }

    fun dismissSearch() {
        searchExpanded = false
    }

    fun toggleShowLineNumbers() {
        showLineNumbers = !showLineNumbers
        writeBoolean(SettingsUtils.KEY_EDITOR_SHOW_LINE_NUMBERS, showLineNumbers)
    }

    fun toggleAutomaticWrap() {
        automaticWrap = !automaticWrap
        writeBoolean(SettingsUtils.KEY_EDITOR_AUTOMATIC_WRAP, automaticWrap)
    }
}

internal enum class EditorSearchPresentation {
    Dialog,
    SupportingPane,
}

internal enum class EditorPageTurnDirection {
    Previous,
    Next,
}

internal enum class EditorPageTurnPhase {
    Pulling,
    Ready,
    Loading,
}

internal data class EditorPageTurnIndicatorState(
    val direction: EditorPageTurnDirection? = null,
    val progress: Float = 0f,
    val phase: EditorPageTurnPhase = EditorPageTurnPhase.Pulling,
)

internal fun pageTurnLoadingFinished(
    targetPage: Long?,
    currentPage: Long,
    isLoading: Boolean,
): Boolean = targetPage != null &&
    !isLoading &&
    currentPage == targetPage

private data class EditorPendingPageLanding(
    val pageIndex: Long,
    val atEnd: Boolean,
)

internal fun editorPageTurnDirection(
    availableScrollY: Float,
    currentPage: Long,
    pageCount: Long,
    enabled: Boolean,
): EditorPageTurnDirection? = when {
    !enabled || availableScrollY == 0f -> null
    availableScrollY > 0f && currentPage > 0L -> EditorPageTurnDirection.Previous
    availableScrollY < 0f && currentPage + 1L < pageCount -> EditorPageTurnDirection.Next
    else -> null
}

internal fun editorPageTurnWheelDirection(
    scrollY: Float,
    atStart: Boolean,
    atEnd: Boolean,
    currentPage: Long,
    pageCount: Long,
    enabled: Boolean,
): EditorPageTurnDirection? {
    val boundaryDirection = when {
        scrollY < 0f && atStart -> EditorPageTurnDirection.Previous
        scrollY > 0f && atEnd -> EditorPageTurnDirection.Next
        else -> null
    } ?: return null
    val availableDirection = editorPageTurnDirection(
        availableScrollY = when (boundaryDirection) {
            EditorPageTurnDirection.Previous -> 1f
            EditorPageTurnDirection.Next -> -1f
        },
        currentPage = currentPage,
        pageCount = pageCount,
        enabled = enabled,
    )
    return boundaryDirection.takeIf { it == availableDirection }
}

internal fun editorPageTurnIndicatorState(
    direction: EditorPageTurnDirection?,
    accumulatedDistance: Float,
    threshold: Float,
    phase: EditorPageTurnPhase? = null,
): EditorPageTurnIndicatorState {
    if (direction == null) return EditorPageTurnIndicatorState()
    val progress = if (threshold > 0f) {
        (accumulatedDistance / threshold).coerceIn(0f, 1f)
    } else {
        0f
    }
    return EditorPageTurnIndicatorState(
        direction = direction,
        progress = progress,
        phase = phase ?: if (progress >= 1f) {
            EditorPageTurnPhase.Ready
        } else {
            EditorPageTurnPhase.Pulling
        },
    )
}

internal data class EditorPageTurnGestureUpdate(
    val consumedScrollY: Float,
    val indicatorState: EditorPageTurnIndicatorState,
)

internal class EditorPageTurnGestureTracker(
    private val threshold: Float,
) {
    private var direction: EditorPageTurnDirection? = null
    private var accumulatedDistance = 0f

    val indicatorState: EditorPageTurnIndicatorState
        get() = editorPageTurnIndicatorState(
            direction = direction,
            accumulatedDistance = accumulatedDistance,
            threshold = threshold,
        )

    fun pull(
        direction: EditorPageTurnDirection,
        distance: Float,
    ): EditorPageTurnIndicatorState {
        if (this.direction != direction) {
            accumulatedDistance = 0f
            this.direction = direction
        }
        accumulatedDistance += abs(distance)
        return indicatorState
    }

    fun consumeReverse(scrollY: Float): EditorPageTurnGestureUpdate {
        val currentDirection = direction
            ?: return EditorPageTurnGestureUpdate(0f, EditorPageTurnIndicatorState())
        val reversing = when (currentDirection) {
            EditorPageTurnDirection.Previous -> scrollY < 0f
            EditorPageTurnDirection.Next -> scrollY > 0f
        }
        if (!reversing || accumulatedDistance <= 0f) {
            return EditorPageTurnGestureUpdate(0f, indicatorState)
        }

        val consumedMagnitude = min(abs(scrollY), accumulatedDistance)
        accumulatedDistance -= consumedMagnitude
        if (accumulatedDistance <= 0f) {
            reset()
        }
        return EditorPageTurnGestureUpdate(
            consumedScrollY = if (scrollY < 0f) -consumedMagnitude else consumedMagnitude,
            indicatorState = indicatorState,
        )
    }

    fun release(): EditorPageTurnDirection? {
        val releasedDirection = direction.takeIf {
            threshold > 0f && accumulatedDistance >= threshold
        }
        reset()
        return releasedDirection
    }

    fun reset(): EditorPageTurnIndicatorState {
        direction = null
        accumulatedDistance = 0f
        return EditorPageTurnIndicatorState()
    }
}

internal fun editorPageTurnIndicatorMessage(state: EditorPageTurnIndicatorState): String =
    when (state.phase) {
        EditorPageTurnPhase.Pulling -> when (state.direction) {
            EditorPageTurnDirection.Previous -> "下拉切换到上一页"
            EditorPageTurnDirection.Next -> "上拉切换到下一页"
            null -> ""
        }

        EditorPageTurnPhase.Ready -> when (state.direction) {
            EditorPageTurnDirection.Previous -> "松开切换到上一页"
            EditorPageTurnDirection.Next -> "松开切换到下一页"
            null -> ""
        }

        EditorPageTurnPhase.Loading -> when (state.direction) {
            EditorPageTurnDirection.Previous -> "正在加载上一页…"
            EditorPageTurnDirection.Next -> "正在加载下一页…"
            null -> ""
        }
    }

private class EditorPageTurnScrollHandler(
    val nestedScrollConnection: NestedScrollConnection,
    val onWheelEvent: (
        scrollY: Float,
        atStart: Boolean,
        atEnd: Boolean,
    ) -> Boolean,
    val onWheelEventFinished: () -> Unit,
)

@Composable
private fun rememberEditorPageTurnScrollHandler(
    currentPage: Long,
    pageCount: Long,
    enabled: Boolean,
    onIndicatorStateChange: (EditorPageTurnIndicatorState) -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
): EditorPageTurnScrollHandler {
    val thresholdPx = with(LocalDensity.current) { EditorPageTurnThreshold.toPx() }
    val scope = rememberCoroutineScope()
    val latestCurrentPage by rememberUpdatedState(currentPage)
    val latestPageCount by rememberUpdatedState(pageCount)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnIndicatorStateChange by rememberUpdatedState(onIndicatorStateChange)
    val latestOnPreviousPage by rememberUpdatedState(onPreviousPage)
    val latestOnNextPage by rememberUpdatedState(onNextPage)

    return remember(thresholdPx, scope) {
        val gestureTracker = EditorPageTurnGestureTracker(thresholdPx)
        var pageTurnLocked = false
        var wheelEventInProgress = false
        var wheelEventHandledAtBoundary = false
        var wheelReleaseJob: Job? = null

        fun releasePageTurn(): Boolean {
            if (pageTurnLocked || !latestEnabled) {
                gestureTracker.reset()
                return false
            }
            val direction = gestureTracker.release()
            if (direction == null) {
                latestOnIndicatorStateChange(EditorPageTurnIndicatorState())
                return false
            }
            val availableDirection = editorPageTurnDirection(
                availableScrollY = when (direction) {
                    EditorPageTurnDirection.Previous -> 1f
                    EditorPageTurnDirection.Next -> -1f
                },
                currentPage = latestCurrentPage,
                pageCount = latestPageCount,
                enabled = latestEnabled,
            )
            if (availableDirection != direction) {
                latestOnIndicatorStateChange(EditorPageTurnIndicatorState())
                return false
            }

            pageTurnLocked = true
            latestOnIndicatorStateChange(
                editorPageTurnIndicatorState(
                    direction = direction,
                    accumulatedDistance = thresholdPx,
                    threshold = thresholdPx,
                    phase = EditorPageTurnPhase.Loading,
                )
            )
            when (direction) {
                EditorPageTurnDirection.Previous -> latestOnPreviousPage()
                EditorPageTurnDirection.Next -> latestOnNextPage()
            }
            scope.launch {
                delay(EDITOR_PAGE_TURN_COOLDOWN_MILLIS)
                pageTurnLocked = false
            }
            return true
        }

        fun scheduleWheelRelease() {
            wheelReleaseJob?.cancel()
            wheelReleaseJob = scope.launch {
                delay(EDITOR_PAGE_TURN_WHEEL_IDLE_MILLIS)
                wheelReleaseJob = null
                releasePageTurn()
            }
        }

        val connection = object : NestedScrollConnection {

            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput || pageTurnLocked) return Offset.Zero
                val update = gestureTracker.consumeReverse(available.y)
                if (update.consumedScrollY != 0f) {
                    latestOnIndicatorStateChange(update.indicatorState)
                }
                return Offset(0f, update.consumedScrollY)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (pageTurnLocked) return Offset.Zero

                val direction = editorPageTurnDirection(
                    availableScrollY = available.y,
                    currentPage = latestCurrentPage,
                    pageCount = latestPageCount,
                    enabled = latestEnabled,
                )
                if (direction == null) {
                    if (!wheelEventHandledAtBoundary &&
                        gestureTracker.indicatorState.direction != null
                    ) {
                        latestOnIndicatorStateChange(gestureTracker.reset())
                    }
                    return Offset.Zero
                }
                if (wheelEventHandledAtBoundary) {
                    return Offset(0f, available.y)
                }
                latestOnIndicatorStateChange(
                    gestureTracker.pull(
                        direction = direction,
                        distance = available.y,
                    )
                )
                if (wheelEventInProgress) {
                    scheduleWheelRelease()
                }
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                wheelReleaseJob?.cancel()
                wheelReleaseJob = null
                return if (releasePageTurn()) Velocity(0f, available.y) else Velocity.Zero
            }
        }

        EditorPageTurnScrollHandler(
            nestedScrollConnection = connection,
            onWheelEvent = wheelEvent@{ scrollY, atStart, atEnd ->
                wheelEventInProgress = true
                wheelEventHandledAtBoundary = false
                if (pageTurnLocked || !latestEnabled) {
                    wheelEventInProgress = false
                    return@wheelEvent false
                }
                val hadActiveGesture = gestureTracker.indicatorState.direction != null
                val boundaryDirection = editorPageTurnWheelDirection(
                    scrollY = scrollY,
                    atStart = atStart,
                    atEnd = atEnd,
                    currentPage = latestCurrentPage,
                    pageCount = latestPageCount,
                    enabled = latestEnabled,
                )
                if (boundaryDirection != null) {
                    wheelEventHandledAtBoundary = true
                    latestOnIndicatorStateChange(
                        gestureTracker.pull(
                            direction = boundaryDirection,
                            distance = scrollY,
                        )
                    )
                }
                if (boundaryDirection != null || hadActiveGesture) {
                    scheduleWheelRelease()
                }
                wheelEventHandledAtBoundary
            },
            onWheelEventFinished = {
                wheelEventInProgress = false
                wheelEventHandledAtBoundary = false
            },
        )
    }
}

@Composable
internal fun EditorPageTurnIndicator(
    state: EditorPageTurnIndicatorState,
    modifier: Modifier = Modifier,
) {
    val message = editorPageTurnIndicatorMessage(state)
    if (state.direction == null || message.isEmpty()) return

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp,
        shadowElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                if (state.phase != EditorPageTurnPhase.Pulling) {
                    liveRegion = LiveRegionMode.Polite
                }
                contentDescription = message
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.phase == EditorPageTurnPhase.Loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                CircularProgressIndicator(
                    progress = { state.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

internal fun usesEditorSupportingPane(windowSizeClass: WindowSizeClass): Boolean = when (windowSizeClass) {
    WindowSizeClass.Expanded,
    WindowSizeClass.Large,
    WindowSizeClass.ExtraLarge -> true

    WindowSizeClass.Compact,
    WindowSizeClass.Medium -> false
}

internal fun editorSearchPresentation(windowSizeClass: WindowSizeClass): EditorSearchPresentation =
    if (usesEditorSupportingPane(windowSizeClass)) {
        EditorSearchPresentation.SupportingPane
    } else {
        EditorSearchPresentation.Dialog
    }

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
        val settings = koinInject<Settings>()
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
                        pageSize = EDITOR_PAGE_SIZE,
                        maxCachedPages = MAX_CACHED_EDITOR_PAGES,
                        lineIndexCache = ApplicationPrivateEditorLineIndexCache(),
                        searchHistoryStore = EditorSearchHistoryStore(settings),
                        backupStore = ApplicationPrivateEditorBackupStore(),
                        editorSessionKey = "${file.protocol}:${file.protocolId}:${file.path}",
                        recoveryJournalStore = ApplicationPrivateEditorRecoveryJournalStore(),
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
            file = file,
            document = currentDocument,
            settings = settings,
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
    file: FileSimpleInfo,
    document: FileEditorDocument,
    settings: Settings,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by document.state.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var localError by remember(document) { mutableStateOf<String?>(null) }
    var showDiscardDialog by remember(document) { mutableStateOf(false) }
    var showEnableEditingDialog by remember(document) { mutableStateOf(false) }
    var showFileInformationDialog by remember(document) { mutableStateOf(false) }
    var showStatisticsDialog by remember(document) { mutableStateOf(false) }
    var savePreview by remember(document) { mutableStateOf<EditorSavePreview?>(null) }
    var saveSuccessAction by remember(document) { mutableStateOf<(() -> Unit)?>(null) }
    val presentationState = remember(document, settings) {
        FileEditorPresentationState(
            readBoolean = settings::getBoolean,
            writeBoolean = settings::putBoolean,
        )
    }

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

    fun persistSave(forceOverwriteConfirmed: Boolean = false) {
        scope.launch {
            localError = null
            savePreview = null
            document.save(forceOverwriteConfirmed)
                .onSuccess {
                    snackbarHostState.showSnackbar("文件已保存")
                    saveSuccessAction?.invoke()
                    saveSuccessAction = null
                }
                .also(::reportFailure)
        }
    }

    fun requestSave(onSuccess: (() -> Unit)? = null) {
        scope.launch {
            localError = null
            saveSuccessAction = onSuccess
            val result = document.buildSavePreview()
            val preview = result.getOrNull()
            if (preview != null) {
                savePreview = preview
            } else if (!state.dirty) {
                snackbarHostState.showSnackbar("当前没有待保存修改")
            } else {
                localError = result.exceptionOrNull()?.message ?: "无法生成保存预览"
            }
        }
    }

    fun requestBack() {
        if (state.isDirty && state.canWrite) {
            showDiscardDialog = true
        } else {
            onBack()
        }
    }

    fun requestPage(pageIndex: Long) {
        scope.launch {
            localError = null
            document.goToPage(pageIndex).also(::reportFailure)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val windowSizeClass = calculateWindowSizeClass(maxWidth, maxHeight)
        val editorBusy = state.isLoading || state.isSaving

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                FileEditorTopAppBar(
                    fileName = file.name,
                    state = state,
                    presentationState = presentationState,
                    windowSizeClass = windowSizeClass,
                    onBack = ::requestBack,
                    onShowStatistics = { showStatisticsDialog = true },
                    onShowInformation = { showFileInformationDialog = true },
                    onRequestEditing = { showEnableEditingDialog = true },
                )
            },
            bottomBar = {
                if (shouldShowFileEditorBottomBar(state.canWrite, state.pageCount)) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        tonalElevation = 2.dp,
                    ) {
                        FileEditorBottomBar(
                            currentPage = state.pageIndex,
                            pageCount = state.pageCount,
                            enabled = !editorBusy,
                            showEditingActions = state.canWrite,
                            showPageNavigation = shouldShowFileEditorPageNavigation(state.pageCount),
                            canUndo = state.canUndo,
                            canRedo = state.canRedo,
                            isSaving = state.isSaving,
                            saveEnabled = state.canWrite && state.isDirty && !editorBusy,
                            onUndo = {
                                scope.launch { document.undo().also(::reportFailure) }
                            },
                            onRedo = {
                                scope.launch { document.redo().also(::reportFailure) }
                            },
                            onSave = { requestSave() },
                            onPreviousPage = { requestPage(state.pageIndex - 1L) },
                            onNextPage = { requestPage(state.pageIndex + 1L) },
                            onPageSelected = { pageIndex ->
                                scope.launch {
                                    localError = null
                                    document.goToPage(pageIndex)
                                        .onSuccess {
                                            snackbarHostState.showSnackbar("已跳转到第 ${pageIndex + 1L} 页")
                                        }
                                        .also(::reportFailure)
                                }
                            },
                            onLineSelected = { lineNumber ->
                                scope.launch {
                                    localError = null
                                    document.goToLine(lineNumber)
                                        .onSuccess {
                                            snackbarHostState.showSnackbar("已跳转到第 $lineNumber 行")
                                        }
                                        .also(::reportFailure)
                                }
                            },
                            onByteOffsetSelected = { offset ->
                                scope.launch {
                                    localError = null
                                    document.goToByteOffset(offset)
                                        .onSuccess {
                                            snackbarHostState.showSnackbar("已跳转到字节偏移 $offset")
                                        }
                                        .also(::reportFailure)
                                }
                            },
                            onPercentageSelected = { percentage ->
                                scope.launch {
                                    localError = null
                                    document.goToPercentage(percentage)
                                        .onSuccess {
                                            snackbarHostState.showSnackbar("已跳转到 $percentage%")
                                        }
                                        .also(::reportFailure)
                                }
                            },
                            currentLineNumber = state.currentLineNumber,
                            lineNumberProvisional = state.lineNumberProvisional,
                        )
                    }
                }
            },
        ) { paddingValues ->
            FileEditorContent(
                state = state,
                presentationState = presentationState,
                textSelection = document.selectedTextRange(),
                error = localError ?: state.error,
                onEncodingChange = { encoding ->
                    scope.launch {
                        localError = null
                        document.setEncoding(encoding).also(::reportFailure)
                    }
                },
                onNewlineConversionChange = { newline ->
                    localError = null
                    document.setNewlineConversion(newline).also(::reportFailure)
                },
                onTextChange = { text ->
                    localError = null
                    document.updateText(text).also(::reportFailure).isSuccess
                },
                onTextSelectionChange = { start, end ->
                    document.updateTextSelection(start, end).also(::reportFailure)
                },
                onPreviousPage = { requestPage(state.pageIndex - 1L) },
                onNextPage = { requestPage(state.pageIndex + 1L) },
                onSearch = { request ->
                    scope.launch {
                        localError = null
                        document.startSearch(request).also(::reportFailure)
                    }
                },
                onCancelSearch = {
                    scope.launch { document.cancelSearch() }
                },
                onDeleteSearchHistory = { entry ->
                    scope.launch {
                        localError = null
                        document.deleteSearchHistory(entry).also(::reportFailure)
                    }
                },
                onClearSearchHistory = {
                    scope.launch {
                        localError = null
                        document.clearSearchHistory()
                            .onSuccess { snackbarHostState.showSnackbar("已清空最近搜索") }
                            .also(::reportFailure)
                    }
                },
                onSearchResultSelected = { result ->
                    scope.launch {
                        localError = null
                        document.goToSearchResult(result).also(::reportFailure)
                    }
                },
                onReplaceCurrent = { request, result ->
                    scope.launch {
                        localError = null
                        document.replaceCurrent(request, result)
                            .onSuccess { summary ->
                                snackbarHostState.showSnackbar("已替换 ${summary.replacedCount} 项")
                            }
                            .onFailure { localError = it.message ?: "替换失败" }
                    }
                },
                onReplaceAll = { request ->
                    scope.launch {
                        localError = null
                        document.replaceAll(request)
                            .onSuccess { summary ->
                                val skipped = summary.skippedOverlappingCount.takeIf { it > 0 }
                                    ?.let { "，跳过 $it 个重叠项" }
                                    .orEmpty()
                                snackbarHostState.showSnackbar(
                                    "已替换 ${summary.replacedCount} 项$skipped"
                                )
                            }
                            .onFailure { localError = it.message ?: "全部替换失败" }
                    }
                },
                onRetry = {
                    if (state.isDirty && state.canWrite) {
                        requestSave()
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
                    .padding(paddingValues),
            )
        }
    }

    if (showDiscardDialog) {
        EditorDialog(
            title = "有未保存更改",
            onDismissRequest = { showDiscardDialog = false },
            actions = {
                EditorDialogAction(
                    text = "继续编辑",
                    onClick = { showDiscardDialog = false },
                )
                EditorDialogAction(
                    text = "放弃更改",
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    },
                )
                EditorDialogAction(
                    text = "保存并返回",
                    onClick = {
                        showDiscardDialog = false
                        requestSave(onSuccess = onBack)
                    },
                )
            },
        ) {
            Text(
                "“${file.name}”有 ${state.modifications.size} 项未保存更改。放弃后无法恢复。",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    if (showEnableEditingDialog) {
        EditorDialog(
            title = "启用编辑模式",
            onDismissRequest = { showEnableEditingDialog = false },
            actions = {
                EditorDialogAction(
                    text = "保持只读",
                    onClick = { showEnableEditingDialog = false },
                )
                EditorDialogAction(
                    text = "启用编辑",
                    onClick = {
                        showEnableEditingDialog = false
                        localError = null
                        document.unlockEditing(confirmed = true).also(::reportFailure)
                    },
                )
            },
        ) {
            if (state.isOversized) {
                EditorDialogSection(
                    title = "大文件编辑限制",
                    tone = EditorDialogSectionTone.Warning,
                ) {
                    Text(
                        "该文件至少为 1 GiB。为控制内存和写入风险，编辑能力会受到限制。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("• 支持小范围文本替换", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                Text(
                    "修改可能覆盖原始内容，保存前仍可核对变更预览。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

    if (showFileInformationDialog) {
        EditorFileInformationDialog(
            file = file,
            state = state,
            onDismiss = { showFileInformationDialog = false },
        )
    }

    if (showStatisticsDialog) {
        EditorStatisticsDialog(
            state = state,
            onStart = { request ->
                scope.launch {
                    localError = null
                    document.startStatistics(request).also(::reportFailure)
                }
            },
            onCancel = { scope.launch { document.cancelStatistics() } },
            onDismiss = { showStatisticsDialog = false },
        )
    }

    savePreview?.let { preview ->
        EditorDialog(
            title = "保存前预览",
            onDismissRequest = {
                savePreview = null
                saveSuccessAction = null
            },
            actions = {
                EditorDialogAction(
                    text = "取消",
                    onClick = {
                        savePreview = null
                        saveSuccessAction = null
                    },
                )
                EditorDialogAction(
                    text = "确认保存",
                    onClick = { persistSave() },
                    enabled = preview.hasEnoughBackupSpace,
                )
            },
        ) {
            EditorDialogSection(title = "保存结果") {
                EditorDialogPropertyRow(
                    "文件大小",
                    "${preview.originalSize.editorByteCountLabel()} → ${preview.newSize.editorByteCountLabel()}",
                )
                EditorDialogPropertyRow("大小变化", preview.sizeDelta.signedByteDeltaLabel())
                EditorDialogPropertyRow("文本编码", preview.encoding.displayName())
                EditorDialogPropertyRow(
                    "换行转换",
                    preview.newlineConversion?.displayName() ?: "保持原样",
                )
            }
            EditorDialogSection(
                title = "备份",
                tone = if (preview.hasEnoughBackupSpace) {
                    EditorDialogSectionTone.Neutral
                } else {
                    EditorDialogSectionTone.Destructive
                },
            ) {
                EditorDialogPropertyRow("备份方式", preview.backupMode.displayName())
                EditorDialogPropertyRow("预计占用", preview.estimatedBackupBytes.editorByteCountLabel())
                preview.availableBackupBytes?.let { available ->
                    EditorDialogPropertyRow("可用空间", available.editorByteCountLabel())
                }
                if (!preview.hasEnoughBackupSpace) {
                    Text(
                        "备份空间不足。请释放空间或调整备份设置后再保存。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (preview.replacementCharacterCount > 0) {
                EditorDialogSection(
                    title = "编码风险",
                    tone = EditorDialogSectionTone.Destructive,
                ) {
                    Text(
                        "有 ${preview.replacementCharacterCount} 个字符无法按当前编码保存，将被替换。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    preview.replacementCharacterSamples.forEach { sample ->
                        Text(
                            "第 ${sample.pageIndex + 1} 页 · 字符 ${sample.characterIndex} · " +
                                    sample.character.toVisibleStatisticLabel(),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            EditorDialogSection(title = "变更范围（${preview.changedRanges.size}）") {
                if (preview.changedRanges.isEmpty()) {
                    Text("没有可写入的字节变更。")
                } else {
                    preview.changedRanges.forEachIndexed { index, change ->
                        if (index > 0) HorizontalDivider()
                        Text(
                            text = change.byteRangeLabel(),
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                        )
                        Text(
                            text = "${change.originalByteCount} → ${change.replacementByteCount} 字节",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }

    state.saveConflict?.let { conflict ->
        EditorDialog(
            title = "文件已被外部修改",
            onDismissRequest = document::dismissSaveConflict,
            actions = {
                EditorDialogAction(
                    text = "保留当前编辑",
                    onClick = document::dismissSaveConflict,
                )
                EditorDialogAction(
                    text = "重新加载",
                    onClick = {
                        scope.launch {
                            document.reload(discardChangesConfirmed = true).also(::reportFailure)
                        }
                    },
                )
                EditorDialogAction(
                    text = "强制覆盖",
                    onClick = { persistSave(forceOverwriteConfirmed = true) },
                )
            },
        ) {
            EditorDialogSection(title = "版本信息") {
                EditorDialogPropertyRow(
                    "打开时版本",
                    (conflict.expected.revision ?: conflict.expected.updatedAt ?: "未知").toString(),
                    monospace = true,
                )
                EditorDialogPropertyRow(
                    "磁盘当前版本",
                    (conflict.actual.revision ?: conflict.actual.updatedAt ?: "未知").toString(),
                    monospace = true,
                )
            }
            EditorDialogSection(
                title = "覆盖风险",
                tone = EditorDialogSectionTone.Destructive,
            ) {
                Text(
                    "强制覆盖会永久替换外部程序写入的版本。保留当前编辑只关闭提示，不会写入文件。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

    if (state.recoveryAvailable) {
        EditorDialog(
            title = "发现未完成的编辑",
            onDismissRequest = {},
            actions = {
                EditorDialogAction(
                    text = "丢弃恢复记录",
                    onClick = { scope.launch { document.discardRecovery().also(::reportFailure) } },
                )
                EditorDialogAction(
                    text = if (state.recoverySourceChanged) "恢复供审阅" else "恢复编辑",
                    onClick = {
                        scope.launch {
                            document.restoreRecovery(
                                allowChangedSourceForReview = state.recoverySourceChanged,
                            ).also(::reportFailure)
                        }
                    },
                )
            },
        ) {
            if (state.recoverySourceChanged) {
                EditorDialogSection(
                    title = "源文件已经变化",
                    tone = EditorDialogSectionTone.Destructive,
                ) {
                    Text(
                        "可恢复修改供审阅或另存为，但不能直接覆盖已经变化的源文件。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                Text(
                    "上次编辑会话异常结束，可以恢复待保存修改或丢弃记录。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileEditorTopAppBar(
    fileName: String,
    state: FileEditorDocumentState,
    presentationState: FileEditorPresentationState,
    windowSizeClass: WindowSizeClass,
    onBack: () -> Unit,
    onShowStatistics: () -> Unit,
    onShowInformation: () -> Unit,
    onRequestEditing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val interactionEnabled = !state.isLoading && !state.isSaving
    val documentStatusText = when {
        state.recoveryReviewOnly -> "恢复审阅 · 禁止覆盖"
        state.canWrite && state.isDirty -> "有未保存更改"
        state.canWrite -> "已保存"
        state.sourceCanWrite -> "只读 · 可启用编辑"
        else -> "只读"
    }
    val statusText = "$documentStatusText · 文本"
    val statusColor = when {
        state.recoveryReviewOnly -> MaterialTheme.colorScheme.error
        state.canWrite && state.isDirty -> MaterialTheme.colorScheme.tertiary
        state.canWrite -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    TopAppBar(
        modifier = modifier,
        title = {
            Column {
                Text(
                    text = fileName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                )
            }
        },
        actions = {
            if (!state.canWrite && state.sourceCanWrite) {
                if (windowSizeClass == WindowSizeClass.Compact) {
                    IconButton(
                        onClick = onRequestEditing,
                        enabled = interactionEnabled,
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "启用编辑")
                    }
                } else {
                    TextButton(
                        onClick = onRequestEditing,
                        enabled = interactionEnabled,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("启用编辑")
                    }
                }
            }
            IconButton(
                onClick = presentationState::toggleSearch,
            ) {
                Icon(
                    imageVector = if (presentationState.searchExpanded) {
                        Icons.Default.Close
                    } else {
                        Icons.Default.Search
                    },
                    contentDescription = if (presentationState.searchExpanded) {
                        "关闭文件搜索"
                    } else {
                        "搜索文件"
                    },
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "更多编辑器操作")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    Text(
                        text = "显示与格式",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    DropdownMenuItem(
                        text = { Text("编码：${state.encoding.displayName()}") },
                        onClick = {
                            menuExpanded = false
                            presentationState.showEncodingDialog = true
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            val current = state.newlineKind.displayName()
                            val conversion = state.newlineConversion
                                ?.let { " → ${it.displayName()}" }
                                .orEmpty()
                            Text("换行：$current$conversion")
                        },
                        onClick = {
                            menuExpanded = false
                            presentationState.showNewlineDialog = true
                        },
                    )
                    EditorToggleMenuItem(
                        text = "显示行号",
                        checked = presentationState.showLineNumbers,
                        onClick = presentationState::toggleShowLineNumbers,
                    )
                    EditorToggleMenuItem(
                        text = "自动换行",
                        checked = presentationState.automaticWrap,
                        onClick = presentationState::toggleAutomaticWrap,
                    )
                    EditorToggleMenuItem(
                        text = "显示不可见字符",
                        checked = presentationState.showInvisibleCharacters,
                        onClick = {
                            presentationState.showInvisibleCharacters =
                                !presentationState.showInvisibleCharacters
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("文件统计") },
                        onClick = {
                            menuExpanded = false
                            onShowStatistics()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("文件信息") },
                        onClick = {
                            menuExpanded = false
                            onShowInformation()
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun EditorToggleMenuItem(
    text: String,
    checked: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(text) },
        onClick = onClick,
        trailingIcon = if (checked) {
            {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                )
            }
        } else {
            null
        },
    )
}

private fun EditorStatisticsScope.displayName(): String = when (this) {
    EditorStatisticsScope.CurrentPage -> "当前页"
    EditorStatisticsScope.Selection -> "选区"
    EditorStatisticsScope.WholeFile -> "整个文件"
}

@Composable
private fun EditorFileInformationDialog(
    file: FileSimpleInfo,
    state: FileEditorDocumentState,
    onDismiss: () -> Unit,
) {
    val information = editorFileInformation(file, state)
    EditorDialog(
        title = "文件信息",
        onDismissRequest = onDismiss,
        actions = {
            EditorDialogAction(
                text = "关闭",
                onClick = onDismiss,
            )
        },
    ) {
        EditorDialogSection(title = "文件") {
            EditorDialogPropertyRow("路径", information.protocolQualifiedPath, monospace = true)
            EditorDialogPropertyRow("大小", information.size.editorByteCountLabel())
            EditorDialogPropertyRow("创建时间", information.createdAt.timestampToSyncDate())
            EditorDialogPropertyRow("修改时间", information.updatedAt.timestampToSyncDate())
        }
        EditorDialogSection(title = "文本解析") {
            EditorDialogPropertyRow("编码", information.encoding.displayName())
            EditorDialogPropertyRow("换行符", information.newline.displayName())
        }
        EditorDialogSection(title = "当前位置") {
            EditorDialogPropertyRow(
                "字节偏移",
                information.currentOffset?.let { "$it · 0x${it.toString(16).uppercase()}" } ?: "未知",
                monospace = true,
            )
            EditorDialogPropertyRow("行号", information.currentLine?.toString() ?: "正在建立索引")
            EditorDialogPropertyRow("选区大小", information.selectionSize.editorByteCountLabel())
        }
    }
}

@Composable
private fun EditorStatisticsDialog(
    state: FileEditorDocumentState,
    onStart: (EditorStatisticsRequest) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    var keywordInput by remember { mutableStateOf("") }
    var statisticsScope by remember { mutableStateOf(EditorStatisticsScope.WholeFile) }
    val selectionStart = state.selectionStartOffset
    val selectionEnd = state.selectionEndOffsetExclusive
    val selectionAvailable = selectionStart != null && selectionEnd != null && selectionEnd > selectionStart
    val statistics = state.statistics.takeIf { state.statisticsScope == statisticsScope }
    val keywordStatistics = state.keywordStatistics.takeIf { state.statisticsScope == statisticsScope }

    LaunchedEffect(selectionAvailable) {
        if (!selectionAvailable && statisticsScope == EditorStatisticsScope.Selection) {
            statisticsScope = EditorStatisticsScope.CurrentPage
        }
    }
    EditorDialog(
        title = "文件统计",
        onDismissRequest = { if (!state.isAnalyzing) onDismiss() },
        actions = {
            EditorDialogAction(
                text = "关闭",
                onClick = onDismiss,
                enabled = !state.isAnalyzing,
            )
            if (state.isAnalyzing) {
                EditorDialogAction(
                    text = "停止统计",
                    onClick = onCancel,
                )
            } else {
                EditorDialogAction(
                    text = if (state.analysisCompleted) "重新统计" else "开始统计",
                    onClick = {
                        onStart(
                            EditorStatisticsRequest(
                                scope = statisticsScope,
                                keywordQueries = keywordInput.lineSequence().map(String::trim)
                                    .filter(String::isNotEmpty).distinct().toList(),
                            )
                        )
                    },
                    enabled = statisticsScope != EditorStatisticsScope.Selection || selectionAvailable,
                )
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "统计范围",
                style = MaterialTheme.typography.titleSmall,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    EditorStatisticsScope.entries.forEachIndexed { index, scope ->
                        SegmentedButton(
                            selected = statisticsScope == scope,
                            onClick = { statisticsScope = scope },
                            enabled = !state.isAnalyzing &&
                                (scope != EditorStatisticsScope.Selection || selectionAvailable),
                            shape = SegmentedButtonDefaults.itemShape(
                                index,
                                EditorStatisticsScope.entries.size,
                            ),
                            label = {
                                Text(
                                    when (scope) {
                                        EditorStatisticsScope.CurrentPage -> "当前页"
                                        EditorStatisticsScope.Selection -> "选区"
                                        EditorStatisticsScope.WholeFile -> "整个文件"
                                    }
                                )
                            },
                        )
                    }
                }
                if (!selectionAvailable) {
                    Text(
                        "选择文本或字节后可统计选区。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = keywordInput,
                    onValueChange = { keywordInput = it.take(MAX_SEARCH_QUERY_LENGTH) },
                    label = { Text("关键词（每行一个，可选）") },
                    enabled = !state.isAnalyzing,
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (state.isAnalyzing) {
            EditorDialogSection(title = "分析进度", tone = EditorDialogSectionTone.Accent) {
                LinearProgressIndicator(
                    progress = { state.analysisProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "统计进度 ${(state.analysisProgress * 100).toInt()}%"
                    },
                )
                Text(
                    if (statistics == null) {
                        "正在读取文件 ${(state.analysisProgress * 100).toInt()}%"
                    } else {
                        "基础统计已完成，正在统计关键词…"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        state.analysisError?.let { error ->
            EditorDialogSection(title = "统计失败", tone = EditorDialogSectionTone.Destructive) {
                Text(error, style = MaterialTheme.typography.bodyMedium)
            }
        }
        statistics?.let { result ->
            val frequent = result.characterFrequency.entries
                .sortedByDescending { it.value }
                .take(8)
                .joinToString { (char, count) -> "${char.toVisibleStatisticLabel()}: $count" }
            val byteKinds = result.byteDistribution.count { it > 0L }
            EditorDialogSection(
                title = "基础统计 · ${statisticsScope.displayName()}",
            ) {
                EditorDialogPropertyRow("行数", result.lineCount.toString())
                EditorDialogPropertyRow("空行", result.blankLineCount.toString())
                EditorDialogPropertyRow("0x00 字节", result.zeroByteCount.toString())
                EditorDialogPropertyRow("替换字符", result.replacementCharacterCount.toString())
                EditorDialogPropertyRow("高频字符", frequent.ifBlank { "无" })
                EditorDialogPropertyRow("出现的字节值", "$byteKinds / 256")
            }
        }
        keywordStatistics?.occurrences?.takeIf { it.isNotEmpty() }?.let { occurrences ->
            EditorDialogSection(title = "关键词统计") {
                occurrences.entries.forEachIndexed { index, (keyword, count) ->
                    if (index > 0) HorizontalDivider()
                    Text(
                        editorSearchQueryLabel(keyword),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "$count 次",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
    }
}

private fun Char.toVisibleStatisticLabel(): String = when (this) {
    ' ' -> "空格"
    '\t' -> "Tab"
    '\r' -> "CR"
    '\n' -> "LF"
    else -> toString()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileEditorContent(
    state: FileEditorDocumentState,
    presentationState: FileEditorPresentationState,
    textSelection: IntRange?,
    error: String?,
    onEncodingChange: (EditorTextEncoding) -> Unit,
    onNewlineConversionChange: (EditorNewlineKind?) -> Unit,
    onTextChange: (String) -> Boolean,
    onTextSelectionChange: (Int, Int) -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onSearch: (EditorSearchRequest) -> Unit,
    onCancelSearch: () -> Unit,
    onDeleteSearchHistory: (EditorSearchHistoryEntry) -> Unit,
    onClearSearchHistory: () -> Unit,
    onSearchResultSelected: (EditorSearchResult) -> Unit,
    onReplaceCurrent: (EditorReplaceRequest, EditorSearchResult) -> Unit,
    onReplaceAll: (EditorReplaceRequest) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionEnabled = !state.isLoading && !state.isSaving
    val searchExpanded = presentationState.searchExpanded
    val showEncodingDialog = presentationState.showEncodingDialog
    val showNewlineDialog = presentationState.showNewlineDialog
    val showLineNumbers = presentationState.showLineNumbers
    val automaticWrap = presentationState.automaticWrap
    val showInvisibleCharacters = presentationState.showInvisibleCharacters
    var searchQuery by remember { mutableStateOf("") }
    var replacementText by remember { mutableStateOf("") }
    var activeMatchIndex by remember { mutableIntStateOf(0) }
    var searchMode by remember { mutableStateOf(EditorSearchMode.Text) }
    var searchScope by remember { mutableStateOf(EditorSearchScope.WholeFile) }
    var searchCaseSensitive by remember { mutableStateOf(true) }
    var searchWholeWord by remember { mutableStateOf(false) }
    var searchDirection by remember { mutableStateOf(EditorSearchDirection.Forward) }
    var pendingPageLanding by remember { mutableStateOf<EditorPendingPageLanding?>(null) }
    var pageTurnIndicatorState by remember { mutableStateOf(EditorPageTurnIndicatorState()) }
    var pageTurnTargetPage by remember { mutableStateOf<Long?>(null) }
    val visibleSearchHistory = state.searchHistory
    val activeSearchResult = state.searchResults.getOrNull(activeMatchIndex)
    val activeMatch = activeSearchResult?.takeIf {
        it.startOffset >= state.pageStartOffset &&
                it.endOffsetExclusive <= state.pageEndOffsetExclusive
    }?.let { result ->
        EditorSearchMatch(
            start = (result.startOffset - state.pageStartOffset).toInt(),
            length = (result.endOffsetExclusive - result.startOffset).toInt(),
        )
    }

    LaunchedEffect(state.searchResults.size) {
        activeMatchIndex = activeMatchIndex.coerceIn(0, state.searchResults.lastIndex.coerceAtLeast(0))
    }
    val pageStartsAtEnd = pendingPageLanding?.let { pending ->
        pending.pageIndex == state.pageIndex && pending.atEnd
    } == true
    val verticalEditorScrollState = remember(state.pageIndex) {
        ScrollState(if (pageStartsAtEnd) Int.MAX_VALUE else 0)
    }
    LaunchedEffect(state.pageIndex) {
        pendingPageLanding = null
    }
    LaunchedEffect(state.pageIndex, state.isLoading, pageTurnTargetPage) {
        if (
            pageTurnLoadingFinished(
                targetPage = pageTurnTargetPage,
                currentPage = state.pageIndex,
                isLoading = state.isLoading,
            )
        ) {
            pageTurnIndicatorState = EditorPageTurnIndicatorState()
            pageTurnTargetPage = null
        }
    }
    LaunchedEffect(interactionEnabled) {
        if (!interactionEnabled && pageTurnIndicatorState.phase != EditorPageTurnPhase.Loading) {
            pageTurnIndicatorState = EditorPageTurnIndicatorState()
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val windowSizeClass = calculateWindowSizeClass(maxWidth, maxHeight)
        val searchPresentation = editorSearchPresentation(windowSizeClass)
        val showSearchAsSupportingPane =
            searchExpanded && searchPresentation == EditorSearchPresentation.SupportingPane
        val showSearchAsDialog =
            searchExpanded && searchPresentation == EditorSearchPresentation.Dialog
        val pageTurnScrollHandler = rememberEditorPageTurnScrollHandler(
            currentPage = state.pageIndex,
            pageCount = state.pageCount,
            enabled = interactionEnabled,
            onIndicatorStateChange = { pageTurnIndicatorState = it },
            onPreviousPage = {
                val targetPage = state.pageIndex - 1L
                pageTurnTargetPage = targetPage
                pendingPageLanding = EditorPendingPageLanding(
                    pageIndex = targetPage,
                    atEnd = true,
                )
                onPreviousPage()
            },
            onNextPage = {
                val targetPage = state.pageIndex + 1L
                pageTurnTargetPage = targetPage
                pendingPageLanding = EditorPendingPageLanding(
                    pageIndex = targetPage,
                    atEnd = false,
                )
                onNextPage()
            },
        )

        Column(modifier = Modifier.fillMaxSize()) {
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

            if (state.isLineIndexing) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription =
                                "正在建立行号索引，进度 ${(state.lineIndexProgress * 100).toInt()}%"
                        },
                ) {
                    LinearProgressIndicator(
                        progress = { state.lineIndexProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "正在建立行号索引 ${(state.lineIndexProgress.coerceIn(0f, 1f) * 100).toInt()}%",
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

            if (state.encodingConfidence == EditorEncodingConfidence.Low) {
                Text(
                    text = "编码识别置信度较低，请确认编码后再编辑。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clipToBounds()
                            .nestedScroll(pageTurnScrollHandler.nestedScrollConnection)
                            .editorPageTurnWheelScroll(
                                scrollState = verticalEditorScrollState,
                                handler = pageTurnScrollHandler,
                            ),
                    ) {
                        TextPageEditor(
                            text = state.text,
                            pageIndex = state.pageIndex,
                            verticalScrollState = verticalEditorScrollState,
                            readOnly = !state.canWrite || !interactionEnabled,
                            searchMatch = activeMatch,
                            showLineNumbers = showLineNumbers,
                            automaticWrap = automaticWrap,
                            showInvisibleCharacters = showInvisibleCharacters,
                            selection = textSelection,
                            onTextChange = onTextChange,
                            onSelectionChange = onTextSelectionChange,
                            modifier = Modifier.fillMaxSize(),
                        )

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

                        EditorPageTurnIndicator(
                            state = pageTurnIndicatorState,
                            modifier = Modifier
                                .align(
                                    when (pageTurnIndicatorState.direction) {
                                        EditorPageTurnDirection.Previous -> Alignment.TopCenter
                                        EditorPageTurnDirection.Next,
                                        null -> Alignment.BottomCenter
                                    }
                                )
                                .offset(
                                    y = when (pageTurnIndicatorState.direction) {
                                        EditorPageTurnDirection.Previous ->
                                            -EditorPageTurnThreshold * (1f - pageTurnIndicatorState.progress)

                                        EditorPageTurnDirection.Next ->
                                            EditorPageTurnThreshold * (1f - pageTurnIndicatorState.progress)

                                        null -> 0.dp
                                    }
                                ),
                        )
                    }

                }

                if (showSearchAsSupportingPane) {
                    VerticalDivider()
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .width(384.dp)
                            .fillMaxHeight(),
                    ) {
                        AdvancedSearchPanel(
                            query = searchQuery,
                            replacement = replacementText,
                            mode = searchMode,
                            scope = searchScope,
                            caseSensitive = searchCaseSensitive,
                            wholeWord = searchWholeWord,
                            direction = searchDirection,
                            history = visibleSearchHistory,
                            activeMatchIndex = activeMatchIndex,
                            results = state.searchResults,
                            totalCount = state.searchTotalCount,
                            detailsTruncated = state.searchDetailsTruncated,
                            isSearching = state.isSearching,
                            progress = state.searchProgress,
                            error = state.searchError,
                            canReplace = state.canWrite && interactionEnabled,
                            onQueryChange = { searchQuery = it.take(MAX_SEARCH_QUERY_LENGTH) },
                            onReplacementChange = { replacementText = it.take(MAX_SEARCH_QUERY_LENGTH) },
                            onModeChange = { searchMode = it },
                            onScopeChange = { searchScope = it },
                            onCaseSensitiveChange = { searchCaseSensitive = it },
                            onWholeWordChange = { searchWholeWord = it },
                            onDirectionChange = { searchDirection = it },
                            onHistorySelected = { entry ->
                                searchQuery = entry.queries.joinToString("\n")
                                searchMode = entry.mode
                                searchCaseSensitive = entry.caseSensitive
                                searchWholeWord = entry.wholeWord
                                searchDirection = entry.direction
                            },
                            onSearch = {
                                buildEditorSearchRequest(
                                    query = searchQuery,
                                    mode = searchMode,
                                    scope = searchScope,
                                    state = state,
                                    caseSensitive = searchCaseSensitive,
                                    wholeWord = searchWholeWord,
                                    direction = searchDirection,
                                )?.let(onSearch)
                            },
                            onCancel = onCancelSearch,
                            onDeleteHistory = onDeleteSearchHistory,
                            onClearHistory = onClearSearchHistory,
                            onPrevious = {
                                if (state.searchResults.isNotEmpty()) {
                                    activeMatchIndex =
                                        (activeMatchIndex - 1 + state.searchResults.size) % state.searchResults.size
                                    onSearchResultSelected(state.searchResults[activeMatchIndex])
                                }
                            },
                            onNext = {
                                if (state.searchResults.isNotEmpty()) {
                                    activeMatchIndex = (activeMatchIndex + 1) % state.searchResults.size
                                    onSearchResultSelected(state.searchResults[activeMatchIndex])
                                }
                            },
                            onResultSelected = { index, result ->
                                activeMatchIndex = index
                                onSearchResultSelected(result)
                            },
                            onReplaceCurrent = {
                                val result = state.searchResults.getOrNull(activeMatchIndex)
                                val searchRequest = buildEditorSearchRequest(
                                    query = searchQuery,
                                    mode = searchMode,
                                    scope = searchScope,
                                    state = state,
                                    caseSensitive = searchCaseSensitive,
                                    wholeWord = searchWholeWord,
                                    direction = searchDirection,
                                )
                                if (result != null && searchRequest != null) {
                                    onReplaceCurrent(
                                        EditorReplaceRequest(searchRequest, replacementText),
                                        result,
                                    )
                                }
                            },
                            onReplaceAll = {
                                buildEditorSearchRequest(
                                    query = searchQuery,
                                    mode = searchMode,
                                    scope = searchScope,
                                    state = state,
                                    caseSensitive = searchCaseSensitive,
                                    wholeWord = searchWholeWord,
                                    direction = searchDirection,
                                )?.let { searchRequest ->
                                    onReplaceAll(EditorReplaceRequest(searchRequest, replacementText))
                                }
                            },
                            onDismiss = presentationState::dismissSearch,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        if (showSearchAsDialog) {
            EditorDialog(
                title = "搜索和替换",
                onDismissRequest = presentationState::dismissSearch,
                contentScrollable = false,
                forceFullScreen = EDITOR_SEARCH_DIALOG_ALWAYS_FULL_SCREEN,
                fillScreenWidth = true,
                modifier = Modifier.fillMaxSize(),
                titleActions = {
                    FilledIconButton(
                        onClick = {
                            buildEditorSearchRequest(
                                query = searchQuery,
                                mode = searchMode,
                                scope = searchScope,
                                state = state,
                                caseSensitive = searchCaseSensitive,
                                wholeWord = searchWholeWord,
                                direction = searchDirection,
                            )?.let(onSearch)
                        },
                        enabled = !state.isSearching &&
                                parseEditorSearchQueries(searchQuery, searchMode).isNotEmpty(),
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "搜索")
                    }
                    IconButton(
                        onClick = {
                            if (state.isSearching) {
                                onCancelSearch()
                            } else {
                                presentationState.dismissSearch()
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = if (state.isSearching) {
                                "取消搜索"
                            } else {
                                "关闭搜索和替换"
                            },
                        )
                    }
                },
            ) {
                AdvancedSearchPanel(
                    query = searchQuery,
                    replacement = replacementText,
                    mode = searchMode,
                    scope = searchScope,
                    caseSensitive = searchCaseSensitive,
                    wholeWord = searchWholeWord,
                    direction = searchDirection,
                    history = visibleSearchHistory,
                    activeMatchIndex = activeMatchIndex,
                    results = state.searchResults,
                    totalCount = state.searchTotalCount,
                    detailsTruncated = state.searchDetailsTruncated,
                    isSearching = state.isSearching,
                    progress = state.searchProgress,
                    error = state.searchError,
                    canReplace = state.canWrite && interactionEnabled,
                    onQueryChange = { searchQuery = it.take(MAX_SEARCH_QUERY_LENGTH) },
                    onReplacementChange = { replacementText = it.take(MAX_SEARCH_QUERY_LENGTH) },
                    onModeChange = { searchMode = it },
                    onScopeChange = { searchScope = it },
                    onCaseSensitiveChange = { searchCaseSensitive = it },
                    onWholeWordChange = { searchWholeWord = it },
                    onDirectionChange = { searchDirection = it },
                    onHistorySelected = { entry ->
                        searchQuery = entry.queries.joinToString("\n")
                        searchMode = entry.mode
                        searchCaseSensitive = entry.caseSensitive
                        searchWholeWord = entry.wholeWord
                        searchDirection = entry.direction
                    },
                    onSearch = {
                        buildEditorSearchRequest(
                            query = searchQuery,
                            mode = searchMode,
                            scope = searchScope,
                            state = state,
                            caseSensitive = searchCaseSensitive,
                            wholeWord = searchWholeWord,
                            direction = searchDirection,
                        )?.let(onSearch)
                    },
                    onCancel = onCancelSearch,
                    onDeleteHistory = onDeleteSearchHistory,
                    onClearHistory = onClearSearchHistory,
                    onPrevious = {
                        if (state.searchResults.isNotEmpty()) {
                            activeMatchIndex =
                                (activeMatchIndex - 1 + state.searchResults.size) % state.searchResults.size
                            onSearchResultSelected(state.searchResults[activeMatchIndex])
                        }
                    },
                    onNext = {
                        if (state.searchResults.isNotEmpty()) {
                            activeMatchIndex = (activeMatchIndex + 1) % state.searchResults.size
                            onSearchResultSelected(state.searchResults[activeMatchIndex])
                        }
                    },
                    onResultSelected = { index, result ->
                        activeMatchIndex = index
                        onSearchResultSelected(result)
                        presentationState.dismissSearch()
                    },
                    onReplaceCurrent = {
                        val result = state.searchResults.getOrNull(activeMatchIndex)
                        val searchRequest = buildEditorSearchRequest(
                            query = searchQuery,
                            mode = searchMode,
                            scope = searchScope,
                            state = state,
                            caseSensitive = searchCaseSensitive,
                            wholeWord = searchWholeWord,
                            direction = searchDirection,
                        )
                        if (result != null && searchRequest != null) {
                            onReplaceCurrent(
                                EditorReplaceRequest(searchRequest, replacementText),
                                result,
                            )
                        }
                    },
                    onReplaceAll = {
                        buildEditorSearchRequest(
                            query = searchQuery,
                            mode = searchMode,
                            scope = searchScope,
                            state = state,
                            caseSensitive = searchCaseSensitive,
                            wholeWord = searchWholeWord,
                            direction = searchDirection,
                        )?.let { searchRequest ->
                            onReplaceAll(EditorReplaceRequest(searchRequest, replacementText))
                        }
                    },
                    onDismiss = presentationState::dismissSearch,
                    showHeader = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    if (showEncodingDialog) {
        ChoiceDialog(
            title = "选择文本编码",
            options = EditorTextEncoding.entries.map { it to it.displayName() },
            selected = state.encoding,
            onSelected = { encoding ->
                presentationState.showEncodingDialog = false
                onEncodingChange(encoding)
            },
            onDismiss = { presentationState.showEncodingDialog = false },
        )
    }
    if (showNewlineDialog) {
        ChoiceDialog(
            title = "换行符保存方式",
            options = listOf(
                null to "保持原换行符",
                EditorNewlineKind.LF to "转换为 LF",
                EditorNewlineKind.CRLF to "转换为 CRLF",
                EditorNewlineKind.CR to "转换为 CR",
            ),
            selected = state.newlineConversion,
            optionDescription = { newline ->
                when (newline) {
                    null -> "不转换，保留文件中现有的换行方式"
                    EditorNewlineKind.LF -> "Unix / macOS（\\n）"
                    EditorNewlineKind.CRLF -> "Windows（\\r\\n）"
                    EditorNewlineKind.CR -> "旧版 Mac（\\r）"
                    EditorNewlineKind.None,
                    EditorNewlineKind.Mixed -> null
                }
            },
            onSelected = { newline ->
                presentationState.showNewlineDialog = false
                onNewlineConversionChange(newline)
            },
            onDismiss = { presentationState.showNewlineDialog = false },
        )
    }
}

private fun buildEditorSearchRequest(
    query: String,
    mode: EditorSearchMode,
    scope: EditorSearchScope,
    state: FileEditorDocumentState,
    caseSensitive: Boolean,
    wholeWord: Boolean,
    direction: EditorSearchDirection,
): EditorSearchRequest? {
    val queries = parseEditorSearchQueries(query, mode)
    if (queries.isEmpty()) return null

    val selectionStart = state.selectionStartOffset
    val selectionEnd = state.selectionEndOffsetExclusive
    val range = when (scope) {
        EditorSearchScope.CurrentPage -> EditorSearchRange(
            state.pageStartOffset,
            state.pageEndOffsetExclusive,
        )

        EditorSearchScope.Selection -> if (
            selectionStart != null && selectionEnd != null && selectionEnd > selectionStart
        ) {
            EditorSearchRange(selectionStart, selectionEnd)
        } else {
            EditorSearchRange(state.pageStartOffset, state.pageEndOffsetExclusive)
        }

        EditorSearchScope.WholeFile -> EditorSearchRange(0L, state.fileSize)
    }
    return EditorSearchRequest(
        mode = mode,
        queries = if (mode == EditorSearchMode.Regex) queries.take(1) else queries,
        range = range,
        encoding = state.encoding,
        caseSensitive = caseSensitive,
        wholeWord = wholeWord,
        direction = direction,
    )
}

internal fun parseEditorSearchQueries(
    query: String,
    mode: EditorSearchMode,
): List<String> = when (mode) {
    EditorSearchMode.Text,
    EditorSearchMode.Regex -> query.takeIf(String::isNotEmpty)?.let(::listOf).orEmpty()
}

internal val editorSearchUiModes = listOf(
    EditorSearchMode.Text,
    EditorSearchMode.Regex,
)

internal fun editorSearchQueryLabel(query: String): String {
    val whitespaceOnly = query.isNotEmpty() && query.all(Char::isWhitespace)
    return buildString {
        var index = 0
        while (index < query.length) {
            val character = query[index]
            when {
                character == '\r' && query.getOrNull(index + 1) == '\n' -> {
                    append('↵')
                    index += 2
                }

                character == '\r' || character == '\n' -> {
                    append('↵')
                    index += 1
                }

                character == '\t' -> {
                    append('⇥')
                    index += 1
                }

                whitespaceOnly && character.isWhitespace() -> {
                    append('␠')
                    index += 1
                }

                else -> {
                    append(character)
                    index += 1
                }
            }
        }
    }
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    optionDescription: (T) -> String? = { null },
    onSelected: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    EditorDialog(
        title = title,
        onDismissRequest = onDismiss,
        actions = {
            EditorDialogAction(
                text = "取消",
                onClick = onDismiss,
            )
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            options.forEach { (value, label) ->
                val isSelected = value == selected
                ListItem(
                    headlineContent = {
                        Text(label, style = MaterialTheme.typography.titleMedium)
                    },
                    supportingContent = if (isSelected) optionDescription(value)?.let { description ->
                        {
                            Text(
                                description,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    } else null,
                    leadingContent = {
                        RadioButton(
                            selected = isSelected,
                            onClick = null,
                        )
                    },
                    colors = ListItemDefaults.colors(
                        containerColor = if (isSelected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.RadioButton) { onSelected(value) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdvancedSearchPanel(
    query: String,
    replacement: String,
    mode: EditorSearchMode,
    scope: EditorSearchScope,
    caseSensitive: Boolean,
    wholeWord: Boolean,
    direction: EditorSearchDirection,
    history: List<EditorSearchHistoryEntry>,
    activeMatchIndex: Int,
    results: List<EditorSearchResult>,
    totalCount: Long,
    detailsTruncated: Boolean,
    isSearching: Boolean,
    progress: Float,
    error: String?,
    canReplace: Boolean,
    onQueryChange: (String) -> Unit,
    onReplacementChange: (String) -> Unit,
    onModeChange: (EditorSearchMode) -> Unit,
    onScopeChange: (EditorSearchScope) -> Unit,
    onCaseSensitiveChange: (Boolean) -> Unit,
    onWholeWordChange: (Boolean) -> Unit,
    onDirectionChange: (EditorSearchDirection) -> Unit,
    onHistorySelected: (EditorSearchHistoryEntry) -> Unit,
    onSearch: () -> Unit,
    onCancel: () -> Unit,
    onDeleteHistory: (EditorSearchHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onResultSelected: (Int, EditorSearchResult) -> Unit,
    onReplaceCurrent: () -> Unit,
    onReplaceAll: () -> Unit,
    onDismiss: () -> Unit,
    showHeader: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val searchFocusRequester = remember { FocusRequester() }
    var showClearHistoryDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        searchFocusRequester.requestFocus()
    }

    Column(modifier = modifier) {
        if (showHeader) {
            ListItem(
                headlineContent = { Text("在文件中搜索和替换") },
                supportingContent = { Text("支持文本与正则匹配，可搜索空格和跨行内容") },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledIconButton(
                            onClick = onSearch,
                            enabled = !isSearching && parseEditorSearchQueries(query, mode).isNotEmpty(),
                        ) {
                            Icon(Icons.Default.Search, contentDescription = "搜索")
                        }
                        IconButton(
                            onClick = {
                                if (isSearching) {
                                    onCancel()
                                } else {
                                    onDismiss()
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = if (isSearching) {
                                    "取消搜索"
                                } else {
                                    "关闭搜索面板"
                                },
                            )
                        }
                    }
                },
                colors = ListItemDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            )
            HorizontalDivider()
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                editorSearchUiModes.forEachIndexed { index, value ->
                    SegmentedButton(
                        selected = mode == value,
                        onClick = { onModeChange(value) },
                        enabled = !isSearching,
                        shape = SegmentedButtonDefaults.itemShape(index, editorSearchUiModes.size),
                        label = {
                            Text(if (value == EditorSearchMode.Text) "文本" else "正则")
                        },
                    )
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                enabled = !isSearching,
                label = { Text("搜索关键字") },
                placeholder = { Text("输入关键字") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty() && !isSearching) {
                    {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "清空搜索关键字")
                        }
                    }
                } else {
                    null
                },
                supportingText = {
                    Text(
                        when {
                            query.isNotEmpty() && query.all(Char::isWhitespace) ->
                                "当前搜索：${editorSearchQueryLabel(query)}"

                            mode == EditorSearchMode.Regex -> "完整输入作为一个正则表达式，保留换行"
                            else -> "文本将按原样搜索，包括空格和换行"
                        },
                    )
                },
                minLines = 1,
                maxLines = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(searchFocusRequester),
            )
            OutlinedTextField(
                value = replacement,
                onValueChange = onReplacementChange,
                enabled = !isSearching && canReplace,
                label = { Text("替换为") },
                placeholder = { Text("留空表示删除匹配内容") },
                supportingText = {
                    Text(
                        if (mode == EditorSearchMode.Regex) {
                            "支持 \$1 与 \${name} 捕获组模板"
                        } else {
                            "替换内容按原样写入"
                        }
                    )
                },
                minLines = 1,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssistChip(
                    onClick = { onQueryChange(query + " ") },
                    enabled = !isSearching,
                    label = { Text("␠ 空格") },
                )
                AssistChip(
                    onClick = { onQueryChange(query + "\n") },
                    enabled = !isSearching,
                    label = { Text("↵ 换行") },
                )
            }
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                EditorSearchScope.entries.forEachIndexed { index, value ->
                    SegmentedButton(
                        selected = scope == value,
                        onClick = { onScopeChange(value) },
                        enabled = !isSearching,
                        shape = SegmentedButtonDefaults.itemShape(index, EditorSearchScope.entries.size),
                        label = {
                            Text(
                                when (value) {
                                    EditorSearchScope.CurrentPage -> "当前页"
                                    EditorSearchScope.Selection -> "选区"
                                    EditorSearchScope.WholeFile -> "整个文件"
                                }
                            )
                        },
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = caseSensitive,
                    onClick = { onCaseSensitiveChange(!caseSensitive) },
                    enabled = !isSearching,
                    label = { Text("区分大小写") },
                    leadingIcon = if (caseSensitive) {
                        {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        }
                    } else {
                        null
                    },
                )
                FilterChip(
                    selected = wholeWord,
                    onClick = { onWholeWordChange(!wholeWord) },
                    enabled = !isSearching,
                    label = { Text("全字匹配") },
                    leadingIcon = if (wholeWord) {
                        {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        }
                    } else {
                        null
                    },
                )
            }
            Text("搜索方向", style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val directions = listOf(
                    EditorSearchDirection.Forward,
                    EditorSearchDirection.Backward,
                )
                directions.forEachIndexed { index, value ->
                    SegmentedButton(
                        selected = direction == value,
                        onClick = { onDirectionChange(value) },
                        enabled = !isSearching,
                        shape = SegmentedButtonDefaults.itemShape(index, directions.size),
                        label = {
                            Text(if (value == EditorSearchDirection.Forward) "向前" else "向后")
                        },
                    )
                }
            }
            if (!isSearching) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onReplaceCurrent,
                        enabled = canReplace && results.isNotEmpty(),
                    ) {
                        Text("替换当前项")
                    }
                    OutlinedButton(
                        onClick = onReplaceAll,
                        enabled = canReplace && results.isNotEmpty() && !detailsTruncated,
                    ) {
                        Text("全部替换")
                    }
                }
            }
            if (history.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "最近搜索",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { showClearHistoryDialog = true },
                        enabled = !isSearching,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("清空全部")
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    history.take(5).forEach { entry ->
                        val queryLabel = entry.queries.joinToString(" + ", transform = ::editorSearchQueryLabel)
                        InputChip(
                            selected = isEditorSearchHistoryEntrySelected(
                                entry = entry,
                                query = query,
                                mode = mode,
                                caseSensitive = caseSensitive,
                                wholeWord = wholeWord,
                                direction = direction,
                            ),
                            onClick = { onHistorySelected(entry) },
                            enabled = !isSearching,
                            label = {
                                Text(
                                    text = queryLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "删除搜索记录 $queryLabel",
                                    modifier = Modifier
                                        .size(InputChipDefaults.IconSize)
                                        .clickable(
                                            enabled = !isSearching,
                                            onClickLabel = "删除搜索记录 $queryLabel",
                                            role = Role.Button,
                                        ) { onDeleteHistory(entry) },
                                )
                            },
                            modifier = Modifier.widthIn(max = 320.dp),
                        )
                    }
                }
            }
            if (isSearching) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = "搜索进度 ${(progress * 100).toInt()}%"
                        },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        error != null -> error
                        isSearching -> "正在搜索 ${(progress * 100).toInt()}% · 已找到 $totalCount 项"
                        totalCount == 0L -> "尚无搜索结果"
                        detailsTruncated -> "共 $totalCount 项，仅保留前 ${results.size} 项明细"
                        else -> "${activeMatchIndex + 1} / ${results.size} · 共 $totalCount 项"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (error != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                IconButton(onClick = onPrevious, enabled = results.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = "上一个匹配项")
                }
                IconButton(onClick = onNext, enabled = results.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = "下一个匹配项")
                }
            }
            if (results.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp),
                ) {
                    itemsIndexed(
                        items = results,
                        key = { index, result ->
                            "$index:${result.startOffset}:${result.endOffsetExclusive}:${result.keyword}"
                        },
                        contentType = { _, _ -> "search-result" },
                    ) { index, result ->
                        val selected = index == activeMatchIndex
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = "偏移 ${result.startOffset} · ${editorSearchQueryLabel(result.keyword)}",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = result.preview.ifBlank { "无预览" },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            trailingContent = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "当前匹配项",
                                    )
                                }
                            } else {
                                null
                            },
                            colors = ListItemDefaults.colors(
                                containerColor = if (selected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                },
                                headlineColor = if (selected) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                supportingColor = if (selected) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onResultSelected(index, result) },
                        )
                    }
                }
            }
        }
    }
    if (showClearHistoryDialog) {
        EditorDialog(
            title = "清空最近搜索？",
            onDismissRequest = { showClearHistoryDialog = false },
            contentScrollable = false,
            forceFullScreen = false,
            actions = {
                EditorDialogAction(
                    text = "取消",
                    onClick = { showClearHistoryDialog = false },
                )
                EditorDialogAction(
                    text = "清空全部",
                    onClick = {
                        showClearHistoryDialog = false
                        onClearHistory()
                    },
                )
            },
        ) {
            Text(
                "将删除全部 ${history.size} 条记录，且无法恢复；当前查询和结果不受影响。",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

internal fun isEditorSearchHistoryEntrySelected(
    entry: EditorSearchHistoryEntry,
    query: String,
    mode: EditorSearchMode,
    caseSensitive: Boolean,
    wholeWord: Boolean,
    direction: EditorSearchDirection,
): Boolean = query == entry.queries.joinToString("\n") &&
    mode == entry.mode &&
    caseSensitive == entry.caseSensitive &&
    wholeWord == entry.wholeWord &&
    direction == entry.direction

@Composable
private fun TextPageEditor(
    text: String,
    pageIndex: Long,
    verticalScrollState: ScrollState,
    readOnly: Boolean,
    searchMatch: EditorSearchMatch?,
    showLineNumbers: Boolean,
    automaticWrap: Boolean,
    showInvisibleCharacters: Boolean,
    selection: IntRange?,
    onTextChange: (String) -> Boolean,
    onSelectionChange: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val textStyle = MaterialTheme.typography.bodyMedium.copy(
        color = MaterialTheme.colorScheme.onSurface,
        fontFamily = FontFamily.Monospace,
    )
    var fieldValue by remember { mutableStateOf(TextFieldValue(text)) }
    var fieldFocused by remember { mutableStateOf(false) }
    var pendingSelectionCollapse by remember {
        mutableStateOf<PendingEditorSelectionCollapse?>(null)
    }
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    val horizontalScrollState = remember(pageIndex) { ScrollState(0) }
    val latestOnSelectionChange by rememberUpdatedState(onSelectionChange)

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
    LaunchedEffect(selection) {
        selection?.let { range ->
            val start = range.first.coerceIn(0, fieldValue.text.length)
            val end = range.last.coerceIn(0, fieldValue.text.length)
            if (fieldValue.selection.start != start || fieldValue.selection.end != end) {
                fieldValue = fieldValue.copy(selection = TextRange(start, end))
            }
        }
    }
    LaunchedEffect(pendingSelectionCollapse) {
        val pending = pendingSelectionCollapse ?: return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        if (pendingSelectionCollapse != pending) return@LaunchedEffect
        if (fieldFocused) {
            pendingSelectionCollapse = null
            latestOnSelectionChange(pending.collapsed.start, pending.collapsed.end)
        } else {
            fieldValue = fieldValue.copy(selection = pending.previous)
            pendingSelectionCollapse = null
            latestOnSelectionChange(pending.previous.start, pending.previous.end)
        }
    }
    val persistedSelection = selection?.let { range ->
        TextRange(
            start = range.first.coerceIn(0, fieldValue.text.length),
            end = range.last.coerceIn(0, fieldValue.text.length),
        )
    }
    val selectionBackground = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
    val visualTransformation = remember(
        showInvisibleCharacters,
        fieldFocused,
        persistedSelection,
        selectionBackground,
    ) {
        EditorTextVisualTransformation(
            showInvisibleCharacters = showInvisibleCharacters,
            persistentSelection = persistedSelection.takeUnless { fieldFocused },
            selectionBackground = selectionBackground,
        )
    }

    val lineNumberText = remember(
        fieldValue.text,
        textLayoutResult,
        showInvisibleCharacters,
    ) {
        editorLineNumberText(
            text = fieldValue.text,
            layoutResult = textLayoutResult,
            showInvisibleCharacters = showInvisibleCharacters,
        )
    }

    BoxWithConstraints(
        modifier = modifier.background(MaterialTheme.colorScheme.surface),
    ) {
        val editorViewportHeight = maxHeight
        Box(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(verticalScrollState),
                verticalAlignment = Alignment.Top,
            ) {
                if (showLineNumbers) {
                    Text(
                        text = lineNumberText,
                        style = textStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        softWrap = false,
                        modifier = Modifier
                            .heightIn(min = editorViewportHeight)
                            .padding(start = 8.dp, top = 16.dp, bottom = 16.dp)
                            .semantics { contentDescription = "当前页行号" },
                    )
                    Spacer(Modifier.width(12.dp))
                }
                val horizontalScrollModifier = if (automaticWrap) {
                    Modifier
                } else {
                    Modifier
                        .shiftWheelHorizontalScroll(horizontalScrollState)
                        .horizontalScroll(horizontalScrollState)
                }
                BasicTextField(
                    value = fieldValue,
                    onValueChange = { updated ->
                        if (shouldDeferEditorSelectionCollapse(fieldValue, updated, fieldFocused)) {
                            pendingSelectionCollapse = PendingEditorSelectionCollapse(
                                previous = fieldValue.selection,
                                collapsed = updated.selection,
                            )
                            fieldValue = updated
                            return@BasicTextField
                        }
                        pendingSelectionCollapse = null
                        val effectiveValue = preserveEditorSelectionAfterFocusLoss(
                            current = fieldValue,
                            updated = updated,
                            focused = fieldFocused,
                        )
                        if (readOnly || onTextChange(effectiveValue.text)) {
                            fieldValue = effectiveValue
                            onSelectionChange(
                                effectiveValue.selection.start,
                                effectiveValue.selection.end,
                            )
                        }
                    },
                    readOnly = readOnly,
                    textStyle = textStyle,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    visualTransformation = visualTransformation,
                    onTextLayout = { layoutResult ->
                        textLayoutResult = layoutResult
                    },
                    modifier = horizontalScrollModifier
                        .weight(1f)
                        .heightIn(min = editorViewportHeight)
                        .onFocusChanged { focusState ->
                            fieldFocused = focusState.isFocused
                            if (!focusState.isFocused) {
                                pendingSelectionCollapse?.let { pending ->
                                    fieldValue = fieldValue.copy(selection = pending.previous)
                                    pendingSelectionCollapse = null
                                    latestOnSelectionChange(
                                        pending.previous.start,
                                        pending.previous.end,
                                    )
                                }
                            }
                        }
                        .padding(top = 16.dp, end = 16.dp, bottom = 16.dp)
                        .semantics {
                            contentDescription = if (readOnly) "文本内容，只读" else "文本内容编辑器"
                        },
                )
            }

            EditorScrollIndicator(
                scrollState = verticalScrollState,
                orientation = EditorScrollOrientation.Vertical,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(8.dp)
                    .padding(top = 4.dp, end = 2.dp, bottom = 4.dp),
            )
            if (!automaticWrap) {
                EditorScrollIndicator(
                    scrollState = horizontalScrollState,
                    orientation = EditorScrollOrientation.Horizontal,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(8.dp)
                        .padding(start = 4.dp, end = 10.dp, bottom = 2.dp),
                )
            }
        }
    }
}

internal data class PendingEditorSelectionCollapse(
    val previous: TextRange,
    val collapsed: TextRange,
)

internal fun shouldDeferEditorSelectionCollapse(
    current: TextFieldValue,
    updated: TextFieldValue,
    focused: Boolean,
): Boolean = focused &&
    current.text == updated.text &&
    !current.selection.collapsed &&
    updated.selection.collapsed

internal fun preserveEditorSelectionAfterFocusLoss(
    current: TextFieldValue,
    updated: TextFieldValue,
    focused: Boolean,
): TextFieldValue {
    val collapsedByFocusLoss = !focused &&
        current.text == updated.text &&
        !current.selection.collapsed &&
        updated.selection.collapsed
    return if (collapsedByFocusLoss) {
        updated.copy(selection = current.selection)
    } else {
        updated
    }
}

private fun editorLineNumberText(
    text: String,
    layoutResult: TextLayoutResult?,
    showInvisibleCharacters: Boolean,
): String {
    val transformedLineStarts = buildList {
        add(0)
        var transformedOffset = 0
        text.forEach { character ->
            transformedOffset += if (showInvisibleCharacters && character == '\n') 2 else 1
            if (character == '\n') add(transformedOffset)
        }
    }
    if (layoutResult == null) {
        return transformedLineStarts.indices.joinToString("\n") { (it + 1).toString() }
    }

    val visualLineNumbers = IntArray(layoutResult.lineCount.coerceAtLeast(1))
    val transformedTextLength = layoutResult.layoutInput.text.length
    transformedLineStarts.forEachIndexed { logicalLineIndex, transformedOffset ->
        val visualLine = layoutResult.getLineForOffset(
            transformedOffset.coerceIn(0, transformedTextLength),
        )
        if (visualLine in visualLineNumbers.indices) {
            visualLineNumbers[visualLine] = logicalLineIndex + 1
        }
    }
    return visualLineNumbers.joinToString("\n") { lineNumber ->
        lineNumber.takeIf { it > 0 }?.toString().orEmpty()
    }
}

private enum class EditorScrollOrientation {
    Vertical,
    Horizontal,
}

private fun Modifier.editorPageTurnWheelScroll(
    scrollState: ScrollState,
    handler: EditorPageTurnScrollHandler,
): Modifier = pointerInput(scrollState, handler) {
    val scrollStep = 48.dp.toPx()
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type != PointerEventType.Scroll || event.keyboardModifiers.isShiftPressed) {
                continue
            }

            val scrollDelta = event.changes.fold(Offset.Zero) { total, change ->
                total + change.scrollDelta
            }
            if (abs(scrollDelta.y) <= abs(scrollDelta.x) || scrollDelta.y == 0f) continue

            val handled = handler.onWheelEvent(
                scrollDelta.y * scrollStep,
                !scrollState.canScrollBackward,
                !scrollState.canScrollForward,
            )
            if (handled) {
                event.changes.forEach { change -> change.consume() }
            }
            try {
                awaitPointerEvent(PointerEventPass.Final)
            } finally {
                handler.onWheelEventFinished()
            }
        }
    }
}

private fun Modifier.shiftWheelHorizontalScroll(scrollState: ScrollState): Modifier =
    pointerInput(scrollState) {
        val scrollStep = 48.dp.toPx()
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type != PointerEventType.Scroll || !event.keyboardModifiers.isShiftPressed) {
                    continue
                }

                val scrollDelta = event.changes.fold(Offset.Zero) { total, change ->
                    total + change.scrollDelta
                }
                if (abs(scrollDelta.y) <= abs(scrollDelta.x)) continue

                val consumed = scrollState.dispatchRawDelta(scrollDelta.y * scrollStep)
                if (consumed != 0f) {
                    event.changes.forEach { change -> change.consume() }
                }
            }
        }
    }

private data class EditorScrollThumbMetrics(
    val thumbLength: Float,
    val thumbOffset: Float,
    val travelLength: Float,
)

private fun editorScrollThumbMetrics(
    scrollState: ScrollState,
    viewportLength: Float,
    minimumThumbLength: Float,
): EditorScrollThumbMetrics {
    val scrollRange = scrollState.maxValue.toFloat()
    val contentLength = viewportLength + scrollRange
    val thumbLength = max(
        minimumThumbLength.coerceAtMost(viewportLength),
        viewportLength * viewportLength / contentLength,
    ).coerceAtMost(viewportLength)
    val travelLength = (viewportLength - thumbLength).coerceAtLeast(0f)
    val thumbOffset = if (scrollRange > 0f) {
        travelLength * scrollState.value.toFloat() / scrollRange
    } else {
        0f
    }
    return EditorScrollThumbMetrics(
        thumbLength = thumbLength,
        thumbOffset = thumbOffset,
        travelLength = travelLength,
    )
}

private fun ScrollState.scrollToThumbPosition(
    pointerPosition: Float,
    pointerOffsetInThumb: Float,
    metrics: EditorScrollThumbMetrics,
) {
    if (maxValue <= 0 || metrics.travelLength <= 0f) return
    val targetThumbOffset = (pointerPosition - pointerOffsetInThumb)
        .coerceIn(0f, metrics.travelLength)
    val targetValue = targetThumbOffset / metrics.travelLength * maxValue
    dispatchRawDelta(targetValue - value)
}

@Composable
private fun EditorScrollIndicator(
    scrollState: ScrollState,
    orientation: EditorScrollOrientation,
    modifier: Modifier = Modifier,
) {
    if (scrollState.maxValue <= 0) return

    val trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)
    val thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
    val interactiveModifier = modifier.pointerInput(scrollState, orientation) {
        val minimumThumbLength = 24.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val viewportLength = when (orientation) {
                EditorScrollOrientation.Vertical -> size.height.toFloat()
                EditorScrollOrientation.Horizontal -> size.width.toFloat()
            }
            if (viewportLength <= 0f || scrollState.maxValue <= 0) return@awaitEachGesture

            val metrics = editorScrollThumbMetrics(
                scrollState = scrollState,
                viewportLength = viewportLength,
                minimumThumbLength = minimumThumbLength,
            )
            val pointerPosition = when (orientation) {
                EditorScrollOrientation.Vertical -> down.position.y
                EditorScrollOrientation.Horizontal -> down.position.x
            }
            val pointerOffsetInThumb = if (
                pointerPosition in metrics.thumbOffset..(metrics.thumbOffset + metrics.thumbLength)
            ) {
                pointerPosition - metrics.thumbOffset
            } else {
                metrics.thumbLength / 2f
            }
            scrollState.scrollToThumbPosition(
                pointerPosition = pointerPosition,
                pointerOffsetInThumb = pointerOffsetInThumb,
                metrics = metrics,
            )
            down.consume()

            drag(down.id) { change ->
                val dragPosition = when (orientation) {
                    EditorScrollOrientation.Vertical -> change.position.y
                    EditorScrollOrientation.Horizontal -> change.position.x
                }
                val currentMetrics = editorScrollThumbMetrics(
                    scrollState = scrollState,
                    viewportLength = viewportLength,
                    minimumThumbLength = minimumThumbLength,
                )
                scrollState.scrollToThumbPosition(
                    pointerPosition = dragPosition,
                    pointerOffsetInThumb = pointerOffsetInThumb,
                    metrics = currentMetrics,
                )
                change.consume()
            }
        }
    }
    Canvas(modifier = interactiveModifier) {
        val viewportLength = when (orientation) {
            EditorScrollOrientation.Vertical -> size.height
            EditorScrollOrientation.Horizontal -> size.width
        }
        if (viewportLength <= 0f) return@Canvas

        val metrics = editorScrollThumbMetrics(
            scrollState = scrollState,
            viewportLength = viewportLength,
            minimumThumbLength = 24.dp.toPx(),
        )
        val thickness = 3.dp.toPx()
        val cornerRadius = CornerRadius(thickness / 2f)

        when (orientation) {
            EditorScrollOrientation.Vertical -> {
                val x = (size.width - thickness) / 2f
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(x, 0f),
                    size = Size(thickness, viewportLength),
                    cornerRadius = cornerRadius,
                )
                drawRoundRect(
                    color = thumbColor,
                    topLeft = Offset(x, metrics.thumbOffset),
                    size = Size(thickness, metrics.thumbLength),
                    cornerRadius = cornerRadius,
                )
            }

            EditorScrollOrientation.Horizontal -> {
                val y = (size.height - thickness) / 2f
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, y),
                    size = Size(viewportLength, thickness),
                    cornerRadius = cornerRadius,
                )
                drawRoundRect(
                    color = thumbColor,
                    topLeft = Offset(metrics.thumbOffset, y),
                    size = Size(metrics.thumbLength, thickness),
                    cornerRadius = cornerRadius,
                )
            }
        }
    }
}

@Composable
private fun FileEditorBottomBar(
    currentPage: Long,
    pageCount: Long,
    enabled: Boolean,
    showEditingActions: Boolean,
    showPageNavigation: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    isSaving: Boolean,
    saveEnabled: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onPageSelected: (Long) -> Unit,
    onLineSelected: (Long) -> Unit,
    onByteOffsetSelected: (Long) -> Unit,
    onPercentageSelected: (Double) -> Unit,
    currentLineNumber: Long?,
    lineNumberProvisional: Boolean,
    modifier: Modifier = Modifier,
) {
    val normalizedPageCount = pageCount.coerceAtLeast(1L)
    val displayPage = (currentPage + 1L).coerceIn(1L, normalizedPageCount)
    var showJumpDialog by remember { mutableStateOf(false) }
    var jumpTarget by remember { mutableStateOf(EditorJumpTarget.Page) }
    var jumpInput by remember(displayPage, jumpTarget) {
        mutableStateOf(if (jumpTarget == EditorJumpTarget.Page) displayPage.toString() else "")
    }

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compact = maxWidth < 600.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showEditingActions) {
                    IconButton(
                        onClick = onUndo,
                        enabled = enabled && canUndo,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Undo,
                            contentDescription = "撤销",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = onRedo,
                        enabled = enabled && canRedo,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Redo,
                            contentDescription = "重做",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    FilledTonalIconButton(
                        onClick = onSave,
                        enabled = saveEnabled,
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Save,
                                contentDescription = "保存文件",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                if (!compact || !showPageNavigation) {
                    Spacer(Modifier.weight(1f))
                }
                if (showPageNavigation) {
                    IconButton(
                        onClick = onPreviousPage,
                        enabled = enabled && currentPage > 0L,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
                            contentDescription = "上一页",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    TextButton(
                        onClick = { showJumpDialog = true },
                        enabled = enabled,
                        modifier = if (compact) Modifier.weight(1f) else Modifier,
                    ) {
                        Text(
                            text = "第 $displayPage / $normalizedPageCount 页",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = onNextPage,
                        enabled = enabled && currentPage + 1L < pageCount,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                            contentDescription = "下一页",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
        if (showPageNavigation) {
            LinearProgressIndicator(
                progress = {
                    if (normalizedPageCount <= 1L) 1f
                    else (currentPage.toFloat() / (normalizedPageCount - 1L).toFloat()).coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            )
        }
    }

    if (showJumpDialog) {
        val targetPage = jumpInput.toLongOrNull()
        val targetLine = jumpInput.toLongOrNull()
        val targetOffset = jumpInput.toLongOrNull()
        val targetPercentage = jumpInput.toDoubleOrNull()
        val inputValid = when (jumpTarget) {
            EditorJumpTarget.Page -> targetPage != null && targetPage in 1L..normalizedPageCount
            EditorJumpTarget.Line -> targetLine != null && targetLine >= 1L
            EditorJumpTarget.ByteOffset -> targetOffset != null && targetOffset >= 0L
            EditorJumpTarget.Percentage ->
                targetPercentage != null && targetPercentage.isFinite() && targetPercentage in 0.0..100.0
        }
        val performJump: () -> Unit = {
            if (inputValid) {
                when (jumpTarget) {
                    EditorJumpTarget.Page -> targetPage?.let { onPageSelected(it - 1L) }
                    EditorJumpTarget.Line -> targetLine?.let(onLineSelected)
                    EditorJumpTarget.ByteOffset -> targetOffset?.let(onByteOffsetSelected)
                    EditorJumpTarget.Percentage -> targetPercentage?.let(onPercentageSelected)
                }
                showJumpDialog = false
            }
        }
        val jumpFocusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            jumpFocusRequester.requestFocus()
        }
        EditorDialog(
            title = "快速跳转",
            onDismissRequest = { showJumpDialog = false },
            actions = {
                EditorDialogAction(
                    text = "取消",
                    onClick = { showJumpDialog = false },
                )
                EditorDialogAction(
                    text = "跳转",
                    onClick = performJump,
                    enabled = inputValid,
                )
            },
        ) {
            EditorDialogSection(
                title = "当前位置",
                tone = EditorDialogSectionTone.Accent,
            ) {
                Text(
                    buildString {
                        append("当前第 $displayPage / $normalizedPageCount 页")
                        currentLineNumber?.let { line ->
                            append(" · ")
                            if (lineNumberProvisional) append("约 ")
                            append("第 $line 行")
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            EditorDialogSection(title = "跳转目标") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EditorJumpTarget.entries.forEach { target ->
                        FilterChip(
                            selected = jumpTarget == target,
                            onClick = {
                                jumpTarget = target
                                jumpInput = if (target == EditorJumpTarget.Page) {
                                    displayPage.toString()
                                } else {
                                    ""
                                }
                            },
                            label = { Text(target.displayName()) },
                            leadingIcon = if (jumpTarget == target) {
                                {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                                    )
                                }
                            } else {
                                null
                            },
                        )
                    }
                    OutlinedTextField(
                        value = jumpInput,
                        onValueChange = { input ->
                            jumpInput = when (jumpTarget) {
                                EditorJumpTarget.Percentage -> input.filter { it.isDigit() || it == '.' }
                                else -> input.filter(Char::isDigit)
                            }.take(18)
                        },
                        label = {
                            Text(
                                when (jumpTarget) {
                                    EditorJumpTarget.Page -> "页码（1–$normalizedPageCount）"
                                    EditorJumpTarget.Line -> "行号（从 1 开始）"
                                    EditorJumpTarget.ByteOffset -> "绝对字节偏移"
                                    EditorJumpTarget.Percentage -> "文件位置（0–100%）"
                                }
                            )
                        },
                        supportingText = if (inputValid || jumpInput.isBlank()) null else {
                            { Text("请输入有效的跳转位置") }
                        },
                        isError = jumpInput.isNotBlank() && !inputValid,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (jumpTarget == EditorJumpTarget.Percentage) {
                                KeyboardType.Decimal
                            } else {
                                KeyboardType.Number
                            },
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(onGo = { performJump() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(jumpFocusRequester),
                    )
                }
            }
        }
    }
}

internal fun shouldShowFileEditorPageNavigation(pageCount: Long): Boolean = pageCount > 1L

internal fun shouldShowFileEditorBottomBar(canWrite: Boolean, pageCount: Long): Boolean =
    canWrite || shouldShowFileEditorPageNavigation(pageCount)

internal fun findTextMatches(text: String, query: String): List<EditorSearchMatch> = buildList {
    var searchFrom = 0
    while (searchFrom <= text.length - query.length) {
        val matchStart = text.indexOf(query, startIndex = searchFrom, ignoreCase = true)
        if (matchStart < 0) break
        add(EditorSearchMatch(matchStart, query.length))
        searchFrom = matchStart + query.length.coerceAtLeast(1)
    }
}

internal class EditorTextVisualTransformation(
    private val showInvisibleCharacters: Boolean,
    private val persistentSelection: TextRange?,
    private val selectionBackground: Color,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val transformed = if (showInvisibleCharacters) {
            InvisibleCharacterTransformation.filter(text)
        } else {
            VisualTransformation.None.filter(text)
        }
        val selection = persistentSelection ?: return transformed
        val originalStart = minOf(selection.start, selection.end).coerceIn(0, text.length)
        val originalEnd = maxOf(selection.start, selection.end).coerceIn(originalStart, text.length)
        if (originalStart == originalEnd) return transformed
        val transformedStart = transformed.offsetMapping.originalToTransformed(originalStart)
        val transformedEnd = transformed.offsetMapping.originalToTransformed(originalEnd)
        val highlighted = AnnotatedString.Builder(transformed.text).apply {
            addStyle(
                SpanStyle(background = selectionBackground),
                transformedStart,
                transformedEnd,
            )
        }.toAnnotatedString()
        return TransformedText(highlighted, transformed.offsetMapping)
    }
}

private object InvisibleCharacterTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val original = text.text
        val transformed = buildString(original.length + original.count { it == '\n' }) {
            original.forEach { char ->
                when (char) {
                    ' ' -> append('·')
                    '\t' -> append('→')
                    '\n' -> append("¶\n")
                    else -> append(char)
                }
            }
        }
        val originalToTransformed = IntArray(original.length + 1)
        val transformedToOriginal = IntArray(transformed.length + 1)
        var transformedOffset = 0
        original.forEachIndexed { originalOffset, char ->
            originalToTransformed[originalOffset] = transformedOffset
            transformedToOriginal[transformedOffset] = originalOffset
            if (char == '\n') {
                transformedToOriginal[transformedOffset + 1] = originalOffset
                transformedOffset += 2
            } else {
                transformedOffset += 1
            }
            transformedToOriginal[transformedOffset] = originalOffset + 1
        }
        originalToTransformed[original.length] = transformedOffset
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int =
                originalToTransformed[offset.coerceIn(0, original.length)]

            override fun transformedToOriginal(offset: Int): Int =
                transformedToOriginal[offset.coerceIn(0, transformed.length)]
        }
        return TransformedText(AnnotatedString(transformed), mapping)
    }
}

private fun EditorTextEncoding.displayName(): String = when (this) {
    EditorTextEncoding.ASCII -> "ASCII"
    EditorTextEncoding.UTF8 -> "UTF-8"
    EditorTextEncoding.UTF16_LE -> "UTF-16 LE"
    EditorTextEncoding.UTF16_BE -> "UTF-16 BE"
    EditorTextEncoding.GBK -> "GBK"
    EditorTextEncoding.ISO_8859_1 -> "ISO-8859-1"
}

private fun EditorNewlineKind.displayName(): String = when (this) {
    EditorNewlineKind.None -> "无"
    EditorNewlineKind.LF -> "LF"
    EditorNewlineKind.CRLF -> "CRLF"
    EditorNewlineKind.CR -> "CR"
    EditorNewlineKind.Mixed -> "混合"
}

private fun EditorModificationKind.displayName(): String = when (this) {
    EditorModificationKind.TextReplacement -> "文本替换"
}

private fun EditorModification.byteRangeLabel(): String =
    "0x${startOffset.toString(16).uppercase()}–0x${endOffsetExclusive.toString(16).uppercase()}（不含末端）"

private fun Long.editorByteCountLabel(): String = "${formatFileSize()}（$this 字节）"

private fun Long.signedByteDeltaLabel(): String =
    "${if (this >= 0L) "+" else ""}$this 字节"

private fun EditorBackupMode.displayName(): String = when (this) {
    EditorBackupMode.CompleteFile -> "完整文件备份"
    EditorBackupMode.ModifiedRanges -> "仅备份修改范围"
    EditorBackupMode.Disabled -> "不创建备份"
}

private fun EditorJumpTarget.displayName(): String = when (this) {
    EditorJumpTarget.Page -> "页码"
    EditorJumpTarget.Line -> "行号"
    EditorJumpTarget.ByteOffset -> "字节偏移"
    EditorJumpTarget.Percentage -> "文件百分比"
}
