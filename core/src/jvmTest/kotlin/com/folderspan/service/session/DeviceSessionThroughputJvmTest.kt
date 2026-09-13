package com.folderspan.service.session

import com.folderspan.service.http.archive.FolderSpanArchiveStreamCapabilities
import com.folderspan.service.operation.HttpTransferStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Uses the real file download path with DeviceSessionThroughputAndroidTest on the phone.
 * Export SESSION_BENCHMARK_HOST and SESSION_BENCHMARK_FINGERPRINT, then run
 * ./gradlew --no-daemon :core:jvmTest --rerun --tests '*DeviceSessionThroughputJvmTest'.
 */
class DeviceSessionThroughputJvmTest {
    @Test
    fun downloadGeneratedFileOverWifi() = runBlocking(Dispatchers.Default) {
        val host = System.getenv("SESSION_BENCHMARK_HOST").orEmpty()
        assumeTrue(host.isNotBlank())
        val fingerprint = checkNotNull(System.getenv("SESSION_BENCHMARK_FINGERPRINT"))
        val port = System.getenv("SESSION_BENCHMARK_PORT")?.toInt() ?: 15241
        val file = Files.createTempFile(Path.of("build"), "folderspan-transfer-benchmark-", ".bin")
        val blocks = 2048
        val total = blocks * 256L * 1024L
        val block = ByteArray(256 * 1024) { it.toByte() }
        val expected = CRC32().apply { repeat(blocks) { update(block) } }.value
        try {
            repeat(2) { repetition ->
                for (window in listOf(256 * 1024, 0)) {
                    coroutineScope {
                        val socket = createPinnedDeviceSessionSocket(host, port, fingerprint)
                        socket.soTimeout = 30_000
                        DataOutputStream(socket.outputStream).apply {
                            writeInt(2)
                            writeInt(window)
                            writeInt(blocks)
                            flush()
                        }
                        val plan = DeviceSessionWindowPlan.fromMemory()
                        val peer = DeviceSessionPeer(
                            DeviceSessionTransport(JvmDeviceSessionByteChannel(socket), plan, isClient = true),
                            plan,
                        )
                        val job = peer.start(this)
                        val client = DeviceSessionClients(
                            peer, HttpTransferStatus.default(), FolderSpanArchiveStreamCapabilities.unsupported(),
                        )
                        var written = 0L
                        val started = System.nanoTime()
                        try {
                            withTimeout(90_000) {
                                assertTrue(client.downloadRangeToFile(
                                    "generated.bin", 0, total, file.toString(), total,
                                ) { _, bytes -> written += bytes }.getOrThrow())
                            }
                            val seconds = (System.nanoTime() - started) / 1e9
                            assertEquals(total, written)
                            assertEquals(total, Files.size(file))
                            val crc = CRC32()
                            Files.newInputStream(file).use { input ->
                                while (true) {
                                    val read = input.read(block)
                                    if (read < 0) break
                                    crc.update(block, 0, read)
                                }
                            }
                            assertEquals(expected, crc.value)
                            println("SESSION_FILE_BENCHMARK repetition=$repetition window=$window bytes=$written seconds=$seconds MBps=${written / seconds / 1e6} crc32=${crc.value}")
                        } finally {
                            peer.close()
                            job.cancelAndJoin()
                        }
                    }
                }
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
