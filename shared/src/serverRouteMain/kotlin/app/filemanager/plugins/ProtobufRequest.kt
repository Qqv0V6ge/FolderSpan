package app.filemanager.plugins

import app.filemanager.exception.ParameterErrorException
import app.filemanager.service.data.SerializableResult
import app.filemanager.utils.LogKit
import app.filemanager.utils.ProtoBufCodec
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.application.hooks.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import kotlinx.coroutines.CancellationException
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
            throw CancellationException("不支持的 Content-Type，已终止请求")
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
suspend inline fun <reified T> ApplicationCall.receiveProtobuf(): T {
    val requestBody = receive<ByteArray>()
    val decoded: T = ProtoBufCodec.decode(requestBody)
    return decoded
}

@OptIn(ExperimentalSerializationApi::class)
suspend inline fun <reified T> ApplicationCall.respondProtobuf(value: T) {
    val responseBytes = ProtoBufCodec.encode(value)
    respondBytes(responseBytes, ContentType.Application.ProtoBuf)
}

suspend fun ApplicationCall.respondProtobufFailure(
    status: HttpStatusCode,
    exception: Throwable,
) {
    val responseBytes = ProtoBufCodec.encode(SerializableResult.failure<Unit>(exception))
    respondBytes(responseBytes, ContentType.Application.ProtoBuf, status)
}
