package com.folderspan.security

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.system.StructTimespec
import com.folderspan.data.file.FileSimpleInfo
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicBoolean

internal actual fun platformHandleBoundLocalPathAccess(): HandleBoundLocalPathAccess =
    AndroidHandleBoundLocalPathAccess

internal actual fun platformCanonicalTrustedDirectory(path: String): String =
    File(path).canonicalPath

/**
 * Android's public [Os] facade does not expose `openat(2)`. This implementation keeps the same
 * directory-handle semantics by resolving every descendant through `/proc/self/fd/<dir-fd>`.
 * The proc entry is owned by the already-open descriptor, so renaming or replacing the original
 * pathname cannot redirect a later child operation.
 */
private object AndroidHandleBoundLocalPathAccess : HandleBoundLocalPathAccess {
    override fun openRead(destination: ContainedDestination): Result<HandleBoundLocalReadHandle> = runCatching {
        val parent = openParent(destination)
        try {
            val opened = openRelative(parent.fd, parent.leaf, READ_FILE_FLAGS)
            try {
                requireRegularFile(opened)
                AndroidReadHandle(opened, Os.fstat(opened.descriptor).st_size)
            } catch (error: Throwable) {
                opened.close()
                throw error
            }
        } finally {
            parent.close()
        }
    }

    override fun fileInfo(destination: ContainedDestination): Result<FileSimpleInfo> = runCatching {
        val parent = openParent(destination)
        try {
            openRelative(parent.fd, parent.leaf, METADATA_FLAGS).use { opened ->
                buildInfo(destination.targetPath, parent.leaf, Os.fstat(opened.descriptor))
            }
        } finally {
            parent.close()
        }
    }

    override fun list(destination: ContainedDestination): Result<List<FileSimpleInfo>> = runCatching {
        openTargetDirectory(destination).use { directory ->
            val results = ArrayList<FileSimpleInfo>()
            directoryEntryNames(
                directory = directory,
                maxEntries = NetworkSecurityDefaults.networkWork.maxParsedItems,
            ).forEach { name ->
                openRelative(directory, name, METADATA_FLAGS).use { child ->
                    results += buildInfo(
                        path = joinAndroidDisplayPath(destination.targetPath, name),
                        name = name,
                        stat = Os.fstat(child.descriptor),
                    )
                }
            }
            results
        }
    }

