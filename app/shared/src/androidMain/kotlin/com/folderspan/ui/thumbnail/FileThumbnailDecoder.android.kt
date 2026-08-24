package com.folderspan.ui.thumbnail

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.folderspan.androidContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

internal actual suspend fun decodeFileThumbnail(
    source: FileThumbnailDecodeSource,
    targetSizePx: Int,
): ImageBitmap = withContext(Dispatchers.IO) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    source.decode(bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取图片尺寸" }

    val options = BitmapFactory.Options().apply {
        inSampleSize = thumbnailPowerOfTwoSampleSize(bounds.outWidth, bounds.outHeight, targetSizePx)
        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
    }
    val bitmap = source.decode(options) ?: throw IllegalArgumentException("无法解码图片")
    bitmap.asImageBitmap()
}

private fun FileThumbnailDecodeSource.decode(options: BitmapFactory.Options) = when {
    bytes != null -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    localPath != null && localPath.startsWith("content://") ->
        openContentInputStream(localPath).use { input -> BitmapFactory.decodeStream(input, null, options) }
    localPath != null -> BitmapFactory.decodeFile(localPath, options)
    else -> null
}

private fun openContentInputStream(path: String): InputStream =
    androidContext().contentResolver.openInputStream(Uri.parse(path))
        ?: throw IllegalArgumentException("无法打开图片")
