@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.folderspan.ui.screen.plugin

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import platform.Foundation.NSData
import platform.Foundation.create
import platform.Foundation.isEqualToData
import kotlin.coroutines.resume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginSystemShareTest {
    @Test
    fun fileProviderOffersOnlyAnInMemorySnapshot() = runBlocking {
        val bytes = byteArrayOf(0, -1, 127)
        val expected = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        assertNull(PluginSystemShare.fileProvider("../图.png", bytes))
        val provider = assertNotNull(PluginSystemShare.fileProvider("图.png", bytes))
        bytes.fill(0)
        assertEquals("图.png", provider.suggestedName)
        assertEquals("public.png", provider.registeredTypeIdentifiers.single())
        val actual = withTimeout(5_000) {
            suspendCancellableCoroutine<NSData?> { continuation ->
                val load = provider.loadDataRepresentationForTypeIdentifier("public.png") { data, error ->
                    if (continuation.isActive) continuation.resume(data.takeIf { error == null })
                }
                continuation.invokeOnCancellation { load.cancel() }
            }
        }
        assertTrue(assertNotNull(actual).isEqualToData(expected))
    }
}
