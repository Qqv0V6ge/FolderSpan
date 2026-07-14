package com.folderspan.editor

enum class EditorBackupMode {
    CompleteFile,
    ModifiedRanges,
    Disabled,
}

data class EditorEncodingReplacementSample(
    val pageIndex: Long,
    val characterIndex: Int,
    val character: Char,
)

data class EditorSavePreview(
    val changedRanges: List<EditorModification>,
    val originalSize: Long,
    val newSize: Long,
    val encoding: EditorTextEncoding,
    val newlineConversion: EditorNewlineKind?,
    val backupMode: EditorBackupMode,
    val estimatedBackupBytes: Long,
    val availableBackupBytes: Long? = null,
    val replacementCharacterCount: Int,
    val replacementCharacterSamples: List<EditorEncodingReplacementSample>,
) {
    val sizeDelta: Long
        get() = newSize - originalSize
    val hasEnoughBackupSpace: Boolean
        get() = availableBackupBytes == null || availableBackupBytes >= estimatedBackupBytes
}

data class EditorSaveConflict(
    val expected: FileEditorSourceSnapshot,
    val actual: FileEditorSourceSnapshot,
)

class EditorSaveRollbackException(
    cause: Throwable,
    val rollbackFailure: Throwable?,
) : IllegalStateException(
    if (rollbackFailure == null) {
        "范围写入失败，已恢复原始字节：${cause.message ?: "未知错误"}"
    } else {
        "范围写入失败且回滚未完成：${rollbackFailure.message ?: cause.message ?: "未知错误"}"
    },
    cause,
)
