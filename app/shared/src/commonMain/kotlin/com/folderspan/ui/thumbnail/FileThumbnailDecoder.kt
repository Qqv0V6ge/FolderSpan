package com.folderspan.ui.thumbnail

import androidx.compose.ui.graphics.ImageBitmap

internal data class FileThumbnailDecodeSource(
    val localPath: String? = null,
    val bytes: ByteArray? = null,
) {
    init {
        require((localPath != null) xor (bytes != null)) {
            "缩略图解码源必须且只能包含路径或字节"
        }
    }
}

internal expect suspend fun decodeFileThumbnail(
    source: FileThumbnailDecodeSource,
    targetSizePx: Int,
): ImageBitmap