    override fun exists(destination: ContainedDestination): Result<Boolean> = runCatching {
        val parent = try {
            openParent(destination)
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.ENOENT) return@runCatching false
            throw error
        }
        try {
            try {
                openRelative(parent.fd, parent.leaf, METADATA_FLAGS).use { opened ->
                    rejectUnsupportedType(Os.fstat(opened.descriptor))
                }
                true
            } catch (error: ErrnoException) {
                if (error.errno == OsConstants.ENOENT) false else throw error
            }
        } finally {
            parent.close()
        }
    }

    override fun createDirectories(destination: ContainedDestination): Result<Boolean> = runCatching {
        val segments = validatedAndroidSegments(destination)
        var current = openRoot(destination.authorizedRoot)
        try {
            segments.forEach { segment ->
                val child = try {
                    openRelative(current, segment, READ_DIRECTORY_FLAGS)
                } catch (error: ErrnoException) {
                    if (error.errno != OsConstants.ENOENT) throw error
                    try {
                        Os.mkdir(current.childPath(segment), DIRECTORY_MODE)
                    } catch (mkdirError: ErrnoException) {
                        if (mkdirError.errno != OsConstants.EEXIST) throw mkdirError
                    }
                    openRelative(current, segment, READ_DIRECTORY_FLAGS)
                }
                current.close()
                current = child
            }
            true
        } finally {
            current.close()
        }
    }

    override fun createFile(destination: ContainedDestination): Result<Boolean> = runCatching {
        val parent = openParent(destination)
        try {
            openWritableRelative(
                parent = parent.fd,
                name = parent.leaf,
                existingFlags = WRITE_FILE_FLAGS,
                createFlags = CREATE_WRITE_FILE_FLAGS,
            ).use { opened ->
                Os.ftruncate(opened.descriptor, 0L)
                Os.fsync(opened.descriptor)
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
            openWritableRelative(
                parent = parent.fd,
                name = parent.leaf,
                existingFlags = READ_WRITE_FILE_FLAGS,
                createFlags = CREATE_READ_WRITE_FILE_FLAGS,
            ).use { opened ->
                Os.ftruncate(opened.descriptor, fileSize)
                writeFully(opened, data, offset)
                Os.fsync(opened.descriptor)
            }
            true
        } finally {
            parent.close()
        }
    }

    override fun deleteFile(destination: ContainedDestination): Result<Boolean> = runCatching {
        val parent = openParent(destination)
        try {
            removeRelative(parent.fd, parent.leaf, missingIsSuccess = true)
            true
        } finally {
            parent.close()
        }
    }

    override fun deleteDirectory(destination: ContainedDestination): Result<Boolean> = runCatching {
        val parent = openParent(destination)
        try {
            openRelative(parent.fd, parent.leaf, READ_DIRECTORY_FLAGS).use { target ->
                deleteDirectoryContents(target, depth = 0, budget = AndroidDeleteBudget())
            }
            removeRelative(parent.fd, parent.leaf, missingIsSuccess = false)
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
            val sourcePath = sourceParent.fd.childPath(sourceParent.leaf)
            val destinationPath = destinationParent.fd.childPath(destinationParent.leaf)
            if (replaceExisting) {
                Os.rename(sourcePath, destinationPath)
            } else {
                moveRegularFileWithoutReplacement(
                    sourceParent = sourceParent.fd,
                    sourceName = sourceParent.leaf,
                    destinationParent = destinationParent.fd,
                    destinationName = destinationParent.leaf,
                )
            }
            true
        } finally {
            destinationParent.close()
            sourceParent.close()
        }
    }

    private fun moveRegularFileWithoutReplacement(
        sourceParent: AndroidOwnedFd,
        sourceName: String,
        destinationParent: AndroidOwnedFd,
        destinationName: String,
    ) {
        val sourcePath = sourceParent.childPath(sourceName)
        val destinationPath = destinationParent.childPath(destinationName)
        val sourceIdentity = Os.lstat(sourcePath)
        requireRegularStat(sourceIdentity)
        try {
            Os.link(sourcePath, destinationPath)
        } catch (error: ErrnoException) {
            if (
                error.errno == OsConstants.EPERM ||
                error.errno == OsConstants.EACCES ||
                error.errno == OsConstants.EXDEV ||
                error.errno == OsConstants.EOPNOTSUPP ||
                error.errno == OsConstants.ENOSYS ||
                error.errno == OsConstants.EMLINK
            ) {
                copyRegularFileWithoutReplacement(
                    sourceParent = sourceParent,
                    sourceName = sourceName,
                    destinationParent = destinationParent,
                    destinationName = destinationName,
                )
                return
            }
            throw error
        }
        val linkedIdentity = try {
            Os.lstat(destinationPath).also { identity ->
                requireRegularStat(identity)
                if (identity.st_dev != sourceIdentity.st_dev || identity.st_ino != sourceIdentity.st_ino) {
                    throw SecurityBoundaryException(
                        code = "HANDLE_BOUND_MOVE_IDENTITY_CHANGED",
                        message = "Handle-bound source identity changed during exclusive publication",
                    )
                }
            }
        } catch (error: Throwable) {
            runCatching { Os.remove(destinationPath) }
            throw error
        }
        try {
            Os.remove(sourcePath)
        } catch (error: Throwable) {
            runCatching {
                val destinationIdentity = Os.lstat(destinationPath)
                if (
                    destinationIdentity.st_dev == linkedIdentity.st_dev &&
                    destinationIdentity.st_ino == linkedIdentity.st_ino
                ) {
                    Os.remove(destinationPath)
                }
            }
            throw error
        }
    }

    private fun copyRegularFileWithoutReplacement(
        sourceParent: AndroidOwnedFd,
        sourceName: String,
        destinationParent: AndroidOwnedFd,
        destinationName: String,
    ) {
        openRelative(sourceParent, sourceName, READ_FILE_FLAGS).use { source ->
            requireRegularFile(source)
            val sourceSize = Os.fstat(source.descriptor).st_size
            openRelative(
                parent = destinationParent,
                name = destinationName,
                flags = CREATE_READ_WRITE_FILE_FLAGS,
                mode = FILE_MODE,
            ).use { destination ->
                requireRegularFile(destination)
                val destinationIdentity = Os.fstat(destination.descriptor)
                try {
                    Os.fchmod(destination.descriptor, FILE_MODE)
                    Os.ftruncate(destination.descriptor, sourceSize)
                    copyFileContents(source, destination, sourceSize)
                    Os.fsync(destination.descriptor)
                    removeRelative(sourceParent, sourceName, missingIsSuccess = false)
                } catch (error: Throwable) {
                    runCatching {
                        val currentIdentity = Os.lstat(destinationParent.childPath(destinationName))
                        if (
                            currentIdentity.st_dev == destinationIdentity.st_dev &&
                            currentIdentity.st_ino == destinationIdentity.st_ino
                        ) {
                            removeRelative(destinationParent, destinationName, missingIsSuccess = true)
                        }
                    }
                    throw error
                }
            }
        }
    }

    private fun copyFileContents(
        source: AndroidOwnedFd,
        destination: AndroidOwnedFd,
        sourceSize: Long,
    ) {
        val buffer = ByteArray(SECURE_COPY_BUFFER_BYTES)
        var offset = 0L
        while (offset < sourceSize) {
            val requested = minOf(buffer.size.toLong(), sourceSize - offset).toInt()
            val read = Os.pread(source.descriptor, buffer, 0, requested, offset)
            if (read <= 0) throw IllegalStateException("Secure backup copy ended early")
            var written = 0
            while (written < read) {
                val count = Os.pwrite(
                    destination.descriptor,
                    buffer,
                    written,
                    read - written,
                    offset + written,
                )
                if (count <= 0) throw IllegalStateException("Secure backup copy write stopped")
                written += count
            }
            offset += read
        }
    }

    private fun deleteDirectoryContents(
        directory: AndroidOwnedFd,
        depth: Int,
        budget: AndroidDeleteBudget,
    ) {
        budget.checkDepth(depth)
        directoryEntryNames(
            directory = directory,
            maxEntries = NetworkSecurityDefaults.traversal.maxEntries,
        ).forEach { name ->
            budget.admit(name)
            val childDirectory = try {
                openRelative(directory, name, READ_DIRECTORY_FLAGS)
            } catch (error: ErrnoException) {
                when (error.errno) {
                    OsConstants.ENOENT -> return@forEach
                    OsConstants.ENOTDIR, OsConstants.ELOOP -> null
                    else -> throw error
                }
            }
            if (childDirectory != null) {
                childDirectory.use { child -> deleteDirectoryContents(child, depth + 1, budget) }
            }
            removeRelative(directory, name, missingIsSuccess = true)
        }
    }

    private fun openTargetDirectory(destination: ContainedDestination): AndroidOwnedFd {
        val parent = openParent(destination)
        return try {
            openRelative(parent.fd, parent.leaf, READ_DIRECTORY_FLAGS)
        } finally {
            parent.close()
        }
    }

    private fun openParent(destination: ContainedDestination): AndroidOpenParent {
        val segments = validatedAndroidSegments(destination)
        var current = openRoot(destination.authorizedRoot)
        try {
            segments.dropLast(1).forEach { segment ->
                val child = openRelative(current, segment, READ_DIRECTORY_FLAGS)
                current.close()
                current = child
            }
            return AndroidOpenParent(current, segments.last())
        } catch (error: Throwable) {
            current.close()
            throw error
        }
    }

    private fun openRoot(root: String): AndroidOwnedFd {
        val canonical = File(root).canonicalFile
        if (!canonical.isAbsolute) {
            throw SecurityBoundaryException("INVALID_AUTHORIZED_ROOT", "Authorized root must be absolute")
        }
        var current = openOwned("/", TRAVERSE_DIRECTORY_FLAGS)
        try {
            canonical.path.split('/').filter { it.isNotEmpty() }.forEach { component ->
                validateAndroidLeaf(component)
                val child = openRelative(current, component, TRAVERSE_DIRECTORY_FLAGS)
                current.close()
                current = child
            }
            return current
        } catch (error: Throwable) {
            current.close()
            throw error
        }
    }

    private fun openWritableRelative(
        parent: AndroidOwnedFd,
        name: String,
        existingFlags: Int,
        createFlags: Int,
    ): AndroidOwnedFd {
        val opened = try {
            openRelative(parent, name, existingFlags)
        } catch (error: ErrnoException) {
            if (error.errno != OsConstants.ENOENT) throw error
            openRelative(parent, name, createFlags, FILE_MODE).also { created ->
                try {
                    Os.fchmod(created.descriptor, FILE_MODE)
                } catch (chmodError: Throwable) {
                    created.close()
                    throw chmodError
                }
            }
        }
        try {
            requireRegularFile(opened)
            return opened
        } catch (error: Throwable) {
            opened.close()
            throw error
        }
    }

    private fun writeFully(opened: AndroidOwnedFd, data: ByteArray, offset: Long) {
        var written = 0
        while (written < data.size) {
            val count = Os.pwrite(
                opened.descriptor,
                data,
                written,
                data.size - written,
                offset + written,
            )
            if (count <= 0) throw IllegalStateException("pwrite returned zero")
            written += count
        }
    }
}

