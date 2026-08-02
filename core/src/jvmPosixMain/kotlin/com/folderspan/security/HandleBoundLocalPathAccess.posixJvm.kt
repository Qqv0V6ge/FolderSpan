package com.folderspan.security

import com.folderspan.data.file.FileSimpleInfo
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Platform
import com.sun.jna.Pointer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.atomic.AtomicBoolean

internal actual fun platformHandleBoundLocalPathAccess(): HandleBoundLocalPathAccess =
    PosixHandleBoundLocalPathAccess

internal actual fun platformCanonicalTrustedDirectory(path: String): String =
    runCatching { Paths.get(path).toRealPath().toString() }.getOrDefault(path)

private object PosixHandleBoundLocalPathAccess : HandleBoundLocalPathAccess {
    private val supported = Platform.isMac() || Platform.isLinux() || Platform.isAndroid()

    override fun openRead(destination: ContainedDestination): Result<HandleBoundLocalReadHandle> = runCatching {
        requireSupported()
        val parent = openParent(destination)
        try {
            val fd = openAt(parent.fd, parent.leaf, flags.readFile)
            PosixReadHandle(fd, fileSize(fd))
        } finally {
            parent.close()
        }
    }

    override fun fileInfo(destination: ContainedDestination): Result<FileSimpleInfo> = runCatching {
        requireSupported()
        val parent = openParent(destination)
        try {
            val directoryFd = tryOpenAt(parent.fd, parent.leaf, flags.readDirectory)
            if (directoryFd >= 0) {
                directoryFd.useFd { fd -> buildInfo(destination.targetPath, parent.leaf, fd, isDirectory = true) }
            } else {
                val fd = openAt(parent.fd, parent.leaf, flags.readFile)
                fd.useFd { opened -> buildInfo(destination.targetPath, parent.leaf, opened, isDirectory = false) }
            }
        } finally {
            parent.close()
        }
    }

    override fun list(destination: ContainedDestination): Result<List<FileSimpleInfo>> = runCatching {
        requireSupported()
        val directoryFd = openTargetDirectory(destination)
        directoryFd.useFd { fd ->
            val results = ArrayList<FileSimpleInfo>()
            for (name in directoryEntryNames(fd)) {
                if (results.size >= NetworkSecurityDefaults.networkWork.maxParsedItems) {
                    throw SecurityBoundaryException(
                        code = "DIRECTORY_ENTRY_LIMIT",
                        message = "Handle-bound directory listing exceeded the configured entry limit",
                    )
                }
                val childDirectoryFd = tryOpenAt(fd, name, flags.readDirectory)
                if (childDirectoryFd >= 0) {
                    childDirectoryFd.useFd { child ->
                        results += buildInfo(joinDisplayPath(destination.targetPath, name), name, child, true)
                    }
                } else {
                    val childFd = openAt(fd, name, flags.readFile)
                    childFd.useFd { child ->
                        results += buildInfo(joinDisplayPath(destination.targetPath, name), name, child, false)
                    }
                }
            }
            results
        }
    }

    override fun exists(destination: ContainedDestination): Result<Boolean> = runCatching {
        requireSupported()
        val parent = try {
            openParent(destination)
        } catch (error: PosixOperationException) {
            if (error.errno == ENOENT) return@runCatching false
            throw error
        }
        try {
            val fd = tryOpenAt(parent.fd, parent.leaf, flags.readAny)
            if (fd < 0) {
                if (Native.getLastError() == ENOENT) false else throw lastError("openat exists")
            } else {
                closeFd(fd)
                true
            }
        } finally {
            parent.close()
        }
    }

