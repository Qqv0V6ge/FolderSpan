@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.folderspan.security

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.utils.IosSecurityScopeStore
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.AT_REMOVEDIR
import platform.posix.O_CLOEXEC
import platform.posix.O_CREAT
import platform.posix.O_DIRECTORY
import platform.posix.O_EXCL
import platform.posix.O_NOFOLLOW
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_WRONLY
import platform.posix.close
import platform.posix.closedir
import platform.posix.dup
import platform.posix.errno
import platform.posix.fdopendir
import platform.posix.fstat
import platform.posix.fchmod
import platform.posix.fsync
import platform.posix.ftruncate
import platform.posix.free
import platform.posix.mkdirat
import platform.posix.open
import platform.posix.openat
import platform.posix.pread
import platform.posix.pwrite
import platform.posix.readdir
import platform.posix.realpath
import platform.posix.renameat
import platform.posix.renameatx_np
import platform.posix.stat
import platform.posix.strerror
import platform.posix.unlinkat
import kotlin.time.TimeSource

internal actual fun platformHandleBoundLocalPathAccess(): HandleBoundLocalPathAccess =
    IosHandleBoundLocalPathAccess

internal actual fun platformCanonicalTrustedDirectory(path: String): String {
    val resolved = realpath(path, null) ?: return path
    return try {
        resolved.toKString()
    } finally {
        free(resolved)
    }
}

private object IosHandleBoundLocalPathAccess : HandleBoundLocalPathAccess {
    override fun openRead(destination: ContainedDestination): Result<HandleBoundLocalReadHandle> = runCatching {
        val parent = openParent(destination)
        try {
            val fd = openAt(parent.fd, parent.leaf, READ_FILE_FLAGS)
            IosReadHandle(fd, descriptorMetadata(fd).size)
        } finally {
            parent.close()
        }
    }

    override fun fileInfo(destination: ContainedDestination): Result<FileSimpleInfo> = runCatching {
        val parent = openParent(destination)
        try {
            val directoryFd = tryOpenAt(parent.fd, parent.leaf, READ_DIRECTORY_FLAGS)
            if (directoryFd >= 0) {
                directoryFd.useFd { fd -> buildInfo(destination.targetPath, parent.leaf, fd, true) }
            } else {
                val fd = openAt(parent.fd, parent.leaf, READ_FILE_FLAGS)
                fd.useFd { opened -> buildInfo(destination.targetPath, parent.leaf, opened, false) }
            }
        } finally {
            parent.close()
        }
    }

    override fun list(destination: ContainedDestination): Result<List<FileSimpleInfo>> = runCatching {
        val directoryFd = openTargetDirectory(destination)
        directoryFd.useFd { fd ->
            val duplicate = dup(fd)
            if (duplicate < 0) throw lastError("dup")
            val directory = fdopendir(duplicate)
            if (directory == null) {
                close(duplicate)
                throw lastError("fdopendir")
            }
            val results = ArrayList<FileSimpleInfo>()
            try {
                while (true) {
                    val entry = readdir(directory) ?: break
                    val name = entry.pointed.d_name.toKString()
                    if (name == "." || name == "..") continue
                    validateLeaf(name)
                    if (results.size >= NetworkSecurityDefaults.networkWork.maxParsedItems) {
                        throw SecurityBoundaryException(
                            code = "DIRECTORY_ENTRY_LIMIT",
                            message = "Handle-bound directory listing exceeded the configured entry limit",
                        )
                    }
                    val childDirectoryFd = tryOpenAt(fd, name, READ_DIRECTORY_FLAGS)
                    if (childDirectoryFd >= 0) {
                        childDirectoryFd.useFd { child ->
                            results += buildInfo(joinDisplayPath(destination.targetPath, name), name, child, true)
                        }
                    } else {
                        val childFd = openAt(fd, name, READ_FILE_FLAGS)
                        childFd.useFd { child ->
                            results += buildInfo(joinDisplayPath(destination.targetPath, name), name, child, false)
                        }
                    }
                }
            } finally {
                closedir(directory)
            }
            results
        }
    }

    override fun exists(destination: ContainedDestination): Result<Boolean> = runCatching {
        val parent = try {
            openParent(destination)
        } catch (error: IosPosixException) {
            if (error.errorNumber == ENOENT) return@runCatching false
            throw error
        }
        try {
            val fd = tryOpenAt(parent.fd, parent.leaf, READ_FILE_FLAGS)
            if (fd < 0) {
                if (errno == ENOENT) false else throw lastError("openat exists")
            } else {
                close(fd)
                true
            }
        } finally {
            parent.close()
        }
    }

