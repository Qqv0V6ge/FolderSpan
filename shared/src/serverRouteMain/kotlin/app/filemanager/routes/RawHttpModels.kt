package app.filemanager.routes

data class RawHttpRequest(
    val method: String,
    val path: String,
    val protocolVersion: String = "HTTP/1.1",
    val queryParameters: Map<String, String> = emptyMap(),
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray = byteArrayOf(),
    val bodyReader: RawHttpRequestBodyReader? = null,
    val remoteHost: String? = null,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    suspend fun discardUnreadBody(): Boolean {
        val reader = bodyReader ?: return true
        return runCatching {
            reader.discard()
            true
        }.getOrDefault(false)
    }
}

interface RawHttpRequestBodyReader {
    val contentLength: Long
    val remainingBytes: Long
    suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int
    suspend fun discard()
}

internal fun RawHttpRequest.shouldKeepAliveConnection(): Boolean {
    val connectionTokens = header("connection")
        ?.split(",")
        ?.map { item -> item.trim().lowercase() }
        .orEmpty()
    if ("close" in connectionTokens) return false
    return if (protocolVersion.equals("HTTP/1.1", ignoreCase = true)) {
        true
    } else {
        "keep-alive" in connectionTokens
    }
}

data class RawHttpResponse(
    val statusCode: Int,
    val reasonPhrase: String,
    val headers: Map<String, String> = emptyMap(),
    val body: RawHttpBody = RawHttpBody.Bytes(byteArrayOf()),
) {
    companion object {
        fun bytes(
            statusCode: Int,
            headers: Map<String, String> = emptyMap(),
            body: ByteArray = byteArrayOf(),
        ): RawHttpResponse = RawHttpResponse(
            statusCode = statusCode,
            reasonPhrase = reasonPhrase(statusCode),
            headers = headers,
            body = RawHttpBody.Bytes(body)
        )

        fun stream(
            statusCode: Int,
            headers: Map<String, String> = emptyMap(),
            contentLength: Long? = null,
            writer: suspend RawHttpResponseBodyWriter.() -> Unit,
        ): RawHttpResponse = RawHttpResponse(
            statusCode = statusCode,
            reasonPhrase = reasonPhrase(statusCode),
            headers = headers,
            body = RawHttpBody.Stream(contentLength, writer)
        )
    }
}

sealed class RawHttpBody {
    data class Bytes(val bytes: ByteArray) : RawHttpBody()
    data class Stream(
        val contentLength: Long?,
        val writer: suspend RawHttpResponseBodyWriter.() -> Unit,
    ) : RawHttpBody()
}

interface RawHttpResponseBodyWriter {
    suspend fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size)
    suspend fun flush()
}
