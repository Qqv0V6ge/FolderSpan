package com.folderspan.service.network

internal fun requirePositiveRemoteUploadWriteProgress(
    protocol: String,
    writtenBytes: Long,
): Long {
    require(writtenBytes > 0L) {
        "$protocol 上传写入未取得进展"
    }
    return writtenBytes
}
