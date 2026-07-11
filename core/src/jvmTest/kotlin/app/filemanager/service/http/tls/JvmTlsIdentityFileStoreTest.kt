package app.filemanager.service.http.tls

import java.nio.file.Files
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@OptIn(ExperimentalPathApi::class)
class JvmTlsIdentityFileStoreTest {
    @Test
    fun writesAndReadsSegmentedIdentityFileWithObfuscatedName() {
        val directory = Files.createTempDirectory("fm-tls-store-test")
        try {
            val store = JvmTlsIdentityFileStore(
                directory = directory.toFile(),
                keyMaterial = "test-device-key-material",
                random = JvmDeterministicStorageRandom(
                    nextInts = mutableListOf(2, 16, 24)
                )
            )
            val payload = "pkcs12-bytes".encodeToByteArray()

            store.writeIdentityPayload(payload)

            val files = directory.toFile().listFiles().orEmpty()
            assertEquals(1, files.size)
            assertFalse(files.single().name.contains("identity", ignoreCase = true))
            assertFalse(files.single().name.contains("tls", ignoreCase = true))
            assertContentEquals(payload, store.readIdentityPayload())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun returnsNullForCorruptIdentityFile() {
        val directory = Files.createTempDirectory("fm-tls-store-corrupt-test")
        try {
            val store = JvmTlsIdentityFileStore(
                directory = directory.toFile(),
                keyMaterial = "test-device-key-material",
                random = JvmDeterministicStorageRandom(
                    nextInts = mutableListOf(0, 8, 8)
                )
            )
            store.writeIdentityPayload("payload".encodeToByteArray())
            directory.toFile().listFiles().orEmpty().single().writeBytes(byteArrayOf(1, 2, 3))

            assertNull(store.readIdentityPayload())
        } finally {
            directory.deleteRecursively()
        }
    }
}

private class JvmDeterministicStorageRandom(
    private val nextInts: MutableList<Int> = mutableListOf()
) : TlsIdentityStorageRandom {
    private var byteValue = 0

    override fun nextInt(until: Int): Int {
        val value = if (nextInts.isEmpty()) 0 else nextInts.removeAt(0)
        return value.mod(until)
    }

    override fun nextBytes(size: Int): ByteArray {
        return ByteArray(size) {
            byteValue = (byteValue + 1) and 0xFF
            byteValue.toByte()
        }
    }
}