    override fun createDirectories(destination: ContainedDestination): Result<Boolean> = runCatching {
        val segments = validatedSegments(destination)
        var currentFd = openRoot(destination.authorizedRoot)
        try {
            segments.forEach { segment ->
                var childFd = tryOpenAt(currentFd, segment, READ_DIRECTORY_FLAGS)
                if (childFd < 0) {
                    val openError = errno
                    if (openError != ENOENT) throw IosPosixException("openat directory", openError)
                    if (mkdirat(currentFd, segment, DIRECTORY_MODE.toUShort()) != 0) {
                        val mkdirError = errno
                        if (mkdirError != EEXIST) throw IosPosixException("mkdirat", mkdirError)
                    }
                    childFd = openAt(currentFd, segment, READ_DIRECTORY_FLAGS)
                }
                close(currentFd)
                currentFd = childFd
            }
            true
        } finally {
            close(currentFd)
        }
    }

    override fun createFile(destination: ContainedDestination): Result<Boolean> = runCatching {
        val parent = openParent(destination)
        try {
            val fd = openWritableAt(
                parentFd = parent.fd,
                name = parent.leaf,
                existingFlags = WRITE_FILE_EXISTING_FLAGS,
                createFlags = CREATE_WRITE_FILE_FLAGS,
            )
            fd.useFd { opened ->
                if (ftruncate(opened, 0L) != 0) throw lastError("ftruncate")
                if (fsync(opened) != 0) throw lastError("fsync")
            }
            true
        } finally {
            parent.close()
        }
    }

    override fun writeRange(
        destination: ContainedDestination,
        fileSize: Long,
        data: ByteArray,
        offset: Long,
    ): Result<Boolean> = runCatching {
        requireDeclaredTransferBytes(fileSize)
        if (offset < 0L || offset > fileSize || data.size.toLong() > fileSize - offset) {
            throw IllegalArgumentException("Handle-bound write range exceeds the declared file size")
        }
        val parent = openParent(destination)
        try {
            val fd = openWritableAt(
                parentFd = parent.fd,
                name = parent.leaf,
                existingFlags = READ_WRITE_FILE_EXISTING_FLAGS,
                createFlags = CREATE_READ_WRITE_FILE_FLAGS,
            )
            fd.useFd { opened ->
                if (ftruncate(opened, fileSize) != 0) throw lastError("ftruncate")
                writeFully(opened, data, offset)
                if (fsync(opened) != 0) throw lastError("fsync")
            }
            true
        } finally {
            parent.close()
        }
    }

    override fun deleteFile(destination: ContainedDestination): Result<Boolean> = runCatching {
        val parent = openParent(destination)
        try {
            if (unlinkat(parent.fd, parent.leaf, 0) != 0 && errno != ENOENT) {
                throw lastError("unlinkat")
            }
            true
        } finally {
            parent.close()
        }
    }

    override fun deleteDirectory(destination: ContainedDestination): Result<Boolean> = runCatching {
        val parent = openParent(destination)
        try {
            val targetFd = openAt(parent.fd, parent.leaf, READ_DIRECTORY_FLAGS)
            val budget = IosDeleteBudget()
            targetFd.useFd { fd -> deleteDirectoryContents(fd, depth = 0, budget = budget) }
            if (unlinkat(parent.fd, parent.leaf, AT_REMOVEDIR) != 0) {
                throw lastError("unlinkat directory")
            }
            true
        } finally {
            parent.close()
        }
    }

    override fun move(
        source: ContainedDestination,
        destination: ContainedDestination,
        replaceExisting: Boolean,
    ): Result<Boolean> = runCatching {
        if (source.authorizedRoot != destination.authorizedRoot) {
            throw SecurityBoundaryException(
                code = "HANDLE_BOUND_CROSS_ROOT_MOVE",
                message = "Handle-bound publication cannot cross authorized roots",
            )
        }
        val sourceParent = openParent(source)
        val destinationParent = openParent(destination)
        try {
            val renameResult = if (replaceExisting) {
                renameat(sourceParent.fd, sourceParent.leaf, destinationParent.fd, destinationParent.leaf)
            } else {
                renameatx_np(
                    sourceParent.fd,
                    sourceParent.leaf,
                    destinationParent.fd,
                    destinationParent.leaf,
                    IOS_RENAME_EXCL,
                )
            }
            if (renameResult != 0) {
                throw lastError("renameat")
            }
            true
        } finally {
            destinationParent.close()
            sourceParent.close()
        }
    }

