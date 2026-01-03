package app.filemanager.plugins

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
        if (!contentType.match(ContentType.Application.ProtoBuf)) {
            LogKit.w("不支持的 Content-Type: $contentType")
            call.respond(HttpStatusCode.UnsupportedMediaType, "Content-Type must be application/x-protobuf")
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
