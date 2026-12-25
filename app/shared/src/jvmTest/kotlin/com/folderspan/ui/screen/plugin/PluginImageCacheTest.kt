package com.folderspan.ui.screen.plugin

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import com.folderspan.plugin.MAX_PLUGIN_IMAGE_BYTES
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PluginImageCacheTest {
    private fun png(width: Int = 24, height: Int = 24): ByteArray {
        fun encoded(value: Int) = ByteArray(4) { index -> (value ushr (24 - index * 8)).toByte() }
        return byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82) +
            encoded(width) + encoded(height) + ByteArray(9)
    }

    @Test
    fun componentsAndImageIconModesShareOneDecodeButPackageCopiesStayIsolated() {
        var decodes = 0
        val cache = PluginImageCache { decodes++; ImageBitmap(1, 1) }
        val firstPackage = png()
        val first = assertNotNull(cache.load(firstPackage, icon = true))
        repeat(20) { assertSame(first, cache.load(firstPackage, icon = false)) }
        assertEquals(1, decodes)
        val otherPackage = cache.load(firstPackage.copyOf(), icon = true)
        val updatedPackage = cache.load(png(48, 48), icon = true)
        assertNotSame(first, otherPackage)
        assertNotSame(first, updatedPackage)
        assertEquals(3, decodes)
    }

    @Test
    fun failedDecodesAreCachedAndInvalidHeadersNeverReachTheDecoder() {
        var decodes = 0
        val cache = PluginImageCache { decodes++; error("corrupt encoded pixels") }
        val corruptPixels = png()
        repeat(3) { assertNull(cache.load(corruptPixels, icon = false)) }
        assertEquals(1, decodes)
        val corruptHeader = byteArrayOf(1, 2, 3)
        repeat(3) { assertNull(cache.load(corruptHeader, icon = true)) }
        for (oversized in listOf(png(4097, 1), png(4096, 4096), png(0, 1), ByteArray(MAX_PLUGIN_IMAGE_BYTES + 1))) {
            assertNull(cache.load(oversized, icon = false))
        }
        assertEquals(1, decodes)
        assertTrue(cache.size <= PLUGIN_IMAGE_CACHE_MAX_ENTRIES)
        assertTrue(cache.byteSize <= PLUGIN_IMAGE_CACHE_MAX_BYTES)
    }

    @Test
    fun imageCacheHitsCannotBypassTheSmallerIconBudget() {
        var decodes = 0
        val cache = PluginImageCache { decodes++; ImageBitmap(1, 1) }
        val image = png(2048, 1024)
        assertNull(cache.load(image, icon = true))
        assertEquals(0, decodes)
        val bitmap = assertNotNull(cache.load(image, icon = false))
        assertSame(bitmap, cache.load(image, icon = false))
        assertNull(cache.load(image, icon = true))
        assertEquals(1, decodes)
    }

    @Test
    fun entryLimitEvictsTheLeastRecentlyUsedResourceIncludingFailures() {
        var decodes = 0
        val cache = PluginImageCache { decodes++; ImageBitmap(1, 1) }
        val images = List(PLUGIN_IMAGE_CACHE_MAX_ENTRIES + 1) { png() }
        images.take(PLUGIN_IMAGE_CACHE_MAX_ENTRIES).forEach { cache.load(it, icon = true) }
        cache.load(images.first(), icon = true)
        cache.load(images.last(), icon = true)
        cache.load(images.first(), icon = true)
        assertEquals(PLUGIN_IMAGE_CACHE_MAX_ENTRIES + 1, decodes)
        cache.load(images[1], icon = true)
        assertEquals(PLUGIN_IMAGE_CACHE_MAX_ENTRIES + 2, decodes)
        assertEquals(PLUGIN_IMAGE_CACHE_MAX_ENTRIES, cache.size)
        val failed = PluginImageCache { null }
        repeat(PLUGIN_IMAGE_CACHE_MAX_ENTRIES + 10) { failed.load(byteArrayOf(it.toByte()), icon = false) }
        assertEquals(PLUGIN_IMAGE_CACHE_MAX_ENTRIES, failed.size)
        assertTrue(failed.byteSize <= PLUGIN_IMAGE_CACHE_MAX_BYTES)
    }

    @Test
    fun maximumArgbImageIsDecodedOnceAndFitsTheCache() {
        var decodes = 0
        val cache = PluginImageCache { decodes++; ImageBitmap(2048, 2048) }
        val encoded = png(2048, 2048)
        val bitmap = assertNotNull(cache.load(encoded, icon = false))
        assertEquals(ImageBitmapConfig.Argb8888, bitmap.config)
        repeat(2) { assertSame(bitmap, cache.load(encoded, icon = false)) }
        assertEquals(1, decodes)
        assertEquals(1, cache.size)
        assertEquals(encoded.size + 2048L * 2048 * 4, cache.byteSize)
        assertTrue(cache.byteSize <= PLUGIN_IMAGE_CACHE_MAX_BYTES)
    }

    @Test
    fun f16ImagesKeepTheirEightBytePixelChargeAndOversizedEntriesAreNotRetained() {
        var decodes = 0
        val bitmap = ImageBitmap(2048, 1024, ImageBitmapConfig.F16)
        assertEquals(ImageBitmapConfig.F16, bitmap.config)
        val cache = PluginImageCache { decodes++; bitmap }
        val first = png(2048, 1024)
        cache.load(first, icon = false)
        assertEquals(first.size + 2048L * 1024 * 8, cache.byteSize)
        cache.load(first.copyOf(), icon = false)
        assertEquals(1, cache.size)
        cache.load(first, icon = false)
        assertEquals(3, decodes)
        assertTrue(cache.byteSize <= PLUGIN_IMAGE_CACHE_MAX_BYTES)

        val maximum = ImageBitmap(2048, 2048, ImageBitmapConfig.F16)
        assertEquals(ImageBitmapConfig.F16, maximum.config)
        val oversized = PluginImageCache { maximum }
        val encoded = png(2048, 2048)
        repeat(3) {
            assertSame(maximum, oversized.load(encoded, icon = false))
            assertEquals(0, oversized.size)
            assertEquals(0L, oversized.byteSize)
        }
    }

    @Test
    fun bitmapByteBudgetEvictsBeforeTheEntryLimit() {
        var decodes = 0
        val cache = PluginImageCache { decodes++; ImageBitmap(2048, 2048) }
        val first = png(2048, 2048)
        val second = first.copyOf()
        cache.load(first, icon = false)
        cache.load(second, icon = false)
        assertEquals(1, cache.size)
        assertTrue(cache.byteSize <= PLUGIN_IMAGE_CACHE_MAX_BYTES)
        cache.load(first, icon = false)
        assertEquals(3, decodes)
    }
}
