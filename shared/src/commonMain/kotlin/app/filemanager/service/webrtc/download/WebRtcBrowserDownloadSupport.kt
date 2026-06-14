package app.filemanager.service.webrtc.download

import app.filemanager.service.webrtc.controller.core.IncomingFileChunkWriter
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

interface WebRtcBrowserDownloadProvider {
    fun isSecureContext(): Boolean

    fun locationProtocol(): String

    fun openCertificateTrustPage(url: String): Boolean

    fun createFileWriter(fileName: String, mimeType: String?): IncomingFileChunkWriter?

    suspend fun createZipSession(fileName: String, rootName: String, fileCount: Int): WebRtcBrowserZipSession?
}

object WebRtcBrowserDownloadRegistry {
    private var provider: WebRtcBrowserDownloadProvider? = null

    fun install(provider: WebRtcBrowserDownloadProvider) {
        this.provider = provider
    }

    fun createFileWriter(fileName: String, mimeType: String?): IncomingFileChunkWriter? =
        provider?.createFileWriter(fileName, mimeType)

    fun isSecureContext(): Boolean =
        provider?.isSecureContext() == true

    fun locationProtocol(): String =
        provider?.locationProtocol().orEmpty()

    fun openCertificateTrustPage(url: String): Boolean =
        provider?.openCertificateTrustPage(url) == true

    suspend fun createZipSession(fileName: String, rootName: String, fileCount: Int): WebRtcBrowserZipSession? =
        provider?.createZipSession(fileName, rootName, fileCount)
}

interface WebRtcBrowserZipSession {
    suspend fun registerDirectory(relativePath: String): Result<Boolean>

    suspend fun beginFile(relativePath: String): Result<Boolean>

    suspend fun writeFileChunk(fileKey: String, bytes: ByteArray, isLast: Boolean): Result<Boolean>

    suspend fun finalize(): Result<Boolean>

    fun abort(reason: String)
}

internal fun webRtcBrowserZipExpectedEntryCount(directoryCount: Int, fileCount: Int): Int =
    (directoryCount + fileCount + 1).coerceAtLeast(1)

internal fun isAllowedWebRtcBrowserDownloadContext(
    protocol: String,
    hostname: String,
    isSecureContext: Boolean,
): Boolean {
    if (!isSecureContext) return false
    val normalizedProtocol = protocol.trim().lowercase()
    if (normalizedProtocol == "https:") return true
    return normalizedProtocol == "http:" && hostname.isLocalBrowserDownloadHost()
}

private fun String.isLocalBrowserDownloadHost(): Boolean {
    val normalized = trim().trim('[', ']').lowercase()
    return normalized == "localhost" ||
        normalized == "127.0.0.1" ||
        normalized == "::1" ||
        normalized.endsWith(".localhost")
}

class WebRtcBrowserZipFileWriter(
    private val session: WebRtcBrowserZipSession,
    private val relativePath: String,
) : IncomingFileChunkWriter {
    private val pendingChunks = mutableMapOf<Long, ByteArray>()
    private var nextOffset = 0L
    private var begun = false
    private var completed = false

    override suspend fun writeChunk(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> {
        if (completed) return Result.success(true)
        if (!begun) {
            val beginResult = session.beginFile(relativePath)
            if (beginResult.isFailure || !beginResult.getOrDefault(false)) return beginResult
            begun = true
        }
        if (offset < nextOffset) {
            return Result.success(true)
        }
        pendingChunks[offset] = data.copyOf()
        return flushAvailable(fileSize)
    }

    override suspend fun commit(path: String, fileSize: Long): Result<Boolean> {
        if (completed) return Result.success(true)
        if (!begun) {
            val beginResult = session.beginFile(relativePath)
            if (beginResult.isFailure || !beginResult.getOrDefault(false)) return beginResult
            begun = true
        }
        val flushResult = flushAvailable(fileSize)
        if (flushResult.isFailure || !flushResult.getOrDefault(false)) return flushResult
        if (nextOffset < fileSize) {
            return Result.failure(IllegalStateException("ZIP 文件分片缺失: $relativePath"))
        }
        completed = true
        return session.writeFileChunk(
            fileKey = relativePath,
            bytes = ByteArray(0),
            isLast = true,
        )
    }

    override fun cleanup(path: String) {
        pendingChunks.clear()
    }

    private suspend fun flushAvailable(fileSize: Long): Result<Boolean> {
        while (true) {
            val bytes = pendingChunks.remove(nextOffset) ?: return Result.success(true)
            nextOffset += bytes.size.toLong()
            val isLast = nextOffset >= fileSize
            val result = session.writeFileChunk(
                fileKey = relativePath,
                bytes = bytes,
                isLast = isLast,
            )
            if (result.isFailure || !result.getOrDefault(false)) {
                return result
            }
            if (isLast) {
                completed = true
                pendingChunks.clear()
                return Result.success(true)
            }
        }
    }
}

@OptIn(ExperimentalEncodingApi::class)
internal fun encodeWebRtcBrowserDownloadBase64(bytes: ByteArray): String =
    if (bytes.isEmpty()) "" else Base64.encode(bytes)
