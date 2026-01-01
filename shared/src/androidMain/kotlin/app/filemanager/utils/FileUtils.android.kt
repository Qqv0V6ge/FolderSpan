package app.filemanager.utils

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import app.filemanager.androidContext
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.shizuku.ShizukuManager
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.*

actual object FileUtils {

    actual fun getFileInfo(path: String): Result<FileInfo> = withShizukuFallback(
        primary = { localGetFileInfo(path) },
        fallback = { client -> client.getFileInfo(path) }
    )

    actual fun getFile(path: String): Result<FileSimpleInfo> = withShizukuFallback(
        primary = { localGetFile(path) },
        fallback = { client -> client.getFile(path) }
    )

    actual fun getFile(path: String, fileName: String): Result<FileSimpleInfo> = withShizukuFallback(
        primary = { localGetFile(path, fileName) },
        fallback = { client -> client.getFile(path, fileName) }
    )

    actual fun openFile(file: String) {
        val context = androidContext()
        val target = File(file)
        val mimeType = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(target.extension.lowercase(Locale.ROOT))
            ?: "application/octet-stream"

        val uri = FileProvider.getUriForFile(context, "app.filemanager.provider", target)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val chooser = Intent.createChooser(intent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        runCatching {
            context.startActivity(chooser)
        }.onFailure { error ->
            Toast.makeText(context, "无法打开文件: ${target.name}", Toast.LENGTH_SHORT).show()
            LogKit.e("openFile: 无法打开文件 -> $file", error)
        }
    }

    actual fun deleteFile(path: String): Result<Boolean> = withShizukuFallback(
        primary = { localDeleteFile(path) },
        fallback = { client -> client.delete(path) }
    )

    actual fun totalSpace(path: String): Long {
        return localTotalSpace(path) ?: ShizukuManager.withClient { client ->
            client.totalSpace(path)
        }.getOrElse { 0L }
    }

    actual fun freeSpace(path: String): Long {
        return localFreeSpace(path) ?: ShizukuManager.withClient { client ->
            client.freeSpace(path)
        }.getOrElse { 0L }
    }

    actual fun createFolder(path: String): Result<Boolean> = withShizukuFallback(
        primary = { localCreateFolder(path) },
        fallback = { client -> client.createDirectory(path) }
    )

    actual fun rename(path: String, oldName: String, newName: String): Result<Boolean> = withShizukuFallback(
        primary = { localRename(path, oldName, newName) },
        fallback = { client -> client.rename(path, oldName, newName) }
    )

    actual fun readFile(path: String): Result<ByteArray> = withShizukuFallback(
        primary = { localReadFile(path) },
        fallback = { client -> remoteReadFile(client, path) }
    )

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> = withShizukuFallback(
        primary = { localReadFileRange(path, start, end) },
        fallback = { client -> remoteReadFileRange(client, path, start, end) }
    )

    actual fun readFileChunks(
        path: String,
        chunkSize: Long
    ): Flow<Result<Pair<Long, ByteArray>>> = readFileChunksWithFallback(path, chunkSize)

    actual fun writeBytes(
        path: String,
        fileSize: Long,
        data: ByteArray,
        offset: Long
    ): Result<Boolean> = withShizukuFallback(
        primary = { localWriteBytes(path, fileSize, data, offset) },
        fallback = { client -> remoteWriteBytes(client, path, fileSize, data, offset) }
    )

    actual fun createFile(path: String): Result<Boolean> = withShizukuFallback(
        primary = { localCreateFile(path) },
        fallback = { client -> client.createFile(path) }
    )

    actual fun readFileLines(path: String): List<String> {
        return runCatching { File(path).readLines() }.getOrElse { original ->
            if (!original.isPermissionError()) throw original
            ShizukuManager.withClient { client ->
                client.openFile(path, ParcelFileDescriptor.MODE_READ_ONLY).mapCatching { pfd ->
                    pfd.use {
                        ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader ->
                            reader.readLines()
                        }
                    }
                }
            }.getOrElse { throw original }
        }
    }

    actual fun appendToFile(path: String, content: String) {
        val file = File(path)
        try {
            file.appendText(content)
        } catch (t: Throwable) {
            if (!t.isPermissionError()) throw t
            ShizukuManager.withClient { client ->
                client.openFile(
                    path,
                    ParcelFileDescriptor.MODE_APPEND or ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE
                ).mapCatching { pfd ->
                    pfd.use {
                        ParcelFileDescriptor.AutoCloseOutputStream(it).use { stream ->
                            stream.write(content.toByteArray())
                        }
                        true
                    }
                }
            }.getOrElse { throw t }
        }
    }
}
