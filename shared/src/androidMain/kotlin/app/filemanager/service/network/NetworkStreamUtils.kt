package app.filemanager.service.network

import app.filemanager.data.main.network.*
import java.io.InputStream
import java.io.OutputStream

private const val NETWORK_STREAM_BUFFER_SIZE = 64 * 1024

internal fun copyStreamWithProgress(
    input: InputStream,
    output: OutputStream,
    totalBytes: Long,
    onProgress: (Long, Long) -> Unit
) {
    val buffer = ByteArray(NETWORK_STREAM_BUFFER_SIZE)
    var doneBytes = 0L
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        output.write(buffer, 0, read)
        doneBytes += read
        onProgress(doneBytes, totalBytes)
    }
    if (doneBytes > 0L) {
        onProgress(doneBytes, totalBytes)
    }
}
