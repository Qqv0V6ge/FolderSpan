package com.folderspan.ui.screen.plugin

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import com.folderspan.image.decodeImage
import com.folderspan.plugin.MAX_PLUGIN_ICON_DIMENSION
import com.folderspan.plugin.MAX_PLUGIN_IMAGE_DIMENSION
import com.folderspan.plugin.MAX_PLUGIN_IMAGE_PIXELS
import com.folderspan.plugin.validatePluginIconBytes
import com.folderspan.plugin.validatePluginImageBytes
import com.folderspan.ui.thumbnail.ByteSizeLruCache

internal const val PLUGIN_IMAGE_CACHE_MAX_ENTRIES = 16
internal const val PLUGIN_IMAGE_CACHE_MAX_BYTES = 32L * 1024 * 1024

/** Owned by the UI composition thread, including callers in different plugin pages. */
internal class PluginImageCache(
    private val decode: (ByteArray) -> ImageBitmap? = { decodeImage(it).getOrNull() },
) {
    private data class Entry(
        val bytes: ByteArray,
        val iconAllowed: Boolean,
        val imageAllowed: Boolean,
        val bitmap: ImageBitmap? = null,
        val decoded: Boolean = false,
    )

    private val cache = ByteSizeLruCache<ByteArray, Entry>(PLUGIN_IMAGE_CACHE_MAX_BYTES) { entry ->
        // ARGB is 4 Bpp; keep F16 and other formats conservatively charged at 8 Bpp.
        maxOf(PLUGIN_IMAGE_CACHE_MAX_BYTES / PLUGIN_IMAGE_CACHE_MAX_ENTRIES,
            entry.bytes.size.toLong() + (entry.bitmap?.let { it.width.toLong() * it.height * if (it.config == ImageBitmapConfig.Argb8888) 4 else 8 } ?: 0))
    }

    internal val size: Int get() = cache.size
    internal val byteSize: Long get() = cache.byteSize

    fun load(bytes: ByteArray, icon: Boolean): ImageBitmap? {
        // ByteArray equality is identity: package-owned copies cannot collide by path or content.
        val entry = cache.get(bytes) ?: run {
            val iconAllowed = runCatching { validatePluginIconBytes(bytes) }.isSuccess
            Entry(bytes, iconAllowed, iconAllowed || runCatching { validatePluginImageBytes(bytes) }.isSuccess)
        }
        if (!(if (icon) entry.iconAllowed else entry.imageAllowed)) {
            cache.put(bytes, entry)
            return null
        }
        val resolved = if (entry.decoded) entry else entry.copy(
            decoded = true,
            bitmap = runCatching { decode(bytes)?.takeIf {
                it.width in 1..MAX_PLUGIN_IMAGE_DIMENSION && it.height in 1..MAX_PLUGIN_IMAGE_DIMENSION &&
                    it.width.toLong() * it.height <= MAX_PLUGIN_IMAGE_PIXELS
            } }.getOrNull(),
        ).also { cache.put(bytes, it) }
        return resolved.bitmap?.takeIf { !icon || it.width <= MAX_PLUGIN_ICON_DIMENSION && it.height <= MAX_PLUGIN_ICON_DIMENSION }
    }
}

private val pluginImageCache = PluginImageCache()

internal fun decodePluginImage(bytes: ByteArray?): ImageBitmap? = bytes?.let { pluginImageCache.load(it, icon = false) }
internal fun decodeCachedPluginIcon(bytes: ByteArray?): ImageBitmap? = bytes?.let { pluginImageCache.load(it, icon = true) }
