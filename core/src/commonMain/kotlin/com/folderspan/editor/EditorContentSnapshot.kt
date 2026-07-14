package com.folderspan.editor

import kotlinx.coroutines.flow.Flow

internal sealed interface EditorContentSnapshotSegment {
    val length: Long

    suspend fun read(relativeStart: Long, relativeEndExclusive: Long): ByteArray

    data class Source(
        val source: FileEditorContentSource,
        val sourceOffset: Long,
        override val length: Long,
    ) : EditorContentSnapshotSegment {
        override suspend fun read(relativeStart: Long, relativeEndExclusive: Long): ByteArray =
            source.readRange(
                sourceOffset + relativeStart,
                sourceOffset + relativeEndExclusive,
            ).getOrThrow()
    }

    data class Bytes(
        val value: ByteArray,
    ) : EditorContentSnapshotSegment {
        override val length: Long = value.size.toLong()

        override suspend fun read(relativeStart: Long, relativeEndExclusive: Long): ByteArray =
            value.copyOfRange(relativeStart.toInt(), relativeEndExclusive.toInt())
    }
}

/** Immutable logical view of the document at the moment a background operation starts. */
internal class EditorContentSnapshotSource(
    segments: List<EditorContentSnapshotSegment>,
    revision: String,
) : FileEditorContentSource {
    private val segments = segments.filter { it.length > 0L }.map { segment ->
        if (segment is EditorContentSnapshotSegment.Bytes) {
            EditorContentSnapshotSegment.Bytes(segment.value.copyOf())
        } else {
            segment
        }
    }
    private val snapshot = FileEditorSourceSnapshot(
        size = this.segments.sumOf(EditorContentSnapshotSegment::length),
        revision = revision,
    )

    override val size: Long
        get() = snapshot.size
    override val canWrite: Boolean = false
    override val capabilities: FileEditorSourceCapabilities = FileEditorSourceCapabilities(
        supportsStreamedReplace = false,
        supportsSaveAs = false,
    )

    override suspend fun currentSnapshot(): Result<FileEditorSourceSnapshot> = Result.success(snapshot)

    override suspend fun readRange(
        startOffset: Long,
        endOffsetExclusive: Long,
    ): Result<ByteArray> = runCatching {
        require(startOffset >= 0L && endOffsetExclusive in startOffset..size) {
            "编辑快照读取范围无效"
        }
        val length = endOffsetExclusive - startOffset
        require(length <= Int.MAX_VALUE) { "编辑快照单次读取范围过大" }
        if (length == 0L) return@runCatching byteArrayOf()

        val output = ByteArray(length.toInt())
        var logicalStart = 0L
        var outputOffset = 0
        segments.forEach { segment ->
            val logicalEnd = logicalStart + segment.length
            val overlapStart = maxOf(startOffset, logicalStart)
            val overlapEnd = minOf(endOffsetExclusive, logicalEnd)
            if (overlapEnd > overlapStart) {
                val bytes = segment.read(
                    overlapStart - logicalStart,
                    overlapEnd - logicalStart,
                )
                check(bytes.size.toLong() == overlapEnd - overlapStart) {
                    "编辑快照分段读取长度不匹配"
                }
                bytes.copyInto(output, outputOffset)
                outputOffset += bytes.size
            }
            logicalStart = logicalEnd
        }
        check(outputOffset == output.size) { "编辑快照读取长度不匹配" }
        output
    }

    override suspend fun replaceContent(
        newSize: Long,
        content: Flow<ByteArray>,
        expectedSnapshot: FileEditorSourceSnapshot?,
        onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit,
    ): Result<Unit> = Result.failure(FileEditorUnsupportedOperationException("写入编辑快照"))
}
