package app.filemanager.utils

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.exception.AuthorityException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlin.time.Clock

object WebInMemoryFileStore {
    private const val ROOT_PATH = "/"

    private sealed interface Node {
        val name: String
        var createdAt: Long
        var updatedAt: Long
    }

    private data class DirectoryNode(
        override val name: String,
        override var createdAt: Long,
        override var updatedAt: Long,
        val children: MutableMap<String, Node> = mutableMapOf(),
    ) : Node

    private data class FileNode(
        override val name: String,
        override var createdAt: Long,
        override var updatedAt: Long,
        var size: Long,
        var mineType: String,
    ) : Node

    private val root = DirectoryNode(name = "", createdAt = now(), updatedAt = now())

    fun list(path: String): Result<List<FileSimpleInfo>> {
        val normalized = normalizePath(path)
        val node = getNode(normalized) ?: return Result.failure(AuthorityException("该目录并不存在"))
        if (node !is DirectoryNode) {
            return Result.failure(AuthorityException("该目录并不存在"))
        }
        val children = node.children.values.map { child ->
            toSimpleInfo(child, joinPath(normalized, child.name))
        }
        return Result.success(children)
    }

    fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> = flow {
        val normalized = normalizePath(path)
        val node = getNode(normalized)
        if (node == null) {
            emit(Result.failure(AuthorityException("该目录并不存在")))
            return@flow
        }
        if (node is FileNode) {
            emit(Result.success(listOf(toSimpleInfo(node, normalized))))
            return@flow
        }
        val dir = node as DirectoryNode
        emit(Result.success(dir.children.values.map { child ->
            toSimpleInfo(child, joinPath(normalized, child.name))
        }))
        for (child in dir.children.values) {
            if (child is DirectoryNode) {
                traverse(joinPath(normalized, child.name)).collect { item ->  emit(item) }
            }
        }
    }

    fun exists(path: String): Boolean = getNode(normalizePath(path)) != null

    fun ensureDirectory(path: String) {
        val normalized = normalizePath(path)
        if (normalized == ROOT_PATH) return
        val segments = normalized.trim('/').split('/').filter { item ->  item.isNotBlank() }
        var current = root
        for (segment in segments) {
            val existing = current.children[segment]
            val next = if (existing is DirectoryNode) {
                existing
            } else {
                val created = DirectoryNode(segment, now(), now())
                current.children[segment] = created
                created
            }
            current = next
        }
        current.updatedAt = now()
    }

    fun deleteDirectory(path: String) {
        val normalized = normalizePath(path)
        if (normalized == ROOT_PATH) {
            root.children.clear()
            root.updatedAt = now()
            return
        }
        val (parentPath, name) = splitPath(normalized)
        val parent = parentPath?.let { item ->  getNode(item) } as? DirectoryNode ?: return
        parent.children.remove(name)
        parent.updatedAt = now()
    }

    fun putFile(basePath: String, relativePath: String, size: Long, lastModified: Long?) {
        val normalizedBase = normalizePath(basePath)
        val normalizedRelative = normalizeRelativePath(relativePath)
        if (normalizedRelative.isEmpty()) return
        val fullPath = joinPath(normalizedBase, normalizedRelative)
        val (parentPath, name) = splitPath(fullPath)
        val parent = parentPath?.let { item ->  getOrCreateDirectory(item) } ?: root
        parent.children.remove(name)
        val timestamp = lastModified ?: now()
        parent.children[name] = FileNode(
            name = name,
            createdAt = timestamp,
            updatedAt = timestamp,
            size = size,
            mineType = mineTypeFromName(name),
        )
        parent.updatedAt = now()
    }

    fun overwriteDirectory(basePath: String, relativePath: String) {
        val normalizedBase = normalizePath(basePath)
        val normalizedRelative = normalizeRelativePath(relativePath)
        if (normalizedRelative.isEmpty()) return
        val fullPath = joinPath(normalizedBase, normalizedRelative)
        removeEntry(fullPath)
        ensureDirectory(fullPath)
    }

