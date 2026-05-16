package app.filemanager.service.http.transfer

import app.filemanager.createSettings
import app.filemanager.utils.SettingsUtils
import io.ktor.utils.io.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class HttpEncryptedByteStreamTest {
    @Test
    fun encryptedFramesRoundTripPlainBytes() = runBlocking {
        initSettings()
        val plain = ByteArray(HTTP_ENCRYPTED_STREAM_FRAME_BYTES * 2 + 123) { index ->
            (index % 251).toByte()
        }

        val encryptedFrames = encodeEncryptedByteFrames(plain)
        val decrypted = mutableListOf<ByteArray>()

        ByteReadChannel(encryptedFrames).readEncryptedByteFrames(plain.size.toLong()) { chunk ->
            decrypted += chunk
        }

        assertEquals(
            listOf(
                HTTP_ENCRYPTED_STREAM_FRAME_BYTES,
                HTTP_ENCRYPTED_STREAM_FRAME_BYTES,
                123
            ),
            decrypted.map { chunk -> chunk.size }
        )
        assertFalse(encryptedFrames.contentEquals(plain))
        assertContentEquals(plain, decrypted.concat())
    }

    @Test
    fun encryptedFramesRejectPlainLengthMismatch() {
        runBlocking {
            initSettings()
            val plain = ByteArray(128) { index -> index.toByte() }
            val encryptedFrames = encodeEncryptedByteFrames(plain)

            assertFailsWith<IllegalArgumentException> {
                ByteReadChannel(encryptedFrames).readEncryptedByteFrames(plain.size + 1L) {}
            }
        }
    }

    private fun List<ByteArray>.concat(): ByteArray {
        val totalSize = sumOf { item -> item.size }
        val result = ByteArray(totalSize)
        var offset = 0
        forEach { item ->
            item.copyInto(result, destinationOffset = offset)
            offset += item.size
        }
        return result
    }

    private fun initSettings() {
        SettingsUtils.init(createSettings())
    }
}
