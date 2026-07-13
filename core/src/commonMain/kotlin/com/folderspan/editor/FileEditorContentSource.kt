package com.folderspan.editor

import kotlinx.coroutines.flow.Flow

/**
 * Protocol-independent, bounded access to the contents edited by [FileEditorDocument].
 *
 * [readRange] uses an end-exclusive byte range. [replaceContent] must consume [content]
 * sequentially and replace the complete backing file only when the stream succeeds.
 */
interface FileEditorContentSource {
    val size: Long
    val canWrite: Boolean

    suspend fun readRange(
        startOffset: Long,
        endOffsetExclusive: Long,
    ): Result<ByteArray>

    suspend fun replaceContent(
        newSize: Long,
        content: Flow<ByteArray>,
        onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<Unit>

    suspend fun close() = Unit
}