    private fun removeEntry(path: String) {
        val (parentPath, name) = splitPath(path)
        val parent = parentPath?.let { item ->  getNode(item) } as? DirectoryNode ?: return
        parent.children.remove(name)
    }

    private fun getNode(path: String): Node? {
        val normalized = normalizePath(path)
        if (normalized == ROOT_PATH) return root
        val segments = normalized.trim('/').split('/').filter { item ->  item.isNotBlank() }
        var current: DirectoryNode = root
        for ((index, segment) in segments.withIndex()) {
            val child = current.children[segment] ?: return null
            if (index == segments.lastIndex) return child
            if (child !is DirectoryNode) return null
            current = child
        }
        return null
    }

    private fun getOrCreateDirectory(path: String): DirectoryNode {
        val normalized = normalizePath(path)
        if (normalized == ROOT_PATH) return root
        val segments = normalized.trim('/').split('/').filter { item ->  item.isNotBlank() }
        var current = root
        for (segment in segments) {
            val existing = current.children[segment]
            val next = if (existing is DirectoryNode) {
                existing
            } else {
                val created = DirectoryNode(segment, now(), now())
                current.children[segment] = created
                created
            }
            current = next
        }
        current.updatedAt = now()
        return current
    }

    private fun toSimpleInfo(node: Node, path: String): FileSimpleInfo {
        val isHidden = node.name.startsWith(".")
        return when (node) {
            is DirectoryNode -> FileSimpleInfo(
                name = node.name,
                description = "",
                isDirectory = true,
                isHidden = isHidden,
                path = path,
                mineType = "",
                size = node.children.size.toLong(),
                createdDate = node.createdAt,
                updatedDate = node.updatedAt,
                protocol = FileProtocol.Local,
                protocolId = "",
            )
            is FileNode -> FileSimpleInfo(
                name = node.name,
                description = "",
                isDirectory = false,
                isHidden = isHidden,
                path = path,
                mineType = node.mineType,
                size = node.size,
                createdDate = node.createdAt,
                updatedDate = node.updatedAt,
                protocol = FileProtocol.Local,
                protocolId = "",
            )
        }
    }

    private fun normalizePath(path: String): String {
        val trimmed = path.trim().replace('\\', '/')
        if (trimmed.isEmpty() || trimmed == ROOT_PATH) return ROOT_PATH
        var normalized = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        normalized = normalized.replace(Regex("/{2,}"), "/")
        if (normalized.length > 1 && normalized.endsWith("/")) {
            normalized = normalized.dropLast(1)
        }
        return normalized
    }

    private fun normalizeRelativePath(path: String): String {
        val trimmed = path.trim().replace('\\', '/')
        if (trimmed.isEmpty()) return ""
        var normalized = trimmed.trimStart('/')
        normalized = normalized.replace(Regex("/{2,}"), "/")
        if (normalized.length > 1 && normalized.endsWith("/")) {
            normalized = normalized.dropLast(1)
        }
        return normalized
    }

    private fun joinPath(parent: String, child: String): String {
        val normalizedParent = normalizePath(parent)
        val normalizedChild = normalizeRelativePath(child)
        if (normalizedChild.isEmpty()) return normalizedParent
        return if (normalizedParent == ROOT_PATH) "/$normalizedChild" else "$normalizedParent/$normalizedChild"
    }

    private fun splitPath(path: String): Pair<String?, String> {
        val normalized = normalizePath(path)
        if (normalized == ROOT_PATH) return null to ""
        val trimmed = normalized.removePrefix("/")
        val lastSlash = trimmed.lastIndexOf('/')
        return if (lastSlash == -1) {
            ROOT_PATH to trimmed
        } else {
            "/${trimmed.substring(0, lastSlash)}" to trimmed.substring(lastSlash + 1)
        }
    }

    private fun mineTypeFromName(name: String): String {
        val dotIndex = name.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == name.length - 1) return ""
        return name.substring(dotIndex).lowercase()
    }

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()
}