    private fun deleteDirectoryContents(fd: Int, depth: Int, budget: IosDeleteBudget) {
        budget.checkDepth(depth)
        val duplicate = dup(fd)
        if (duplicate < 0) throw lastError("dup")
        val directory = fdopendir(duplicate)
        if (directory == null) {
            close(duplicate)
            throw lastError("fdopendir")
        }
        try {
            while (true) {
                val entry = readdir(directory) ?: break
                val name = entry.pointed.d_name.toKString()
                if (name == "." || name == "..") continue
                validateLeaf(name)
                budget.admit(name)
                val childDirectoryFd = tryOpenAt(fd, name, READ_DIRECTORY_FLAGS)
                if (childDirectoryFd >= 0) {
                    childDirectoryFd.useFd { child -> deleteDirectoryContents(child, depth + 1, budget) }
                    if (unlinkat(fd, name, AT_REMOVEDIR) != 0) throw lastError("unlinkat child directory")
                } else if (unlinkat(fd, name, 0) != 0) {
                    throw lastError("unlinkat child")
                }
            }
        } finally {
            closedir(directory)
        }
    }

    private fun openTargetDirectory(destination: ContainedDestination): Int {
        val parent = openParent(destination)
        return try {
            openAt(parent.fd, parent.leaf, READ_DIRECTORY_FLAGS)
        } finally {
            parent.close()
        }
    }

    private fun openParent(destination: ContainedDestination): IosOpenParent {
        val segments = validatedSegments(destination)
        var currentFd = openRoot(destination.authorizedRoot)
        try {
            for (segment in segments.dropLast(1)) {
                val childFd = openAt(currentFd, segment, READ_DIRECTORY_FLAGS)
                close(currentFd)
                currentFd = childFd
            }
            return IosOpenParent(currentFd, segments.last())
        } catch (error: Throwable) {
            close(currentFd)
            throw error
        }
    }

    private fun openRoot(root: String): Int {
        if (!root.startsWith('/')) {
            throw SecurityBoundaryException("INVALID_AUTHORIZED_ROOT", "Authorized root must be absolute")
        }
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(root) {
            var currentFd = open("/", READ_DIRECTORY_FLAGS, 0)
            if (currentFd < 0) throw lastError("open filesystem root")
            try {
                root.split('/').filter { it.isNotEmpty() }.forEach { component ->
                    val nextFd = openAt(currentFd, component, READ_DIRECTORY_FLAGS)
                    close(currentFd)
                    currentFd = nextFd
                }
                currentFd
            } catch (error: Throwable) {
                close(currentFd)
                throw error
            }
        }
    }

    private fun openAt(parentFd: Int, name: String, flags: Int): Int {
        validateLeaf(name)
        val fd = openat(parentFd, name, flags, FILE_MODE)
        if (fd < 0) throw lastError("openat $name")
        return fd
    }

    private fun tryOpenAt(parentFd: Int, name: String, flags: Int): Int {
        validateLeaf(name)
        return openat(parentFd, name, flags, FILE_MODE)
    }

    private fun openWritableAt(
        parentFd: Int,
        name: String,
        existingFlags: Int,
        createFlags: Int,
    ): Int {
        val existing = tryOpenAt(parentFd, name, existingFlags)
        if (existing >= 0) return existing
        val existingError = errno
        if (existingError != ENOENT) throw IosPosixException("openat $name", existingError)
        val created = openAt(parentFd, name, createFlags)
        if (fchmod(created, FILE_MODE.toUShort()) != 0) {
            val error = lastError("fchmod")
            close(created)
            throw error
        }
        return created
    }

    private fun buildInfo(path: String, name: String, fd: Int, isDirectory: Boolean): FileSimpleInfo {
        val metadata = descriptorMetadata(fd)
        return FileSimpleInfo(
            name = name,
            description = "",
            isDirectory = isDirectory,
            isHidden = name.startsWith('.'),
            path = path,
            mineType = "",
            size = if (isDirectory) 0L else metadata.size,
            createdDate = metadata.createdMs,
            updatedDate = metadata.updatedMs,
        )
    }

    private fun descriptorMetadata(fd: Int): IosDescriptorMetadata = memScoped {
        val value = alloc<stat>()
        if (fstat(fd, value.ptr) != 0) throw lastError("fstat")
        IosDescriptorMetadata(
            size = value.st_size,
            createdMs = value.st_birthtimespec.tv_sec * 1_000L + value.st_birthtimespec.tv_nsec / 1_000_000L,
            updatedMs = value.st_mtimespec.tv_sec * 1_000L + value.st_mtimespec.tv_nsec / 1_000_000L,
        )
    }

    private fun writeFully(fd: Int, data: ByteArray, offset: Long) {
        var written = 0
        data.usePinned { pinned ->
            while (written < data.size) {
                val count = pwrite(
                    fd,
                    pinned.addressOf(written),
                    (data.size - written).toULong(),
                    offset + written,
                )
                if (count < 0L) throw lastError("pwrite")
                if (count == 0L) throw IllegalStateException("pwrite returned zero")
                written += count.toInt()
            }
        }
    }

