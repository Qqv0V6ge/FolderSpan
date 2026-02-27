package app.filemanager.utils

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.exception.AuthorityException
import app.filemanager.extensions.toFileSimpleInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.awt.Desktop
import java.io.BufferedInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.attribute.PosixFilePermission.*

actual object FileUtils {
    actual fun getFileInfo(path: String): Result<FileInfo> {
        val file = File(path)
        if (!file.exists()) return Result.failure(Exception("找不到文件"))

        val simple = file.toFileSimpleInfo().getOrElse { item ->  return Result.failure(item) }

        var permissions = 0
        var user = ""
        var userGroup = ""
        try {
            val p = java.nio.file.Paths.get(file.absolutePath)
            val attrs = java.nio.file.Files.readAttributes(p, java.nio.file.attribute.PosixFileAttributes::class.java)
            val perms = attrs.permissions()
            if (OWNER_READ in perms) permissions = 0 or (1 shl 8)
            if (OWNER_WRITE in perms) permissions = permissions or (1 shl 7)
            if (OWNER_EXECUTE in perms) permissions = permissions or (1 shl 6)
            if (GROUP_READ in perms) permissions = permissions or (1 shl 5)
            if (GROUP_WRITE in perms) permissions = permissions or (1 shl 4)
            if (GROUP_EXECUTE in perms) permissions = permissions or (1 shl 3)
            if (OTHERS_READ in perms) permissions = permissions or (1 shl 2)
            if (OTHERS_WRITE in perms) permissions = permissions or (1 shl 1)
            if (OTHERS_EXECUTE in perms) permissions = permissions or (1 shl 0)
            user = attrs.owner().name
            userGroup = attrs.group().name
        } catch (_: Throwable) {
            try {
                user = java.nio.file.Files.getOwner(java.nio.file.Paths.get(file.absolutePath)).name
            } catch (_: Throwable) { /* ignore */ }
        }

        return Result.success(
            FileInfo(
                name = simple.name,
                description = simple.description,
                isDirectory = simple.isDirectory,
                isHidden = simple.isHidden,
                path = simple.path,
                mineType = simple.mineType,
                size = simple.size,
                permissions = permissions,
                user = user,
                userGroup = userGroup,
                createdDate = simple.createdDate,
                updatedDate = simple.updatedDate,
                protocol = simple.protocol,
                protocolId = simple.protocolId,
            )
        )
    }
    actual fun getFile(path: String): Result<FileSimpleInfo> {
        val file = File(path)
        if (file.exists()) {
            return File(path).toFileSimpleInfo()
        }
        return Result.failure(Exception("找不到文件"))
    }
    actual fun getFile(path: String, fileName: String): Result<FileSimpleInfo> = File(path, fileName).toFileSimpleInfo()
    actual fun openFile(file: String) = Desktop.getDesktop().open(File(file))

    actual fun deleteFile(path: String): Result<Boolean> {
        val file = File(path)
        if (!file.exists()) {
            return Result.failure(Exception("找不到文件"))
        }
        return try {
            if (file.delete()) {
                Result.success(true)
            } else {
                Result.failure(Exception("删除失败"))
            }
        } catch (e: SecurityException) {
            Result.failure(AuthorityException("没有权限"))
        } catch (e: Exception) {
            Result.failure(Exception(e.message))
        }
    }

    actual fun totalSpace(path: String): Long = File(path).totalSpace
    actual fun freeSpace(path: String): Long = File(path).freeSpace
    actual fun createFolder(path: String): Result<Boolean> {
        val file = File(path)
        if (file.exists()) return Result.success(true)
        return try {
            Result.success(file.mkdir())
        } catch (e: SecurityException) {
            Result.failure(AuthorityException("没有权限"))
        } catch (e: Exception) {
            Result.failure(AuthorityException(e.message))
        }
    }

    actual fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        val oldFile = File(path, oldName)
        val newFile = File(path, newName)

        if (!oldFile.exists()) return Result.failure(Exception("原文件不存在，无法重命名"))
        if (newFile.exists()) return Result.failure(Exception("目标文件名已存在，无法重命名"))

        return try {
            if (oldFile.renameTo(newFile)) {
                Result.success(true)
            } else {
                Result.failure(Exception("重命名失败"))
            }
        } catch (e: SecurityException) {
            Result.failure(AuthorityException("没有权限"))
        } catch (e: Exception) {
            Result.failure(Exception(e.message))
        }
    }

    actual fun readFile(path: String): Result<ByteArray> {
        return try {
            val file = File(path)
            if (!file.exists()) {
                Result.failure(Exception("文件不存在"))
            } else if (!file.canRead()) {
                Result.failure(AuthorityException("没有权限读取该文件"))
            } else {
                Result.success(file.readBytes())
            }
        } catch (e: SecurityException) {
            Result.failure(AuthorityException("没有权限"))
        } catch (e: Exception) {
            Result.failure(Exception(e.message))
        }
    }

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> {
        try {
            val file = File(path)
            if (!file.exists()) {
                return Result.failure(Exception("文件不存在"))
            }
            if (!file.canRead()) {
                return Result.failure(AuthorityException("没有权限读取该文件"))
            }

            val fileLength = file.length()
            if (start < 0 || end > fileLength || start > end) {
                return Result.failure(Exception("无效的范围"))
            }

            file.inputStream().use { input ->
                input.skip(start)
                val buffer = ByteArray((end - start).toInt())
                val bytesRead = input.read(buffer)
                return Result.success(buffer.copyOf(bytesRead))
            }
        } catch (e: SecurityException) {
            return Result.failure(AuthorityException("没有权限"))
        } catch (e: Exception) {
            return Result.failure(Exception(e.message))
        }
    }

    actual fun readFileChunks(path: String, chunkSize: Long): Flow<Result<Pair<Long, ByteArray>>> = flow {
        try {
            val file = File(path)
            if (!file.exists()) {
                emit(Result.failure(Exception("文件不存在")))
                return@flow
            }
            if (!file.canRead()) {
                emit(Result.failure(AuthorityException("没有权限读取该文件")))
                return@flow
            }
            if (chunkSize <= 0) {
                emit(Result.failure(Exception("无效的块大小")))
                return@flow
            }

            if (file.length() == 0.toLong()) {
                emit(Result.success(Pair(0, byteArrayOf())))
                return@flow
            }

            BufferedInputStream(file.inputStream(), chunkSize.toInt()).use { input ->
                val buffer = ByteArray(chunkSize.toInt())
                var currentIndex = 0L
                do {
                    val bytesRead = input.read(buffer)
                    if (bytesRead > 0) {
                        emit(
                            Result.success(
                                Pair(currentIndex, buffer.copyOf(bytesRead))
                            )
                        )
                        currentIndex++
                    }
                } while (bytesRead != -1)
            }
        } catch (e: SecurityException) {
            emit(Result.failure(AuthorityException("没有权限")))
        } catch (e: Exception) {
            emit(Result.failure(Exception(e.message)))
        }
    }

    actual suspend fun writeBytes(
        path: String,
        fileSize: Long,
        data: ByteArray,
        offset: Long
    ): Result<Boolean> {
        try {
            val file = File(path)

            if (!file.exists()) {
                file.createNewFile()
            }

            if (!file.canWrite()) {
                return Result.failure(AuthorityException("没有权限写入文件"))
            }

            if (fileSize == 0L) {
                return Result.success(true)
            }

            RandomAccessFile(file, "rw").use { raf ->
                if (raf.length() < fileSize) {
                    raf.setLength(fileSize)
                }
                raf.seek(offset)
                raf.write(data)
            }

            return Result.success(true)
        } catch (e: SecurityException) {
            return Result.failure(AuthorityException("没有权限写入文件"))
        } catch (e: Exception) {
            return Result.failure(Exception(e.message))
        }
    }

    actual fun createFile(path: String): Result<Boolean> {
        try {
            val file = File(path)

            if (!file.exists()) {
                file.createNewFile()
            }

            return Result.success(file.exists())
        } catch (e: Exception) {
            return Result.failure(Exception(e.message))
        }
    }

    actual fun readFileLines(path: String): List<String> {
        return File(path).readLines()
    }

    actual fun appendToFile(path: String, content: String) {
        File(path).appendText(content)
    }
}