    override fun createDirectories(destination: ContainedDestination): Result<Boolean> = runCatching {
        requireSupported()
        val segments = validatedSegments(destination)
        var currentFd = openRoot(destination.authorizedRoot)
        try {
            segments.forEach { segment ->
                var childFd = tryOpenAt(currentFd, segment, flags.readDirectory)
                if (childFd < 0) {
                    val error = Native.getLastError()
                    if (error != ENOENT) throw PosixOperationException("openat directory", error)
                    if (LibC.INSTANCE.mkdirat(currentFd, segment, DIRECTORY_MODE) != 0) {
                        val mkdirError = Native.getLastError()
                        if (mkdirError != EEXIST) throw PosixOperationException("mkdirat", mkdirError)
                    }
                    childFd = openAt(currentFd, segment, flags.readDirectory)
                }
                closeFd(currentFd)
                currentFd = childFd
            }
            true
        } finally {
            closeFd(currentFd)
        }
    }

    override fun createFile(destination: ContainedDestination): Result<Boolean> = runCatching {
        requireSupported()
        val parent = openParent(destination)
        try {
            val fd = openWritableAt(
                parentFd = parent.fd,
                name = parent.leaf,
                existingFlags = flags.writeFileExisting,
                createFlags = flags.createWriteFile,
            )
            fd.useFd { opened ->
                if (LibC.INSTANCE.ftruncate(opened, 0L) != 0) throw lastError("ftruncate")
                if (LibC.INSTANCE.fsync(opened) != 0) throw lastError("fsync")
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
        requireSupported()
        requireDeclaredTransferBytes(fileSize)
        if (offset < 0L || offset > fileSize || data.size.toLong() > fileSize - offset) {
            throw IllegalArgumentException("Handle-bound write range exceeds the declared file size")
        }
        val parent = openParent(destination)
        try {
            val fd = openWritableAt(
                parentFd = parent.fd,
                name = parent.leaf,
                existingFlags = flags.readWriteFileExisting,
                createFlags = flags.createReadWriteFile,
            )
            fd.useFd { opened ->
                if (LibC.INSTANCE.ftruncate(opened, fileSize) != 0) throw lastError("ftruncate")
                writeFully(opened, data, offset)
                if (LibC.INSTANCE.fsync(opened) != 0) throw lastError("fsync")
            }
            true
        } finally {
            parent.close()
        }
    }

    override fun deleteFile(destination: ContainedDestination): Result<Boolean> = runCatching {
        requireSupported()
        val parent = openParent(destination)
        try {
            if (LibC.INSTANCE.unlinkat(parent.fd, parent.leaf, 0) != 0) {
                val error = Native.getLastError()
                if (error != ENOENT) throw PosixOperationException("unlinkat", error)
            }
            true
        } finally {
            parent.close()
        }
    }

    override fun deleteDirectory(destination: ContainedDestination): Result<Boolean> = runCatching {
        requireSupported()
        val parent = openParent(destination)
        try {
            val targetFd = openAt(parent.fd, parent.leaf, flags.readDirectory)
            val budget = DeleteBudget()
            targetFd.useFd { fd -> deleteDirectoryContents(fd, depth = 0, budget = budget) }
            if (LibC.INSTANCE.unlinkat(parent.fd, parent.leaf, flags.atRemoveDirectory) != 0) {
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
        requireSupported()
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
                LibC.INSTANCE.renameat(
                    sourceParent.fd,
                    sourceParent.leaf,
                    destinationParent.fd,
                    destinationParent.leaf,
                )
            } else if (Platform.isMac()) {
                LibC.INSTANCE.renameatx_np(
                    sourceParent.fd,
                    sourceParent.leaf,
                    destinationParent.fd,
                    destinationParent.leaf,
                    DARWIN_RENAME_EXCL,
                )
            } else {
                LibC.INSTANCE.renameat2(
                    sourceParent.fd,
                    sourceParent.leaf,
                    destinationParent.fd,
                    destinationParent.leaf,
                    LINUX_RENAME_NOREPLACE,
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

    private fun deleteDirectoryContents(fd: Int, depth: Int, budget: DeleteBudget) {
        budget.checkDepth(depth)
        for (name in directoryEntryNames(fd)) {
            budget.admit(name)
            val childDirectoryFd = tryOpenAt(fd, name, flags.readDirectory)
            if (childDirectoryFd >= 0) {
                childDirectoryFd.useFd { child -> deleteDirectoryContents(child, depth + 1, budget) }
                if (LibC.INSTANCE.unlinkat(fd, name, flags.atRemoveDirectory) != 0) {
                    throw lastError("unlinkat child directory")
                }
            } else if (LibC.INSTANCE.unlinkat(fd, name, 0) != 0) {
                throw lastError("unlinkat child")
            }
        }
    }

    private fun directoryEntryNames(fd: Int): List<String> {
        val duplicateFd = LibC.INSTANCE.dup(fd)
        if (duplicateFd < 0) throw lastError("dup directory")
        val directory = LibC.INSTANCE.fdopendir(duplicateFd)
        if (directory == null) {
            val error = lastError("fdopendir")
            closeFd(duplicateFd)
            throw error
        }
        return try {
            buildList {
                while (true) {
                    Native.setLastError(0)
                    val entry = LibC.INSTANCE.readdir(directory)
                    if (entry == null) {
                        val error = Native.getLastError()
                        if (error != 0) throw PosixOperationException("readdir", error)
                        break
                    }
                    val nameOffset = if (Platform.isMac()) DARWIN_DIRENT_NAME_OFFSET else LINUX_DIRENT_NAME_OFFSET
                    val name = entry.getString(nameOffset, Charsets.UTF_8.name())
                    if (name == "." || name == "..") continue
                    validateLeaf(name)
                    add(name)
                }
            }
        } finally {
            LibC.INSTANCE.closedir(directory)
        }
    }

    private fun buildInfo(path: String, name: String, fd: Int, isDirectory: Boolean): FileSimpleInfo {
        val attributes = Files.readAttributes(fdPath(fd), BasicFileAttributes::class.java)
        val size = if (isDirectory) 0L else fileSize(fd)
        return FileSimpleInfo(
            name = name,
            description = "",
            isDirectory = isDirectory,
            isHidden = name.startsWith('.'),
            path = path,
            mineType = "",
            size = size,
            createdDate = attributes.creationTime().toMillis(),
            updatedDate = attributes.lastModifiedTime().toMillis(),
        )
    }

    private fun openTargetDirectory(destination: ContainedDestination): Int {
        val parent = openParent(destination)
        return try {
            openAt(parent.fd, parent.leaf, flags.readDirectory)
        } finally {
            parent.close()
        }
    }

    private fun openParent(destination: ContainedDestination): OpenParent {
        val segments = validatedSegments(destination)
        var currentFd = openRoot(destination.authorizedRoot)
        try {
            for (segment in segments.dropLast(1)) {
                val childFd = openAt(currentFd, segment, flags.readDirectory)
                closeFd(currentFd)
                currentFd = childFd
            }
            return OpenParent(currentFd, segments.last())
        } catch (error: Throwable) {
            closeFd(currentFd)
            throw error
        }
    }

    private fun openRoot(root: String): Int {
        val rootPath = Paths.get(root).normalize()
        if (!rootPath.isAbsolute) {
            throw SecurityBoundaryException("INVALID_AUTHORIZED_ROOT", "Authorized root must be absolute")
        }
        var currentFd = LibC.INSTANCE.open("/", flags.readDirectory, 0)
        if (currentFd < 0) throw lastError("open filesystem root")
        try {
            for (component in rootPath) {
                val nextFd = openAt(currentFd, component.toString(), flags.readDirectory)
                closeFd(currentFd)
                currentFd = nextFd
            }
            return currentFd
        } catch (error: Throwable) {
            closeFd(currentFd)
            throw error
        }
    }

    private fun openAt(parentFd: Int, name: String, openFlags: Int): Int {
        validateLeaf(name)
        val fd = LibC.INSTANCE.openat(parentFd, name, openFlags, FILE_MODE)
        if (fd < 0) throw lastError("openat $name")
        return fd
    }

    private fun tryOpenAt(parentFd: Int, name: String, openFlags: Int): Int {
        validateLeaf(name)
        return LibC.INSTANCE.openat(parentFd, name, openFlags, FILE_MODE)
    }

    private fun openWritableAt(
        parentFd: Int,
        name: String,
        existingFlags: Int,
        createFlags: Int,
    ): Int {
        val existing = tryOpenAt(parentFd, name, existingFlags)
        if (existing >= 0) return existing
        val existingError = Native.getLastError()
        if (existingError != ENOENT) throw PosixOperationException("openat $name", existingError)
        val created = openAt(parentFd, name, createFlags)
        if (LibC.INSTANCE.fchmod(created, FILE_MODE) != 0) {
            val error = lastError("fchmod")
            closeFd(created)
            throw error
        }
        return created
    }

    private fun fileSize(fd: Int): Long {
        val size = LibC.INSTANCE.lseek(fd, 0L, SEEK_END)
        if (size < 0L) throw lastError("lseek")
        return size
    }

    private fun writeFully(fd: Int, data: ByteArray, offset: Long) {
        var written = 0
        while (written < data.size) {
            val count = LibC.INSTANCE.pwrite(
                fd,
                data.copyOfRange(written, data.size),
                NativeLong((data.size - written).toLong()),
                offset + written,
            ).toLong()
            if (count < 0L) throw lastError("pwrite")
            if (count == 0L) throw IllegalStateException("pwrite returned zero")
            written += count.toInt()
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
        if (segments.isEmpty()) {
            throw SecurityBoundaryException("EMPTY_PATH", "Handle-bound relative path is empty")
        }
        segments.forEach(::validateLeaf)
        return segments
    }

    private fun validateLeaf(name: String) {
        if (name.isBlank() || name == "." || name == ".." || name.contains('/') || name.contains('\\') || name.contains('\u0000')) {
            throw SecurityBoundaryException("INVALID_RELATIVE_PATH", "Invalid handle-bound path segment")
        }
    }

    private fun fdPath(fd: Int): Path = Paths.get(if (Platform.isMac()) "/dev/fd/$fd" else "/proc/self/fd/$fd")

    private fun requireSupported() {
        if (!supported) throw handleBoundUnavailable(System.getProperty("os.name") ?: "this JVM")
    }

    private fun lastError(operation: String): PosixOperationException =
        PosixOperationException(operation, Native.getLastError())

    private val flags: PosixFlags by lazy { PosixFlags.current() }
}

private class PosixReadHandle(
    private val fd: Int,
    override val size: Long,
) : HandleBoundLocalReadHandle {
    private val closed = AtomicBoolean(false)

    override fun read(offset: Long, length: Int): Result<ByteArray> = runCatching {
        if (closed.get()) throw IllegalStateException("Secure read handle is closed")
        if (offset < 0L || length < 0 || offset > size || length.toLong() > size - offset) {
            throw IllegalArgumentException("Secure read range exceeds file size")
        }
        val result = ByteArray(length)
        var total = 0
        while (total < length) {
            val chunk = ByteArray(length - total)
            val count = LibC.INSTANCE.pread(
                fd,
                chunk,
                NativeLong(chunk.size.toLong()),
                offset + total,
            ).toLong()
            if (count < 0L) throw PosixOperationException("pread", Native.getLastError())
            if (count == 0L) break
            chunk.copyInto(result, destinationOffset = total, endIndex = count.toInt())
            total += count.toInt()
        }
        if (total == result.size) result else result.copyOf(total)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) closeFd(fd)
    }
}

private data class OpenParent(val fd: Int, val leaf: String) {
    fun close() = closeFd(fd)
}

private class DeleteBudget {
    private val configured = NetworkSecurityDefaults.traversal
    private val startedAt = System.nanoTime()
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
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
        if (elapsedMs > configured.maxDurationMs) throw budgetFailure("duration")
    }

    private fun budgetFailure(kind: String) = SecurityBoundaryException(
        code = "TRAVERSAL_BUDGET",
        message = "Handle-bound recursive delete exceeded its $kind budget",
    )
}

private data class PosixFlags(
    val readAny: Int,
    val readFile: Int,
    val readDirectory: Int,
    val writeFileExisting: Int,
    val readWriteFileExisting: Int,
    val createWriteFile: Int,
    val createReadWriteFile: Int,
    val atRemoveDirectory: Int,
) {
    companion object {
        fun current(): PosixFlags {
            val noFollow: Int
            val directory: Int
            val closeOnExec: Int
            val create: Int
            val exclusive: Int
            val atRemoveDirectory: Int
            if (Platform.isMac()) {
                noFollow = 0x00000100
                directory = 0x00100000
                closeOnExec = 0x01000000
                create = 0x00000200
                exclusive = 0x00000800
                atRemoveDirectory = 0x00000080
            } else {
                noFollow = 0x00020000
                directory = 0x00010000
                closeOnExec = 0x00080000
                create = 0x00000040
                exclusive = 0x00000080
                atRemoveDirectory = 0x00000200
            }
            return PosixFlags(
                readAny = O_RDONLY or noFollow or closeOnExec,
                readFile = O_RDONLY or noFollow or closeOnExec,
                readDirectory = O_RDONLY or noFollow or directory or closeOnExec,
                writeFileExisting = O_WRONLY or noFollow or closeOnExec,
                readWriteFileExisting = O_RDWR or noFollow or closeOnExec,
                createWriteFile = O_WRONLY or create or exclusive or noFollow or closeOnExec,
                createReadWriteFile = O_RDWR or create or exclusive or noFollow or closeOnExec,
                atRemoveDirectory = atRemoveDirectory,
            )
        }
    }
}

private interface LibC : Library {
    fun open(path: String, flags: Int, mode: Int): Int
    fun openat(directoryFd: Int, path: String, flags: Int, mode: Int): Int
    fun close(fd: Int): Int
    fun dup(fd: Int): Int
    fun fdopendir(fd: Int): Pointer?
    fun readdir(directory: Pointer): Pointer?
    fun closedir(directory: Pointer): Int
    fun pread(fd: Int, buffer: ByteArray, count: NativeLong, offset: Long): NativeLong
    fun pwrite(fd: Int, buffer: ByteArray, count: NativeLong, offset: Long): NativeLong
    fun ftruncate(fd: Int, length: Long): Int
    fun fchmod(fd: Int, mode: Int): Int
    fun fsync(fd: Int): Int
    fun lseek(fd: Int, offset: Long, whence: Int): Long
    fun mkdirat(directoryFd: Int, path: String, mode: Int): Int
    fun unlinkat(directoryFd: Int, path: String, flags: Int): Int
    fun renameat(sourceDirectoryFd: Int, source: String, targetDirectoryFd: Int, target: String): Int
    fun renameatx_np(
        sourceDirectoryFd: Int,
        source: String,
        targetDirectoryFd: Int,
        target: String,
        flags: Int,
    ): Int
    fun renameat2(
        sourceDirectoryFd: Int,
        source: String,
        targetDirectoryFd: Int,
        target: String,
        flags: Int,
    ): Int

    companion object {
        val INSTANCE: LibC = Native.load(Platform.C_LIBRARY_NAME, LibC::class.java)
    }
}

private class PosixOperationException(
    operation: String,
    val errno: Int,
) : Exception("$operation failed with errno $errno")

private inline fun <T> Int.useFd(block: (Int) -> T): T = try {
    block(this)
} finally {
    closeFd(this)
}

private fun closeFd(fd: Int) {
    if (fd >= 0) LibC.INSTANCE.close(fd)
}

private fun joinDisplayPath(parent: String, name: String): String = when {
    parent.endsWith('/') || parent.endsWith('\\') -> parent + name
    parent.contains('\\') && !parent.contains('/') -> "$parent\\$name"
    else -> "$parent/$name"
}

private const val O_RDONLY = 0
private const val O_WRONLY = 1
private const val O_RDWR = 2
private const val SEEK_END = 2
private const val FILE_MODE = 384
private const val DIRECTORY_MODE = 448
private const val ENOENT = 2
private const val EEXIST = 17
private const val DARWIN_DIRENT_NAME_OFFSET = 21L
private const val LINUX_DIRENT_NAME_OFFSET = 19L
private const val DARWIN_RENAME_EXCL = 4
private const val LINUX_RENAME_NOREPLACE = 1
