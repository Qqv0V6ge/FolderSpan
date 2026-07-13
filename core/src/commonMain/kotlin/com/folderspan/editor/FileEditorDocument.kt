package com.folderspan.editor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val DEFAULT_FILE_EDITOR_PAGE_SIZE: Int = 32 * 1024
const val DEFAULT_FILE_EDITOR_CACHE_PAGES: Int = 3
private const val MAX_TEXT_PAGE_SIZE_MULTIPLIER: Int = 4

enum class FileEditorMode {
    Text,
    Hex,
}

data class FileEditorDocumentState(
    val mode: FileEditorMode = FileEditorMode.Text,
    val currentPage: Long = 0L,
    val pageCount: Long = 1L,
    val pageStartOffset: Long = 0L,
    val pageEndOffsetExclusive: Long = 0L,
    val text: String = "",
    val bytes: ByteArray = byteArrayOf(),
    val canWrite: Boolean = false,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val dirty: Boolean = false,
    val progress: Float = 0f,
    val error: String? = null,
    val supportsTextMode: Boolean = true,
    val isTextModeForced: Boolean = false,
) {
    // Compatibility aliases for callers created while this API was being introduced.
    val pageIndex: Long
        get() = currentPage
    val isDirty: Boolean
        get() = dirty
    val saveProgress: Float
        get() = progress
}

private data class DecodedTextPage(
    val text: String,
    val prefix: ByteArray,
    val suffix: ByteArray,
    val isText: Boolean,
)

/**
 * Bounded, page-oriented editing session suitable for direct observation from Compose.
 *
 * Only the current page and at most [maxCachedPages] original pages are retained. Text edits may
 * change a page's byte length, while hex edits must preserve the displayed page's byte length.
 * Saving merges replacements with unchanged source pages as a bounded [kotlinx.coroutines.flow.Flow].
 */
