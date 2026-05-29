package app.filemanager.service.http.client

import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.service.data.SerializableResult
import app.filemanager.service.data.toResult
import app.filemanager.service.http.crypto.HTTP_ENCRYPTED_PAYLOAD_HEADER
import app.filemanager.service.http.crypto.HTTP_ENCRYPTED_PAYLOAD_VERSION
import app.filemanager.service.http.crypto.decryptHttpBody
import app.filemanager.service.http.crypto.encryptHttpBody
import app.filemanager.utils.ProtoBufCodec
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*

internal fun HttpRequestBuilder.setFileManagerRequestBody(
    body: ByteArray,
    encrypted: Boolean,
) {
    if (encrypted) {
        header(HTTP_ENCRYPTED_PAYLOAD_HEADER, HTTP_ENCRYPTED_PAYLOAD_VERSION)
        setBody(encryptHttpBody(body))
    } else {
        setBody(body)
    }
}

internal fun Headers.isFileManagerEncryptedPayload(): Boolean {
    return this[HTTP_ENCRYPTED_PAYLOAD_HEADER] == HTTP_ENCRYPTED_PAYLOAD_VERSION
}

internal fun Headers.isNotFileManagerEncryptedPayload(): Boolean {
    return !isFileManagerEncryptedPayload()
}

internal fun decryptHttpBodyIfNeeded(headers: Headers, body: ByteArray): ByteArray {
    return if (headers.isFileManagerEncryptedPayload()) decryptHttpBody(body) else body
}

internal suspend fun HttpResponse.fileManagerBodyBytes(): ByteArray {
    return decryptHttpBodyIfNeeded(headers, body())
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
        ProtoBufCodec.decode<SerializableResult<Boolean>>(bodyBytes)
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
        ProtoBufCodec.decode<SerializableResult<T>>(bodyBytes)
    }.getOrNull()
    if (wrapped != null && wrapped.looksLikeHttpResult()) {
        return wrapped.toResult()
    }
    return runCatching { ProtoBufCodec.decode<T>(bodyBytes) }
}

internal inline fun <reified T> decodeHttpSuccessBody(bodyBytes: ByteArray): T =
    decodeHttpResultBody<T>(bodyBytes).getOrThrow()

internal fun SerializableResult<*>.looksLikeHttpResult(): Boolean {
    return hasData || data.isNotEmpty() || errorMessage != null || errorType != null
}

internal suspend fun readHttpResponseException(response: HttpResponse): Exception {
    val bytes = response.fileManagerBodyBytes()
    return httpExceptionFromBody(response.status, bytes)
}

internal suspend fun throwHttpResponseException(response: HttpResponse): Nothing {
    throw readHttpResponseException(response)
}
