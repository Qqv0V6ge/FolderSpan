package com.folderspan.service.http.client

import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.data.toResult
import com.folderspan.service.network.readBoundedBytes
import com.folderspan.utils.ProtoBufCodec
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.HttpStatusCode

internal fun HttpRequestBuilder.setFolderSpanRequestBody(
    body: ByteArray,
    encrypted: Boolean,
) {
    setBody(body)
}

internal suspend fun HttpResponse.folderSpanBodyBytes(
    maxBytes: Long = NetworkSecurityDefaults.networkWork.maxResponseBytes,
): ByteArray {
    return readBoundedBytes(maxBytes).bytes
}

internal fun httpStatusException(
    status: HttpStatusCode,
    message: String,
): Exception {
    val resolvedMessage = message.ifBlank { "HTTP ${status.value} ${status.description}" }
    return when (status) {
        HttpStatusCode.BadRequest -> IllegalArgumentException(resolvedMessage)
        HttpStatusCode.Unauthorized -> AuthorityException(
            message = message.ifBlank { "无效的认证令牌" }
        )

        HttpStatusCode.Forbidden -> AuthorityException(resolvedMessage)
        HttpStatusCode.NotFound -> EmptyDataException(resolvedMessage)
        else -> Exception(resolvedMessage)
    }
}

internal fun httpExceptionFromBody(
    status: HttpStatusCode,
    bodyBytes: ByteArray,
): Exception {
    val decoded = runCatching {
        ProtoBufCodec.decode<SerializableResult>(bodyBytes)
    }.getOrNull()
    if (decoded != null && decoded.looksLikeHttpResult() && !decoded.isSuccess) {
        val exception = decoded.toResult<Boolean>().exceptionOrNull()
        if (exception is Exception) {
            return exception
        }
    }

    val text = runCatching { bodyBytes.decodeToString() }.getOrDefault("")
    return httpStatusException(status, text)
}

internal inline fun <reified T> decodeHttpResultBody(bodyBytes: ByteArray): Result<T> {
    val wrapped = runCatching {
        ProtoBufCodec.decode<SerializableResult>(bodyBytes)
    }.getOrNull()
    if (wrapped != null && wrapped.looksLikeHttpResult()) {
        return wrapped.toResult()
    }
    return runCatching { ProtoBufCodec.decode<T>(bodyBytes) }
}

internal inline fun <reified T> decodeHttpSuccessBody(bodyBytes: ByteArray): T =
    decodeHttpResultBody<T>(bodyBytes).getOrThrow()

internal fun SerializableResult.looksLikeHttpResult(): Boolean {
    return hasData || data.isNotEmpty() || errorMessage != null || errorType != null
}

internal suspend fun readHttpResponseException(response: HttpResponse): Exception {
    val bytes = response.folderSpanBodyBytes()
    return httpExceptionFromBody(response.status, bytes)
}