private class AndroidReadHandle(
    private val opened: AndroidOwnedFd,
    override val size: Long,
) : HandleBoundLocalReadHandle {
    private val closed = AtomicBoolean(false)

    override fun read(offset: Long, length: Int): Result<ByteArray> = runCatching {
        if (closed.get()) throw IllegalStateException("Secure read handle is closed")
        if (offset < 0L || length < 0 || offset > size || length.toLong() > size - offset) {
            throw IllegalArgumentException("Secure read range exceeds file size")
        }
        val bytes = ByteArray(length)
        var total = 0
        while (total < length) {
            val count = Os.pread(
                opened.descriptor,
                bytes,
                total,
                length - total,
                offset + total,
            )
            if (count < 0) throw IllegalStateException("pread returned a negative byte count")
            if (count == 0) break
            total += count
        }
        if (total == bytes.size) bytes else bytes.copyOf(total)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) opened.close()
    }
}

private class AndroidOwnedFd(
    private val parcel: ParcelFileDescriptor,
) : Closeable {
    val descriptor get() = parcel.fileDescriptor
    val number get() = parcel.fd

    fun childPath(name: String): String {
        validateAndroidLeaf(name)
        return "/proc/self/fd/$number/$name"
    }

    fun procPath(): String = "/proc/self/fd/$number"

    override fun close() = parcel.close()
}

