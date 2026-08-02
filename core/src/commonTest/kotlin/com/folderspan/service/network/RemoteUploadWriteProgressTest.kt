package com.folderspan.service.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RemoteUploadWriteProgressTest {
    @Test
    fun positiveNativeWriteProgressIsAccepted() {
        assertEquals(17L, requirePositiveRemoteUploadWriteProgress("SFTP", 17L))
    }

    @Test
    fun zeroNativeWriteProgressFailsClosed() {
        assertFailsWith<IllegalArgumentException> {
            requirePositiveRemoteUploadWriteProgress("SMB", 0L)
        }
    }
}