    private fun validatedSegments(destination: ContainedDestination): List<String> {
        if (destination.noFollowPolicy != NoFollowPolicy.Required) {
            throw SecurityBoundaryException(
                code = "HANDLE_BOUND_NOFOLLOW_REQUIRED",
                message = "Handle-bound operations require a no-follow destination",
            )
        }
        val segments = destination.relativePath.segments
        if (segments.isEmpty()) throw SecurityBoundaryException("EMPTY_PATH", "Handle-bound relative path is empty")
        segments.forEach(::validateLeaf)
        return segments
    }

    private fun validateLeaf(name: String) {
        if (name.isBlank() || name == "." || name == ".." || name.contains('/') || name.contains('\\') || name.contains('\u0000')) {
            throw SecurityBoundaryException("INVALID_RELATIVE_PATH", "Invalid handle-bound path segment")
        }
    }

    private fun lastError(operation: String): IosPosixException = IosPosixException(operation, errno)
}

private class IosReadHandle(
    private val fd: Int,
    override val size: Long,
) : HandleBoundLocalReadHandle {
    private var closed = false

    override fun read(offset: Long, length: Int): Result<ByteArray> = runCatching {
        if (closed) throw IllegalStateException("Secure read handle is closed")
        if (offset < 0L || length < 0 || offset > size || length.toLong() > size - offset) {
            throw IllegalArgumentException("Secure read range exceeds file size")
        }
        val bytes = ByteArray(length)
        var total = 0
        bytes.usePinned { pinned ->
            while (total < length) {
                val count = pread(fd, pinned.addressOf(total), (length - total).toULong(), offset + total)
                if (count < 0L) throw IosPosixException("pread", errno)
                if (count == 0L) break
                total += count.toInt()
            }
        }
        if (total == bytes.size) bytes else bytes.copyOf(total)
    }

    override fun close() {
        if (!closed) {
            closed = true
            close(fd)
        }
    }
}

private data class IosDescriptorMetadata(
    val size: Long,
    val createdMs: Long,
    val updatedMs: Long,
)

private data class IosOpenParent(val fd: Int, val leaf: String) {
    fun close() = close(fd)
}

private class IosDeleteBudget {
    private val configured = NetworkSecurityDefaults.traversal
    private val startedAt = TimeSource.Monotonic.markNow()
    private var entries = 0
    private var pathBytes = 0L

    fun checkDepth(depth: Int) {
        if (depth > configured.maxDepth) throw budgetFailure("depth")
        checkDuration()
    }

    fun admit(name: String) {
        entries += 1
        pathBytes += name.encodeToByteArray().size
        if (entries > configured.maxEntries || pathBytes > configured.maxAggregatePathBytes) {
            throw budgetFailure("entries")
        }
        checkDuration()
    }

    private fun checkDuration() {
        if (startedAt.elapsedNow().inWholeMilliseconds > configured.maxDurationMs) throw budgetFailure("duration")
    }

    private fun budgetFailure(kind: String) = SecurityBoundaryException(
        code = "TRAVERSAL_BUDGET",
        message = "Handle-bound recursive delete exceeded its $kind budget",
    )
}

private class IosPosixException(
    operation: String,
    val errorNumber: Int,
) : Exception("$operation failed: ${strerror(errorNumber)?.toKString() ?: "errno $errorNumber"}")

private inline fun <T> Int.useFd(block: (Int) -> T): T = try {
    block(this)
} finally {
    close(this)
}

private fun joinDisplayPath(parent: String, name: String): String =
    if (parent.endsWith('/')) parent + name else "$parent/$name"

private const val FILE_MODE = 384
private const val DIRECTORY_MODE = 448
private const val ENOENT = 2
private const val EEXIST = 17
private const val IOS_RENAME_EXCL = 4u
private const val READ_FILE_FLAGS = O_RDONLY or O_NOFOLLOW or O_CLOEXEC
private const val READ_DIRECTORY_FLAGS = O_RDONLY or O_DIRECTORY or O_NOFOLLOW or O_CLOEXEC
private const val WRITE_FILE_EXISTING_FLAGS = O_WRONLY or O_NOFOLLOW or O_CLOEXEC
private const val READ_WRITE_FILE_EXISTING_FLAGS = O_RDWR or O_NOFOLLOW or O_CLOEXEC
private const val CREATE_WRITE_FILE_FLAGS = O_WRONLY or O_CREAT or O_EXCL or O_NOFOLLOW or O_CLOEXEC
private const val CREATE_READ_WRITE_FILE_FLAGS = O_RDWR or O_CREAT or O_EXCL or O_NOFOLLOW or O_CLOEXEC
