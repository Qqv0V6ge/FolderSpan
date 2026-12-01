package com.folderspan.service.network

import com.folderspan.settings.restrictOwnerOnly
import okio.Path
import okio.Path.Companion.toPath
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions

internal actual object StorageContentFileProtection {
    actual fun restrictOwnerOnly(path: Path, directory: Boolean) {
        val value = Paths.get(path.toString())
        check(if (directory) Files.isDirectory(value, LinkOption.NOFOLLOW_LINKS)
            else Files.isRegularFile(value, LinkOption.NOFOLLOW_LINKS)) { "Content private path type changed" }
        restrictOwnerOnly(value, directory)
    }

    actual fun atomicMove(source: Path, target: Path) {
        check(source.parent == target.parent) { "Authenticated publication requires a sibling temporary file" }
        check(fileIdentity(source) != null) { "Authenticated publication source changed" }
        Files.move(Paths.get(source.toString()), Paths.get(target.toString()),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    actual fun linkWithoutReplacing(source: Path, target: Path): Boolean {
        check(source.parent == target.parent && fileIdentity(source) != null)
        return try {
            Files.createLink(Paths.get(target.toString()), Paths.get(source.toString()))
            true
        } catch (_: FileAlreadyExistsException) {
            false
        }
    }

    actual fun fileIdentity(path: Path): String? {
        val value = Paths.get(path.toString())
        if (!Files.isRegularFile(value, LinkOption.NOFOLLOW_LINKS)) return null
        val key = Files.readAttributes(value, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).fileKey()
        return checkNotNull(key?.toString() ?: platformStorageContentFileIdentity(value)) {
            "Content cache file identity is unavailable"
        }
    }

    actual fun directoryIdentity(path: Path, includeCreationTime: Boolean): String? {
        val value = Paths.get(path.toString())
        val attributes = Files.readAttributes(value, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!attributes.isDirectory) return null
        val key = attributes.fileKey()?.toString() ?: platformStorageContentFileIdentity(value) ?: return null
        return if (includeCreationTime) "$key:${attributes.creationTime()}" else key
    }

    actual fun createPrivateTempFile(parent: Path, prefix: String): Path {
        val directory = Paths.get(parent.toString())
        val file = if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.createTempFile(directory, prefix, ".part", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } else Files.createTempFile(directory, prefix, ".part")
        return try {
            restrictOwnerOnly(file, directory = false)
            file.toString().toPath()
        } catch (error: Throwable) {
            Files.deleteIfExists(file)
            throw error
        }
    }

    actual fun createPrivateDirectory(path: Path) {
        val directory = Paths.get(path.toString())
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
        } else Files.createDirectories(directory)
        check(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) { "Content cache ownership changed" }
        restrictOwnerOnly(directory, directory = true)
    }

    actual fun normalizedAbsolutePath(path: String): Path = Paths.get(path).toAbsolutePath().normalize().toString().toPath()
}

internal expect fun platformStorageContentFileIdentity(path: java.nio.file.Path): String?
