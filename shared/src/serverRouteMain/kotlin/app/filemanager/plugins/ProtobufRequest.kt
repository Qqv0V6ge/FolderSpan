package app.filemanager.plugins

import app.filemanager.exception.ParameterErrorException
import app.filemanager.service.data.SerializableResult
import app.filemanager.utils.CryptoProtoBuf
import app.filemanager.utils.LogKit
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.application.hooks.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import kotlinx.serialization.ExperimentalSerializationApi

val ProtobufRequest = createRouteScopedPlugin("ProtobufRequest") {
    on(CallSetup) { call ->
        val contentType = call.request.contentType()
        val isRawFileWrite = call.request.path() == "/api/files/write-bytes" &&
            contentType.match(ContentType.Application.OctetStream)
        if (!contentType.match(ContentType.Application.ProtoBuf) && !isRawFileWrite) {
            LogKit.w("不支持的 Content-Type: $contentType")
            call.respondProtobufFailure(
                HttpStatusCode.UnsupportedMediaType,
                ParameterErrorException("Content-Type must be application/x-protobuf")
            )
            return@on
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
suspend inline fun <reified T> ApplicationCall.receiveProtobuf(): T {
    val requestBody = receive<ByteArray>()
    val decoded: T = CryptoProtoBuf.decode(requestBody)
    return decoded
}

@OptIn(ExperimentalSerializationApi::class)
suspend inline fun <reified T> ApplicationCall.respondProtobuf(value: T) {
    val responseBytes = CryptoProtoBuf.encode(value)
    respondBytes(responseBytes, ContentType.Application.ProtoBuf)
}

suspend fun ApplicationCall.respondProtobufFailure(
    status: HttpStatusCode,
    exception: Throwable,
) {
    val responseBytes = CryptoProtoBuf.encode(SerializableResult.failure<Unit>(exception))
    respondBytes(responseBytes, ContentType.Application.ProtoBuf, status)
}
