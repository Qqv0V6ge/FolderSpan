package app.filemanager.service.http.archive

import app.filemanager.utils.PathUtils
import app.filemanager.utils.ProtoBufCodec
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

internal const val FILE_MANAGER_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES = 1024 * 1024L
internal const val FILE_MANAGER_ARCHIVE_TARGET_BATCH_ENTRIES = 64
internal const val FILE_MANAGER_ARCHIVE_TARGET_BATCH_PAYLOAD_BYTES = 8L * 1024L * 1024L
internal const val FILE_MANAGER_ARCHIVE_MAX_ENTRIES = 512
internal const val FILE_MANAGER_ARCHIVE_MAX_PAYLOAD_BYTES = 32L * 1024L * 1024L
internal const val FILE_MANAGER_ARCHIVE_BUFFER_BYTES = 256 * 1024
internal const val FILE_MANAGER_ARCHIVE_UPLOAD_REQUEST_HEADER = "X-FileManager-Archive-Upload-Request"

internal object FileManagerArchiveEntryKind {
    const val File: Int = 1
    const val Directory: Int = 2
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class FileManagerArchiveEntryRequest(
    @ProtoNumber(1) val sourcePath: String,
    @ProtoNumber(2) val relativePath: String,
    @ProtoNumber(3) val size: Long = 0L,
    @ProtoNumber(4) val directory: Boolean = false,
    @ProtoNumber(5) val hidden: Boolean = false,
    @ProtoNumber(6) val mimeType: String = "",
    @ProtoNumber(7) val modifiedTimeMillis: Long = 0L,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class FileManagerArchiveDownloadRequest(
    @ProtoNumber(1) val entries: List<FileManagerArchiveEntryRequest>,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class FileManagerArchiveUploadRequest(
    @ProtoNumber(1) val destinationRootPath: String,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class FileManagerArchiveEntryHeader(
    @ProtoNumber(1) val relativePath: String,
    @ProtoNumber(2) val kind: Int,
    @ProtoNumber(3) val size: Long,
    @ProtoNumber(4) val modifiedTimeMillis: Long = 0L,
    @ProtoNumber(5) val hidden: Boolean = false,
    @ProtoNumber(6) val mimeType: String = "",
)

internal data class FileManagerArchiveDecodedEntry(
    val header: FileManagerArchiveEntryHeader,
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FileManagerArchiveDecodedEntry) return false
        return header == other.header && data.contentEquals(other.data)
    }

    override fun hashCode(): Int = 31 * header.hashCode() + data.contentHashCode()
}

internal data class FileManagerArchiveEntry(
    val header: FileManagerArchiveEntryHeader,
    val data: ByteArray,
) {
    companion object {
        fun directory(
            relativePath: String,
            modifiedTimeMillis: Long = 0L,
            hidden: Boolean = false,
        ): FileManagerArchiveEntry {
            val normalizedPath = FileManagerArchiveCodec.normalizeRelativePath(relativePath)
            return FileManagerArchiveEntry(
                header = FileManagerArchiveEntryHeader(
                    relativePath = normalizedPath,
                    kind = FileManagerArchiveEntryKind.Directory,
                    size = 0L,
                    modifiedTimeMillis = modifiedTimeMillis,
                    hidden = hidden,
                ),
                data = byteArrayOf(),
            )
        }

        fun file(
            relativePath: String,
            data: ByteArray,
            declaredSize: Long = data.size.toLong(),
            modifiedTimeMillis: Long = 0L,
            hidden: Boolean = false,
            mimeType: String = "",
        ): FileManagerArchiveEntry {
            val normalizedPath = FileManagerArchiveCodec.normalizeRelativePath(relativePath)
            return FileManagerArchiveEntry(
                header = FileManagerArchiveEntryHeader(
                    relativePath = normalizedPath,
                    kind = FileManagerArchiveEntryKind.File,
                    size = declaredSize,
                    modifiedTimeMillis = modifiedTimeMillis,
                    hidden = hidden,
                    mimeType = mimeType,
                ),
                data = data,
            )
        }
    }
}

internal object FileManagerArchiveCodec {
    val MAGIC: ByteArray = byteArrayOf('F'.code.toByte(), 'M'.code.toByte(), 'A'.code.toByte(), 'R'.code.toByte(), 1)

    fun normalizeRelativePath(path: String): String {
        require(!path.contains('\\')) { "归档相对路径不能包含反斜杠" }
        val normalized = path.trim().trim('/')
        require(normalized.isNotBlank()) { "归档相对路径不能为空" }
        require(!path.startsWith("/") && !path.startsWith("\\")) { "归档相对路径不能是绝对路径" }
        val parts = normalized.split('/').filter { item -> item.isNotBlank() }
        require(parts.none { item -> item == "." || item == ".." }) { "归档相对路径不能包含上级目录" }
        require(parts.joinToString("/") == normalized) { "归档相对路径无效" }
        return normalized
    }

    fun buildTargetPath(
        rootPath: String,
        relativePath: String,
        separator: String = PathUtils.getPathSeparator().ifBlank { "/" },
    ): String {
        val normalizedRelative = normalizeRelativePath(relativePath)
        val trimmedRoot = rootPath.trim()
        val normalizedRoot = trimmedRoot.trimEnd('/', '\\')
        val platformRelativePath = normalizedRelative.replace("/", separator)
        return when {
            normalizedRoot.isNotBlank() -> "$normalizedRoot$separator$platformRelativePath"
            trimmedRoot.any { char -> char == '/' || char == '\\' } -> "$separator$platformRelativePath"
            else -> platformRelativePath
        }
    }

    fun validateHeader(header: FileManagerArchiveEntryHeader) {
        normalizeRelativePath(header.relativePath)
        when (header.kind) {
            FileManagerArchiveEntryKind.File -> {
                require(header.size >= 0L) { "归档文件长度无效" }
                require(header.size <= FILE_MANAGER_ARCHIVE_MAX_PAYLOAD_BYTES) { "归档文件长度超过限制" }
            }

            FileManagerArchiveEntryKind.Directory -> {
                require(header.size == 0L) { "归档目录长度必须为 0" }
            }

            else -> throw IllegalArgumentException("归档条目类型无效")
        }
    }

    fun encodeHeader(header: FileManagerArchiveEntryHeader): ByteArray {
        validateHeader(header)
        return ProtoBufCodec.encode(header.copy(relativePath = normalizeRelativePath(header.relativePath)))
    }

    fun decodeHeader(bytes: ByteArray): FileManagerArchiveEntryHeader {
        val header = ProtoBufCodec.decode<FileManagerArchiveEntryHeader>(bytes)
        validateHeader(header)
        return header.copy(relativePath = normalizeRelativePath(header.relativePath))
    }

    fun headerLengthBytes(length: Int): ByteArray {
        require(length >= 0) { "归档头长度无效" }
        return length.toIntBytes()
    }

    fun readHeaderLength(bytes: ByteArray, offset: Int = 0): Int {
        require(offset >= 0 && offset + 4 <= bytes.size) { "归档流提前结束" }
        return bytes.readInt(offset)
    }

    fun validateDownloadRequest(request: FileManagerArchiveDownloadRequest) {
        require(request.entries.isNotEmpty()) { "归档下载条目不能为空" }
        require(request.entries.size <= FILE_MANAGER_ARCHIVE_MAX_ENTRIES) { "归档条目数量超过限制" }
        var totalBytes = 0L
        val relativePaths = mutableSetOf<String>()
        request.entries.forEach { entry ->
            require(entry.sourcePath.isNotBlank()) { "归档源路径不能为空" }
            val normalizedPath = normalizeRelativePath(entry.relativePath)
            if (!entry.directory) {
                require(relativePaths.add(normalizedPath)) { "归档文件路径重复: $normalizedPath" }
                require(entry.size >= 0L) { "归档文件长度无效" }
                require(entry.size <= FILE_MANAGER_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) { "归档文件长度超过小文件阈值" }
                totalBytes += entry.size
                require(totalBytes <= FILE_MANAGER_ARCHIVE_MAX_PAYLOAD_BYTES) { "归档总长度超过限制" }
            }
        }
    }

    fun encodeForTests(
        entries: List<FileManagerArchiveEntry>,
        validateBeforeEncode: Boolean = true,
    ): ByteArray {
        if (validateBeforeEncode) validateEntries(entries)
        val output = ArchiveByteArrayBuilder(MAGIC.size + 4)
        output.append(MAGIC)
        entries.forEach { entry ->
            val headerBytes = if (validateBeforeEncode) encodeHeader(entry.header) else ProtoBufCodec.encode(entry.header)
            output.append(headerLengthBytes(headerBytes.size))
            output.append(headerBytes)
            output.append(entry.data)
        }
        output.append(headerLengthBytes(0))
        return output.toByteArray()
    }

    fun decodeForTests(bytes: ByteArray): List<FileManagerArchiveDecodedEntry> {
        require(bytes.size >= MAGIC.size + 4) { "归档流提前结束" }
        require(bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) { "归档流魔数无效" }
        var cursor = MAGIC.size
        var totalPayloadBytes = 0L
        val paths = mutableSetOf<String>()
        val entries = mutableListOf<FileManagerArchiveDecodedEntry>()
        while (true) {
            if (cursor + 4 > bytes.size) throw IllegalArgumentException("归档流提前结束")
            val headerSize = readHeaderLength(bytes, cursor)
            cursor += 4
            if (headerSize == 0) {
                require(cursor == bytes.size) { "归档结束标记后存在多余数据" }
                return entries
            }
            require(headerSize > 0) { "归档头长度无效" }
            if (cursor + headerSize > bytes.size) throw IllegalArgumentException("归档头提前结束")
            val header = decodeHeader(
                bytes.copyOfRange(cursor, cursor + headerSize)
            )
            cursor += headerSize
            validateHeader(header)
            require(entries.size < FILE_MANAGER_ARCHIVE_MAX_ENTRIES) { "归档条目数量超过限制" }
            val normalizedPath = normalizeRelativePath(header.relativePath)
            if (header.kind == FileManagerArchiveEntryKind.File) {
                require(paths.add(normalizedPath)) { "归档文件路径重复: $normalizedPath" }
            }
            totalPayloadBytes += header.size
            require(totalPayloadBytes <= FILE_MANAGER_ARCHIVE_MAX_PAYLOAD_BYTES) { "归档总长度超过限制" }
            if (header.size > Int.MAX_VALUE.toLong()) throw IllegalArgumentException("归档文件长度超过内存解码限制")
            val size = header.size.toInt()
            if (cursor + size > bytes.size - 4) {
                throw IllegalArgumentException("归档条目长度不匹配或提前结束")
            }
            val data = if (size == 0) byteArrayOf() else bytes.copyOfRange(cursor, cursor + size)
            cursor += size
            entries += FileManagerArchiveDecodedEntry(header.copy(relativePath = normalizedPath), data)
        }
    }

    private fun validateEntries(entries: List<FileManagerArchiveEntry>) {
        require(entries.size <= FILE_MANAGER_ARCHIVE_MAX_ENTRIES) { "归档条目数量超过限制" }
        var totalPayloadBytes = 0L
        val paths = mutableSetOf<String>()
        entries.forEach { entry ->
            validateHeader(entry.header)
            val normalizedPath = normalizeRelativePath(entry.header.relativePath)
            if (entry.header.kind == FileManagerArchiveEntryKind.File) {
                require(paths.add(normalizedPath)) { "归档文件路径重复: $normalizedPath" }
                require(entry.header.size == entry.data.size.toLong()) { "归档条目长度不匹配" }
            } else {
                require(entry.data.isEmpty()) { "归档目录不能包含数据" }
            }
            totalPayloadBytes += entry.header.size
            require(totalPayloadBytes <= FILE_MANAGER_ARCHIVE_MAX_PAYLOAD_BYTES) { "归档总长度超过限制" }
        }
    }
}

private class ArchiveByteArrayBuilder(initialCapacity: Int) {
    private var buffer = ByteArray(initialCapacity.coerceAtLeast(16))
    private var size = 0

    fun append(bytes: ByteArray) {
        ensureCapacity(size + bytes.size)
        bytes.copyInto(buffer, destinationOffset = size)
        size += bytes.size
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    private fun ensureCapacity(requiredCapacity: Int) {
        if (requiredCapacity <= buffer.size) return
        var nextCapacity = buffer.size
        while (nextCapacity < requiredCapacity) {
            nextCapacity = (nextCapacity * 2).coerceAtLeast(requiredCapacity)
        }
        buffer = buffer.copyOf(nextCapacity)
    }
}

private fun Int.toIntBytes(): ByteArray = byteArrayOf(
    ((this ushr 24) and 0xFF).toByte(),
    ((this ushr 16) and 0xFF).toByte(),
    ((this ushr 8) and 0xFF).toByte(),
    (this and 0xFF).toByte(),
)

private fun ByteArray.readInt(offset: Int): Int {
    return ((this[offset].toInt() and 0xFF) shl 24) or
        ((this[offset + 1].toInt() and 0xFF) shl 16) or
        ((this[offset + 2].toInt() and 0xFF) shl 8) or
        (this[offset + 3].toInt() and 0xFF)
}
