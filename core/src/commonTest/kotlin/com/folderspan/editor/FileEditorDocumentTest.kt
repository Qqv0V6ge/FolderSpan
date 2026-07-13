package com.folderspan.editor

import com.folderspan.test.runSuspendTest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileEditorDocumentTest {
    @Test
    fun readOnlyDocumentLoadsOneBoundedPageAndRejectsChanges() = runSuspendTest {
        val source = ByteArrayContentSource(
            initial = ByteArray(DEFAULT_FILE_EDITOR_PAGE_SIZE * 2) { index -> (index % 127).toByte() },
            canWrite = false,
        )
        val document = FileEditorDocument(source)

        document.initialize()
        val loaded = document.state.value
        document.updateText("不能写入")
        val save = document.save()

        assertEquals(1, source.reads.size)
        assertEquals(0L to DEFAULT_FILE_EDITOR_PAGE_SIZE.toLong(), source.reads.single())
        assertFalse(loaded.canWrite)
        assertFalse(document.state.value.isDirty)
        assertTrue(save.isFailure)
    }

    @Test
    fun pageCacheRemainsBoundedForHugeVirtualFile() = runSuspendTest {
        val source = VirtualContentSource(size = 1024L * 1024 * 1024)
        val document = FileEditorDocument(source, maxCachedPages = 3)

        document.initialize()
        document.goToPage(1)
        document.goToPage(2)
        document.goToPage(3)
        document.goToPage(0)

        assertEquals(5, source.reads.size)
        assertTrue(source.reads.all { (start, end) -> end - start <= DEFAULT_FILE_EDITOR_PAGE_SIZE })
        assertEquals(0L, document.state.value.pageIndex)
        assertEquals(32_768L, document.state.value.pageCount)
    }

    @Test
    fun textReplacementStreamsUnchangedPagesAndSupportsLengthChanges() = runSuspendTest {
        val first = "a".repeat(DEFAULT_FILE_EDITOR_PAGE_SIZE).encodeToByteArray()
        val second = "b".repeat(DEFAULT_FILE_EDITOR_PAGE_SIZE).encodeToByteArray()
        val third = "tail".encodeToByteArray()
        val source = ByteArrayContentSource(first + second + third, canWrite = true)
        val document = FileEditorDocument(source)

        document.initialize()
        document.goToPage(1)
        document.updateText("replacement")
        val save = document.save()

        assertTrue(save.isSuccess)
        assertContentEquals(first + "replacement".encodeToByteArray() + third, source.snapshot())
        assertFalse(document.state.value.isDirty)
        assertEquals(1f, document.state.value.saveProgress)
        assertTrue(source.writtenChunkSizes.all { size -> size <= DEFAULT_FILE_EDITOR_PAGE_SIZE })
    }

    @Test
    fun oversizedSinglePageTextEditIsRejectedToKeepMemoryBounded() = runSuspendTest {
        val source = ByteArrayContentSource("text".encodeToByteArray(), canWrite = true)
        val document = FileEditorDocument(source, pageSize = 4)

        assertTrue(document.initialize().isSuccess)
        val result = document.updateText("a".repeat(17))

        assertTrue(result.isFailure)
        assertEquals("text", document.state.value.text)
        assertFalse(document.state.value.dirty)
    }

    @Test
    fun utf8CharacterSplitAcrossPagesIsPreservedWhenBothPagesAreEdited() = runSuspendTest {
        val source = ByteArrayContentSource("aaa€tail".encodeToByteArray(), canWrite = true)
        val document = FileEditorDocument(source, pageSize = 4)

        assertTrue(document.initialize().isSuccess)
        assertEquals("aaa", document.state.value.text)
        assertTrue(document.updateText("bbb").isSuccess)

        assertTrue(document.goToPage(1).isSuccess)
        assertEquals("ta", document.state.value.text)
        assertTrue(document.updateText("xy").isSuccess)

        assertTrue(document.save().isSuccess)
        assertContentEquals("bbb€xyil".encodeToByteArray(), source.snapshot())
        assertFalse(document.state.value.dirty)
    }

    @Test
    fun hexReplacementMustPreserveTheCurrentPageByteLength() = runSuspendTest {
        val source = ByteArrayContentSource(byteArrayOf(0, 1, 2, 3, 4), canWrite = true)
        val document = FileEditorDocument(
            source = source,
            initialMode = FileEditorMode.Hex,
            pageSize = 4,
        )

        assertTrue(document.initialize().isSuccess)
        val invalidEdit = document.updateBytes(byteArrayOf(9, 8, 7))

        assertTrue(invalidEdit.isFailure)
        assertFalse(document.state.value.dirty)
        assertContentEquals(byteArrayOf(0, 1, 2, 3), document.state.value.bytes)

        assertTrue(document.updateBytes(byteArrayOf(9, 8, 7, 6)).isSuccess)
        assertTrue(document.state.value.dirty)
        assertTrue(document.save().isSuccess)
        assertContentEquals(byteArrayOf(9, 8, 7, 6, 4), source.snapshot())
    }

    @Test
    fun revertingPageToOriginalContentClearsDirtyWithoutWriting() = runSuspendTest {
        val source = ByteArrayContentSource("original".encodeToByteArray(), canWrite = true)
        val document = FileEditorDocument(source)

        assertTrue(document.initialize().isSuccess)
        assertTrue(document.updateText("changed").isSuccess)
        assertTrue(document.state.value.dirty)

        assertTrue(document.updateText("original").isSuccess)
        assertFalse(document.state.value.dirty)
        assertTrue(document.save().isSuccess)
        assertEquals(0, source.replaceCalls)
    }

    @Test
    fun binaryPageAutomaticallyUsesHexMode() = runSuspendTest {
        val source = ByteArrayContentSource(byteArrayOf(0, 1, 2, 3), canWrite = true)
        val document = FileEditorDocument(source)

        document.initialize()

        assertEquals(FileEditorMode.Hex, document.state.value.mode)
        assertFalse(document.state.value.supportsTextMode)
    }

    @Test
    fun binaryPageCanBeExplicitlyForcedIntoLossyTextMode() = runSuspendTest {
        val source = ByteArrayContentSource(byteArrayOf(0xC3.toByte(), 0x28), canWrite = true)
        val document = FileEditorDocument(source)

        assertTrue(document.initialize().isSuccess)
        assertEquals(FileEditorMode.Hex, document.state.value.mode)

        assertTrue(document.forceTextMode().isSuccess)
        assertEquals(FileEditorMode.Text, document.state.value.mode)
        assertTrue(document.state.value.isTextModeForced)
        assertEquals("�(", document.state.value.text)
    }

    @Test
    fun failedSaveKeepsDirtyReplacementForRetry() = runSuspendTest {
        val source = ByteArrayContentSource("before".encodeToByteArray(), canWrite = true).apply {
            replaceFailure = IllegalStateException("磁盘空间不足")
        }
        val document = FileEditorDocument(source)

        document.initialize()
        document.updateText("after")
        val save = document.save()

        assertTrue(save.isFailure)
        assertTrue(document.state.value.isDirty)
        assertEquals("磁盘空间不足", document.state.value.error)

        source.replaceFailure = null
        val retry = document.save()

        assertTrue(retry.isSuccess)
        assertFalse(document.state.value.dirty)
        assertContentEquals("after".encodeToByteArray(), source.snapshot())
    }

    @Test
    fun thrownReadFailureIsReportedWithoutLeavingLoadingStateStuck() = runSuspendTest {
        val source = ByteArrayContentSource("content".encodeToByteArray(), canWrite = true).apply {
            readFailure = IllegalStateException("读取中断")
            throwReadFailure = true
        }
        val document = FileEditorDocument(source)

        val result = document.initialize()

        assertTrue(result.isFailure)
        assertFalse(document.state.value.isLoading)
        assertEquals("读取中断", document.state.value.error)
    }

    @Test
    fun thrownSaveFailureKeepsEditsAndAllowsRetry() = runSuspendTest {
        val source = ByteArrayContentSource("before".encodeToByteArray(), canWrite = true).apply {
            replaceFailure = IllegalStateException("写入中断")
            throwReplaceFailure = true
        }
        val document = FileEditorDocument(source)

        assertTrue(document.initialize().isSuccess)
        assertTrue(document.updateText("after").isSuccess)
        val failure = document.save()

        assertTrue(failure.isFailure)
        assertFalse(document.state.value.isSaving)
        assertTrue(document.state.value.dirty)
        assertEquals("写入中断", document.state.value.error)

        source.replaceFailure = null
        assertTrue(document.save().isSuccess)
        assertContentEquals("after".encodeToByteArray(), source.snapshot())
    }

    @Test
    fun closeReleasesContentSource() = runSuspendTest {
        val source = ByteArrayContentSource(byteArrayOf(), canWrite = false)
        val document = FileEditorDocument(source)

        document.initialize()
        document.close()

        assertTrue(source.closed)
    }

    private class VirtualContentSource(
        override val size: Long,
    ) : FileEditorContentSource {
        override val canWrite: Boolean = false
        val reads = mutableListOf<Pair<Long, Long>>()

        override suspend fun readRange(startOffset: Long, endOffsetExclusive: Long): Result<ByteArray> {
            reads += startOffset to endOffsetExclusive
            return Result.success(ByteArray((endOffsetExclusive - startOffset).toInt()) { 0x41 })
        }

        override suspend fun replaceContent(
            newSize: Long,
            content: Flow<ByteArray>,
            onProgress: suspend (Long, Long) -> Unit,
        ): Result<Unit> = Result.failure(IllegalStateException("只读"))
    }

    private class ByteArrayContentSource(
        initial: ByteArray,
        override val canWrite: Boolean,
    ) : FileEditorContentSource {
        private var data = initial.copyOf()
        override val size: Long
            get() = data.size.toLong()

        val reads = mutableListOf<Pair<Long, Long>>()
        val writtenChunkSizes = mutableListOf<Int>()
        var replaceFailure: Throwable? = null
        var readFailure: Throwable? = null
        var throwReadFailure: Boolean = false
        var throwReplaceFailure: Boolean = false
        var replaceCalls: Int = 0
        var closed: Boolean = false

        override suspend fun readRange(startOffset: Long, endOffsetExclusive: Long): Result<ByteArray> {
            reads += startOffset to endOffsetExclusive
            readFailure?.let { error ->
                if (throwReadFailure) throw error
                return Result.failure(error)
            }
            return runCatching {
                data.copyOfRange(startOffset.toInt(), endOffsetExclusive.toInt())
            }
        }

        override suspend fun replaceContent(
            newSize: Long,
            content: Flow<ByteArray>,
            onProgress: suspend (Long, Long) -> Unit,
        ): Result<Unit> {
            replaceCalls += 1
            replaceFailure?.let { error ->
                if (throwReplaceFailure) throw error
                return Result.failure(error)
            }
            return runCatching {
                val output = ArrayList<Byte>()
                var completed = 0L
                content.collect { chunk ->
                    writtenChunkSizes += chunk.size
                    chunk.forEach(output::add)
                    completed += chunk.size
                    onProgress(completed, newSize)
                }
                data = ByteArray(output.size) { index -> output[index] }
                assertEquals(newSize, data.size.toLong())
                if (newSize == 0L) onProgress(0L, 0L)
            }
        }

        override suspend fun close() {
            closed = true
        }

        fun snapshot(): ByteArray = data.copyOf()
    }
}