private data class AndroidOpenParent(
    val fd: AndroidOwnedFd,
    val leaf: String,
) : Closeable {
    override fun close() = fd.close()
}

private class AndroidDeleteBudget {
    private val configured = NetworkSecurityDefaults.traversal
    private val startedAt = System.nanoTime()
    private var entries = 0
    private var pathBytes = 0L

    fun checkDepth(depth: Int) {
        if (depth > configured.maxDepth) throw failure("depth")
        checkDuration()
    }

    fun admit(name: String) {
        entries += 1
        pathBytes += name.encodeToByteArray().size
        if (entries > configured.maxEntries || pathBytes > configured.maxAggregatePathBytes) {
            throw failure("entries")
        }
        checkDuration()
    }

    private fun checkDuration() {
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
        if (elapsedMs > configured.maxDurationMs) throw failure("duration")
    }

    private fun failure(kind: String) = SecurityBoundaryException(
        code = "TRAVERSAL_BUDGET",
        message = "Handle-bound recursive delete exceeded its $kind budget",
    )
}

private fun openOwned(path: String, flags: Int, mode: Int = 0): AndroidOwnedFd {
    val descriptor = Os.open(path, flags, mode)
    return try {
        AndroidOwnedFd(ParcelFileDescriptor.dup(descriptor))
    } finally {
        Os.close(descriptor)
    }
}

private fun openRelative(
    parent: AndroidOwnedFd,
    name: String,
    flags: Int,
    mode: Int = 0,
): AndroidOwnedFd = openOwned(parent.childPath(name), flags, mode)