class FileEditorDocument(
    private val source: FileEditorContentSource,
    initialMode: FileEditorMode = FileEditorMode.Text,
    private val pageSize: Int = DEFAULT_FILE_EDITOR_PAGE_SIZE,
    private val maxCachedPages: Int = DEFAULT_FILE_EDITOR_CACHE_PAGES,
) {
    init {
        require(pageSize > 0) { "pageSize 必须大于 0" }
        require(maxCachedPages > 0) { "maxCachedPages 必须大于 0" }
        require(source.size >= 0L) { "文件大小不能为负数" }
    }

    private data class PageReplacement(
        val originalByteCount: Int,
        val bytes: ByteArray,
    )

    private val operationMutex = Mutex()
    private val originalPageCache = LinkedHashMap<Long, ByteArray>()
    private val replacements = mutableMapOf<Long, PageReplacement>()
    private var currentSize: Long = source.size
    private var initialized = false
    private var forceTextModeEnabled = false
    private var currentTextPrefix = byteArrayOf()
    private var currentTextSuffix = byteArrayOf()

    private val _state = MutableStateFlow(
        FileEditorDocumentState(
            mode = initialMode,
            pageCount = pageCount(currentSize),
            canWrite = source.canWrite,
        )
    )
    val state: StateFlow<FileEditorDocumentState> = _state.asStateFlow()

    suspend fun initialize(): Result<Unit> = operationMutex.withLock {
        if (initialized) return@withLock Result.success(Unit)
        loadPageLocked(0L).onSuccess { initialized = true }
    }

    suspend fun goToPage(index: Long): Result<Unit> = operationMutex.withLock {
        val lastIndex = pageCount(currentSize) - 1L
        loadPageLocked(index.coerceIn(0L, lastIndex)).onSuccess { initialized = true }
    }

    suspend fun setMode(mode: FileEditorMode): Result<Unit> = operationMutex.withLock {
        val current = _state.value
        if (current.mode == mode) return@withLock Result.success(Unit)
        if (current.isLoading || current.isSaving) {
            return@withLock fail("文件编辑器正忙")
        }

        if (mode == FileEditorMode.Text) {
            val page = decodeTextPage(
                bytes = current.bytes,
                hasPreviousPageBytes = current.pageStartOffset > 0L,
                hasFollowingPageBytes = current.pageEndOffsetExclusive < currentSize,
            )
            if (!page.isText && !forceTextModeEnabled) {
                return@withLock fail("当前页不是有效的 UTF-8 文本，请使用十六进制模式")
            }
            currentTextPrefix = page.prefix
            currentTextSuffix = page.suffix
            _state.value = current.copy(
                mode = mode,
                text = page.text,
                error = null,
                supportsTextMode = page.isText,
                isTextModeForced = !page.isText,
            )
        } else {
            currentTextPrefix = byteArrayOf()
            currentTextSuffix = byteArrayOf()
            _state.value = current.copy(mode = mode, error = null, isTextModeForced = false)
        }
        Result.success(Unit)
    }

    suspend fun forceTextMode(): Result<Unit> = operationMutex.withLock {
        val current = _state.value
        if (current.isLoading || current.isSaving) {
            return@withLock fail("文件编辑器正忙")
        }
        if (!initialized) return@withLock fail("文件尚未初始化")

        val page = decodeTextPage(
            bytes = current.bytes,
            hasPreviousPageBytes = current.pageStartOffset > 0L,
            hasFollowingPageBytes = current.pageEndOffsetExclusive < currentSize,
        )
        forceTextModeEnabled = true
        currentTextPrefix = page.prefix
        currentTextSuffix = page.suffix
        _state.value = current.copy(
            mode = FileEditorMode.Text,
            text = page.text,
            supportsTextMode = page.isText,
            isTextModeForced = !page.isText,
            error = null,
        )
        Result.success(Unit)
    }

    fun updateText(value: String): Result<Unit> {
        val current = _state.value
        if (current.mode != FileEditorMode.Text) return fail("当前不是文本编辑模式")
        if (!current.canWrite) return fail("当前文件仅支持读取")
        if (current.isLoading || current.isSaving) return fail("文件编辑器正忙")
        if (!initialized) return fail("文件尚未初始化")

        val editedBytes = value.encodeToByteArray()
        val maxEditedPageBytes = pageSize.toLong() * MAX_TEXT_PAGE_SIZE_MULTIPLIER
        if (editedBytes.size.toLong() > maxEditedPageBytes) {
            return fail("单页文本编辑内容不能超过 $maxEditedPageBytes 字节")
        }
        val replacement = currentTextPrefix + editedBytes + currentTextSuffix
        applyCurrentReplacement(replacement)
        _state.value = _state.value.copy(
            text = value,
            bytes = replacement.copyOf(),
            error = null,
        )
        return Result.success(Unit)
    }

    fun updateBytes(value: ByteArray): Result<Unit> {
        val current = _state.value
        if (current.mode != FileEditorMode.Hex) return fail("当前不是十六进制编辑模式")
        if (!current.canWrite) return fail("当前文件仅支持读取")
        if (current.isLoading || current.isSaving) return fail("文件编辑器正忙")
        if (!initialized) return fail("文件尚未初始化")
        if (value.size != current.bytes.size) {
            return fail("十六进制编辑不能改变当前页的字节长度")
        }

        val replacement = value.copyOf()
        applyCurrentReplacement(replacement)
        _state.value = _state.value.copy(
            text = replacement.decodeToString(),
            bytes = replacement,
            error = null,
        )
        return Result.success(Unit)
    }

    suspend fun save(): Result<Unit> = operationMutex.withLock {
        val beforeSave = _state.value
        if (!beforeSave.canWrite) return@withLock fail("当前文件仅支持读取")
        if (!beforeSave.dirty) return@withLock Result.success(Unit)

        _state.value = beforeSave.copy(isSaving = true, progress = 0f, error = null)

        val replacementSnapshot = replacements.mapValues { (_, replacement) ->
            replacement.copy(bytes = replacement.bytes.copyOf())
        }
        val oldSize = currentSize
        val oldPageCount = pageCount(oldSize)
        val newSize = replacementSnapshot.values.fold(oldSize) { size, replacement ->
            size + replacement.bytes.size.toLong() - replacement.originalByteCount.toLong()
        }.coerceAtLeast(0L)

        val content = flow {
            var pageIndex = 0L
            while (pageIndex < oldPageCount) {
                val bytes = replacementSnapshot[pageIndex]?.bytes ?: run {
                    val (start, end) = pageRange(pageIndex, oldSize)
                    if (end == start) {
                        byteArrayOf()
                    } else {
                        source.readRange(start, end).getOrElse { throw it }.also { loaded ->
                            if (loaded.size.toLong() != end - start) {
                                throw IllegalStateException("读取的数据长度与请求范围不匹配")
                            }
                        }
                    }
                }
                var offset = 0
                while (offset < bytes.size) {
                    val end = minOf(offset + pageSize, bytes.size)
                    emit(bytes.copyOfRange(offset, end))
                    offset = end
                }
                pageIndex += 1L
            }
        }

        val result = withContext(Dispatchers.Default) {
            runCatching {
                source.replaceContent(
                    newSize = newSize,
                    content = content,
                    onProgress = { completedBytes, totalBytes ->
                        val denominator = totalBytes.takeIf { it > 0L } ?: newSize
                        val progress = if (denominator <= 0L) {
                            1f
                        } else {
                            (completedBytes.toDouble() / denominator.toDouble())
                                .coerceIn(0.0, 1.0)
                                .toFloat()
                        }
                        _state.value = _state.value.copy(progress = progress)
                    },
                ).getOrThrow()
            }
        }

        result.fold(
            onSuccess = {
                currentSize = newSize
                replacements.clear()
                originalPageCache.clear()
                currentTextPrefix = byteArrayOf()
                currentTextSuffix = byteArrayOf()
                val targetPage = beforeSave.currentPage.coerceAtMost(pageCount(currentSize) - 1L)
                _state.value = _state.value.copy(
                    isSaving = false,
                    dirty = false,
                    progress = 1f,
                    pageCount = pageCount(currentSize),
                    error = null,
                )
                loadPageLocked(targetPage)
                Result.success(Unit)
            },
            onFailure = { error ->
                _state.value = _state.value.copy(
                    isSaving = false,
                    error = error.message?.ifBlank { null } ?: "保存文件失败",
                )
                Result.failure(error)
            },
        )
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    suspend fun close() {
        operationMutex.withLock {
            originalPageCache.clear()
            replacements.clear()
            currentTextPrefix = byteArrayOf()
            currentTextSuffix = byteArrayOf()
            source.close()
        }
    }

    private suspend fun loadPageLocked(index: Long): Result<Unit> {
        val previous = _state.value
        val count = pageCount(currentSize)
        val normalizedIndex = index.coerceIn(0L, count - 1L)
        val (start, end) = pageRange(normalizedIndex, currentSize)
        _state.value = previous.copy(
            currentPage = normalizedIndex,
            pageCount = count,
            pageStartOffset = start,
            pageEndOffsetExclusive = end,
            isLoading = true,
            error = null,
        )

        val originalResult = cachedPage(normalizedIndex)?.let(Result.Companion::success)
            ?: if (end == start) {
                Result.success(byteArrayOf())
            } else {
                withContext(Dispatchers.Default) {
                    runCatching { source.readRange(start, end).getOrThrow() }
                }
            }

        return originalResult.fold(
            onSuccess = { loaded ->
                if (loaded.size.toLong() != end - start) {
                    val error = IllegalStateException("读取的数据长度与请求范围不匹配")
                    _state.value = _state.value.copy(isLoading = false, error = error.message)
                    return@fold Result.failure(error)
                }
                val original = loaded.copyOf()
                cachePage(normalizedIndex, original)
                val bytes = replacements[normalizedIndex]?.bytes?.copyOf() ?: original.copyOf()
                val textPage = decodeTextPage(
                    bytes = bytes,
                    hasPreviousPageBytes = start > 0L,
                    hasFollowingPageBytes = end < currentSize,
                )
                val mode = if (
                    previous.mode == FileEditorMode.Text &&
                    !textPage.isText &&
                    !forceTextModeEnabled
                ) {
                    FileEditorMode.Hex
                } else {
                    previous.mode
                }
                if (mode == FileEditorMode.Text) {
                    currentTextPrefix = textPage.prefix
                    currentTextSuffix = textPage.suffix
                } else {
                    currentTextPrefix = byteArrayOf()
                    currentTextSuffix = byteArrayOf()
                }
                _state.value = _state.value.copy(
                    mode = mode,
                    text = if (mode == FileEditorMode.Text) textPage.text else bytes.decodeToString(),
                    bytes = bytes,
                    pageStartOffset = start,
                    pageEndOffsetExclusive = end,
                    isLoading = false,
                    dirty = replacements.isNotEmpty(),
                    error = null,
                    supportsTextMode = textPage.isText,
                    isTextModeForced = mode == FileEditorMode.Text && !textPage.isText,
                )
                Result.success(Unit)
            },
            onFailure = { error ->
                _state.value = _state.value.copy(
                    text = "",
                    bytes = byteArrayOf(),
                    isLoading = false,
                    error = error.message?.ifBlank { null } ?: "读取文件失败",
                )
                Result.failure(error)
            },
        )
    }

    private fun applyCurrentReplacement(bytes: ByteArray) {
        val current = _state.value
        val original = originalPageCache[current.currentPage]
            ?: error("当前页的原始内容不在缓存中")
        if (bytes.contentEquals(original)) {
            replacements.remove(current.currentPage)
        } else {
            replacements[current.currentPage] = PageReplacement(
                originalByteCount = original.size,
                bytes = bytes.copyOf(),
            )
        }
        _state.value = current.copy(dirty = replacements.isNotEmpty())
    }

    private fun cachedPage(index: Long): ByteArray? {
        val bytes = originalPageCache.remove(index) ?: return null
        originalPageCache[index] = bytes
        return bytes.copyOf()
    }

    private fun cachePage(index: Long, bytes: ByteArray) {
        originalPageCache.remove(index)
        originalPageCache[index] = bytes.copyOf()
        while (originalPageCache.size > maxCachedPages) {
            originalPageCache.remove(originalPageCache.keys.first())
        }
    }

    private fun pageCount(size: Long): Long {
        if (size <= 0L) return 1L
        return ((size - 1L) / pageSize.toLong()) + 1L
    }

    private fun pageRange(index: Long, size: Long): Pair<Long, Long> {
        if (size <= 0L) return 0L to 0L
        val start = index * pageSize.toLong()
        val end = minOf(start + pageSize.toLong(), size)
        return start to end
    }

    private fun fail(message: String): Result<Unit> {
        val error = IllegalStateException(message)
        _state.value = _state.value.copy(error = message)
        return Result.failure(error)
    }
}

private fun decodeTextPage(
    bytes: ByteArray,
    hasPreviousPageBytes: Boolean,
    hasFollowingPageBytes: Boolean,
): DecodedTextPage {
    if (bytes.isEmpty()) {
        return DecodedTextPage("", byteArrayOf(), byteArrayOf(), true)
    }

    var prefixLength = 0
    if (hasPreviousPageBytes) {
        while (prefixLength < minOf(3, bytes.size) && bytes[prefixLength].isUtf8Continuation()) {
            prefixLength += 1
        }
    }
    val suffixLength = if (hasFollowingPageBytes) {
        incompleteUtf8SuffixLength(bytes, prefixLength)
    } else {
        0
    }
    val textEnd = bytes.size - suffixLength
    if (textEnd < prefixLength) {
        return DecodedTextPage("", byteArrayOf(), byteArrayOf(), false)
    }

    val visibleBytes = bytes.copyOfRange(prefixLength, textEnd)
    val hasBinaryControl = visibleBytes.any { byte ->
        val value = byte.toInt() and 0xFF
        value == 0 || (value < 0x20 && value != 0x09 && value != 0x0A && value != 0x0D)
    }
    val decoded = runCatching {
        visibleBytes.decodeToString(throwOnInvalidSequence = true)
    }.getOrNull()
    val validPrefix = prefixLength == 0 || hasPreviousPageBytes
    val validSuffix = suffixLength == 0 || hasFollowingPageBytes
    val isText = decoded != null && !hasBinaryControl && validPrefix && validSuffix
    return DecodedTextPage(
        text = decoded ?: visibleBytes.decodeToString(),
        prefix = bytes.copyOfRange(0, prefixLength),
        suffix = bytes.copyOfRange(textEnd, bytes.size),
        isText = isText,
    )
}

private fun incompleteUtf8SuffixLength(bytes: ByteArray, lowerBound: Int): Int {
    val firstCandidate = maxOf(lowerBound, bytes.size - 4)
    for (index in firstCandidate until bytes.size) {
        val sequenceLength = bytes[index].utf8SequenceLength()
        if (sequenceLength <= 1 || index + sequenceLength <= bytes.size) continue
        val trailingBytes = bytes.size - index - 1
        if ((1..trailingBytes).all { offset -> bytes[index + offset].isUtf8Continuation() }) {
            return bytes.size - index
        }
    }
    return 0
}

private fun Byte.isUtf8Continuation(): Boolean = (toInt() and 0xC0) == 0x80

private fun Byte.utf8SequenceLength(): Int = when (toInt() and 0xFF) {
    in 0x00..0x7F -> 1
    in 0xC2..0xDF -> 2
    in 0xE0..0xEF -> 3
    in 0xF0..0xF4 -> 4
    else -> 0
}

internal fun isLikelyUtf8Text(bytes: ByteArray): Boolean =
    decodeTextPage(
        bytes = bytes,
        hasPreviousPageBytes = false,
        hasFollowingPageBytes = true,
    ).isText
