package app.filemanager.routes

import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.http.transfer.HttpFileTransferStatusHeaders
import app.filemanager.service.http.transfer.HttpFileTransferStatusProvider
import io.ktor.server.application.ApplicationCall

suspend fun ApplicationCall.appendHttpFileTransferStatusHeaders(
    maxChunkBytes: Int = HttpRouteClientManager.MAX_LENGTH,
) {
    HttpFileTransferStatusHeaders.encode(
        HttpFileTransferStatusProvider.snapshot(maxChunkBytes = maxChunkBytes)
    ).forEach { (name, value) ->
        response.headers.append(name, value)
    }
}
