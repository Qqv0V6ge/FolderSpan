@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.folderspan.service.network

import com.folderspan.security.SecurityBoundaryException
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.set
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SftpNativeFilenameDecodingTest {
    @Test
    fun maximumLengthFilenameDoesNotRequireNullTermination() = memScoped {
        val buffer = allocArray<ByteVar>(4)
        "name".encodeToByteArray().forEachIndexed { index, byte ->
            buffer[index] = byte
        }

        assertEquals(
            "name",
            decodeSftpEntryName(
                buffer = buffer,
                returnedLength = 4,
                maximumLength = 4,
            ),
        )
    }

    @Test
    fun returnedLengthOutsideTheNativeBufferLimitIsRejectedBeforeDecoding() {
        memScoped {
            val buffer = allocArray<ByteVar>(4)

            assertFailsWith<SecurityBoundaryException> {
                decodeSftpEntryName(
                    buffer = buffer,
                    returnedLength = 5,
                    maximumLength = 4,
                )
            }
        }
    }
}