private fun directoryEntryNames(directory: AndroidOwnedFd, maxEntries: Int): List<String> {
    return Files.newDirectoryStream(Paths.get(directory.procPath())).use { entries ->
        buildList {
            entries.forEach { entry ->
                if (size >= maxEntries) {
                    throw SecurityBoundaryException(
                        code = "DIRECTORY_ENTRY_LIMIT",
                        message = "Handle-bound directory listing exceeded the configured entry limit",
                    )
                }
                val name = entry.fileName.toString()
                validateAndroidLeaf(name)
                add(name)
            }
        }
    }
}

private fun removeRelative(parent: AndroidOwnedFd, name: String, missingIsSuccess: Boolean) {
    try {
        Os.remove(parent.childPath(name))
    } catch (error: ErrnoException) {
        if (!missingIsSuccess || error.errno != OsConstants.ENOENT) throw error
    }
}

private fun requireRegularFile(opened: AndroidOwnedFd) =
    requireRegularStat(Os.fstat(opened.descriptor))

private fun requireRegularStat(stat: StructStat) {
    if (!OsConstants.S_ISREG(stat.st_mode)) {
        throw SecurityBoundaryException(
            code = "UNSUPPORTED_LOCAL_FILE_TYPE",
            message = "Handle-bound file access requires a regular file",
        )
    }
}

private fun rejectUnsupportedType(stat: StructStat) {
    if (!OsConstants.S_ISREG(stat.st_mode) && !OsConstants.S_ISDIR(stat.st_mode)) {
        throw SecurityBoundaryException(
            code = "UNSUPPORTED_LOCAL_FILE_TYPE",
            message = "Handle-bound local access rejects symbolic links and special files",
        )
    }
}

private fun buildInfo(path: String, name: String, stat: StructStat): FileSimpleInfo {
    rejectUnsupportedType(stat)
    val isDirectory = OsConstants.S_ISDIR(stat.st_mode)
    return FileSimpleInfo(
        name = name,
        description = "",
        isDirectory = isDirectory,
        isHidden = name.startsWith('.'),
        path = path,
        mineType = "",
        size = if (isDirectory) 0L else stat.st_size,
        createdDate = stat.st_ctim.toEpochMillis(),
        updatedDate = stat.st_mtim.toEpochMillis(),
    )
}

private fun StructTimespec.toEpochMillis(): Long =
    tv_sec * 1_000L + tv_nsec / 1_000_000L

private fun validatedAndroidSegments(destination: ContainedDestination): List<String> {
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
    segments.forEach(::validateAndroidLeaf)
    return segments
}

private fun validateAndroidLeaf(name: String) {
    if (
        name.isBlank() ||
        name == "." ||
        name == ".." ||
        name.contains('/') ||
        name.contains('\\') ||
        name.contains('\u0000')
    ) {
        throw SecurityBoundaryException("INVALID_RELATIVE_PATH", "Invalid handle-bound path segment")
    }
}

private fun joinAndroidDisplayPath(parent: String, name: String): String = when {
    parent.endsWith('/') || parent.endsWith('\\') -> parent + name
    parent.contains('\\') && !parent.contains('/') -> "$parent\\$name"
    else -> "$parent/$name"
}

private const val O_DIRECTORY = 0x00010000
private const val O_PATH = 0x00200000
private const val FILE_MODE = 384
private const val DIRECTORY_MODE = 448
private const val SECURE_COPY_BUFFER_BYTES = 64 * 1024

private val READ_DIRECTORY_FLAGS =
    OsConstants.O_RDONLY or O_DIRECTORY or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC
private val TRAVERSE_DIRECTORY_FLAGS =
    O_PATH or O_DIRECTORY or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC
private val METADATA_FLAGS =
    O_PATH or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC
private val READ_FILE_FLAGS =
    OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC or OsConstants.O_NONBLOCK
private val WRITE_FILE_FLAGS =
    OsConstants.O_WRONLY or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC or OsConstants.O_NONBLOCK
private val READ_WRITE_FILE_FLAGS =
    OsConstants.O_RDWR or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC or OsConstants.O_NONBLOCK
private val CREATE_WRITE_FILE_FLAGS =
    WRITE_FILE_FLAGS or OsConstants.O_CREAT or OsConstants.O_EXCL
private val CREATE_READ_WRITE_FILE_FLAGS =
    READ_WRITE_FILE_FLAGS or OsConstants.O_CREAT or OsConstants.O_EXCL
