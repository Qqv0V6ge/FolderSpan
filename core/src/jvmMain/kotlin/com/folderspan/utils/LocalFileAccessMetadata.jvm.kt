package com.folderspan.utils

import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.DosFileAttributeView
import java.nio.file.attribute.FileOwnerAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.UserDefinedFileAttributeView

private const val MAX_COPIED_USER_ATTRIBUTES = 64
private const val MAX_COPIED_USER_ATTRIBUTE_BYTES = 256 * 1024

internal actual fun copyLocalFileAccessMetadata(
    sourcePath: String,
    targetPath: String,
): Result<Unit> = runCatching {
    val source = Paths.get(sourcePath)
    val target = Paths.get(targetPath)
    require(!Files.isSymbolicLink(source) && !Files.isSymbolicLink(target)) {
        "拒绝从符号链接复制文件访问元数据"
    }

    val noFollow = arrayOf(LinkOption.NOFOLLOW_LINKS)
    val sourceBasic = Files.getFileAttributeView(source, BasicFileAttributeView::class.java, *noFollow)
        .readAttributes()
    Files.getFileAttributeView(target, BasicFileAttributeView::class.java, *noFollow)
        .setTimes(sourceBasic.lastModifiedTime(), sourceBasic.lastAccessTime(), sourceBasic.creationTime())

    val sourcePosix = Files.getFileAttributeView(source, PosixFileAttributeView::class.java, *noFollow)
    val targetPosix = Files.getFileAttributeView(target, PosixFileAttributeView::class.java, *noFollow)
    if (sourcePosix != null && targetPosix != null) {
        val attributes = sourcePosix.readAttributes()
        targetPosix.setPermissions(attributes.permissions())
        targetPosix.setGroup(attributes.group())
        targetPosix.owner = attributes.owner()
    } else {
        val sourceOwner = Files.getFileAttributeView(source, FileOwnerAttributeView::class.java, *noFollow)
        val targetOwner = Files.getFileAttributeView(target, FileOwnerAttributeView::class.java, *noFollow)
        if (sourceOwner != null && targetOwner != null) {
            targetOwner.owner = sourceOwner.owner
        }
    }

    val sourceAcl = Files.getFileAttributeView(source, AclFileAttributeView::class.java, *noFollow)
    val targetAcl = Files.getFileAttributeView(target, AclFileAttributeView::class.java, *noFollow)
    if (sourceAcl != null && targetAcl != null) {
        targetAcl.acl = sourceAcl.acl
    }

    val sourceDos = Files.getFileAttributeView(source, DosFileAttributeView::class.java, *noFollow)
    val targetDos = Files.getFileAttributeView(target, DosFileAttributeView::class.java, *noFollow)
    if (sourceDos != null && targetDos != null) {
        val attributes = sourceDos.readAttributes()
        targetDos.setArchive(attributes.isArchive)
        targetDos.setHidden(attributes.isHidden)
        targetDos.setReadOnly(attributes.isReadOnly)
        targetDos.setSystem(attributes.isSystem)
    }

    val sourceUser = Files.getFileAttributeView(source, UserDefinedFileAttributeView::class.java, *noFollow)
    val targetUser = Files.getFileAttributeView(target, UserDefinedFileAttributeView::class.java, *noFollow)
    if (sourceUser != null && targetUser != null) {
        val names = sourceUser.list()
        require(names.size <= MAX_COPIED_USER_ATTRIBUTES) { "文件扩展属性数量超过安全限制" }
        var copiedBytes = 0
        for (name in names) {
            val size = sourceUser.size(name)
            require(size >= 0 && size <= MAX_COPIED_USER_ATTRIBUTE_BYTES - copiedBytes) {
                "文件扩展属性大小超过安全限制"
            }
            val buffer = ByteBuffer.allocate(size)
            sourceUser.read(name, buffer)
            buffer.flip()
            targetUser.write(name, buffer)
            copiedBytes += size
        }
    }
}
