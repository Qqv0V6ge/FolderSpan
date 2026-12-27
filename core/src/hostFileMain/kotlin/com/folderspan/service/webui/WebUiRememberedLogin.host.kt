package com.folderspan.service.webui

actual object WebUiRememberedLogin {
    actual suspend fun read(): String? = null
    actual suspend fun save(secret: String) = Unit
    actual suspend fun clear() = Unit
    actual fun listenLogout(onLogout: () -> Unit): () -> Unit = {}
}
