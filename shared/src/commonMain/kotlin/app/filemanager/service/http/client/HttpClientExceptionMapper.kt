package app.filemanager.service.http.client

import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.service.data.SerializableResult
import app.filemanager.service.data.toResult
import app.filemanager.utils.CryptoProtoBuf
import io.ktor.client.call.body
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode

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
        CryptoProtoBuf.decode<SerializableResult<Boolean>>(bodyBytes)
    }.getOrNull()
    if (decoded != null && !decoded.isSuccess) {
        val exception = decoded.toResult<Boolean>().exceptionOrNull()
        if (exception is Exception) {
            return exception
        }
    }

    val text = runCatching { bodyBytes.decodeToString() }.getOrDefault("")
    return httpStatusException(status, text)
}

internal suspend fun readHttpResponseException(response: HttpResponse): Exception {
    val bytes = response.body<ByteArray>()
    return httpExceptionFromBody(response.status, bytes)
}

internal suspend fun throwHttpResponseException(response: HttpResponse): Nothing {
    throw readHttpResponseException(response)
}
