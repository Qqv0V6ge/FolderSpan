package com.folderspan.service.webui

import kotlinx.coroutines.await
import kotlin.js.Promise

@JsModule("./folderspan-webui-login.mjs")
@JsNonModule
private external object LoginStorage {
    fun read(): Promise<String?>
    fun save(secret: String): Promise<Unit>
    fun clear(): Promise<Unit>
    fun listenLogout(onLogout: () -> Unit): () -> Unit
}

actual object WebUiRememberedLogin {
    actual suspend fun read(): String? = loginStorageOperation { LoginStorage.read().await() }
    actual suspend fun save(secret: String) = loginStorageOperation { LoginStorage.save(secret).await() }
    actual suspend fun clear() = loginStorageOperation { LoginStorage.clear().await() }
    actual fun listenLogout(onLogout: () -> Unit): () -> Unit = LoginStorage.listenLogout(onLogout)
}
