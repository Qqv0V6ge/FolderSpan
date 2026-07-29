package com.folderspan.service.webrtc.transfer

import com.folderspan.security.SecurityBoundaryException
import com.folderspan.service.data.CopyPathProgress

internal object RemoteCopyProgressPolicy {
    const val MAX_FRAME_BYTES: Int = 64 * 1024
    private const val MAX_PATH_BYTES: Int = 16 * 1024
    private const val MAX_MESSAGE_BYTES: Int = 16 * 1024

    fun validate(frameBytes: Int, progress: CopyPathProgress) {
        if (frameBytes !in 1..MAX_FRAME_BYTES) {
            throw SecurityBoundaryException(
                "COPY_PROGRESS_FRAME_BYTES",
                "Remote copy progress frame exceeds the configured limit",
            )
        }
        if (progress.progressCur < 0L || progress.progressMax < 0L) {
            throw SecurityBoundaryException(
                "COPY_PROGRESS_VALUE",
                "Remote copy progress values cannot be negative",
            )
        }
        if (progress.path.encodeToByteArray().size > MAX_PATH_BYTES) {
            throw SecurityBoundaryException(
                "COPY_PROGRESS_PATH_BYTES",
                "Remote copy progress path exceeds the configured limit",
            )
        }
        if (progress.message.encodeToByteArray().size > MAX_MESSAGE_BYTES) {
            throw SecurityBoundaryException(
                "COPY_PROGRESS_MESSAGE_BYTES",
                "Remote copy progress message exceeds the configured limit",
            )
        }
    }

    fun shouldEmit(previous: CopyPathProgress?, next: CopyPathProgress): Boolean {
        return next.done || previous != next
    }

    fun sanitizeOutgoing(progress: CopyPathProgress): CopyPathProgress {
        return progress.copy(
            progressCur = progress.progressCur.coerceAtLeast(0L),
            progressMax = progress.progressMax.coerceAtLeast(0L),
            path = progress.path.take(MAX_PATH_BYTES / 4),
            message = progress.message.take(MAX_MESSAGE_BYTES / 4),
        )
    }
}
