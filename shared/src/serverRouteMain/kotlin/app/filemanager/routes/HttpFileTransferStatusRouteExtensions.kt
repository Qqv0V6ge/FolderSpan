package app.filemanager.routes

import app.filemanager.service.http.transfer.HttpFileTransferStatusHeaders
import app.filemanager.service.http.transfer.HttpFileTransferStatusProvider
import io.ktor.server.application.ApplicationCall

suspend fun ApplicationCall.appendHttpFileTransferStatusHeaders() {
    HttpFileTransferStatusHeaders.encode(HttpFileTransferStatusProvider.snapshot()).forEach { (name, value) ->
        response.headers.append(name, value)
    }
}
