@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.folderspan.service.webui

import kotlinx.coroutines.await
import kotlin.js.JsAny
import kotlin.js.JsModule
import kotlin.js.JsString
import kotlin.js.Promise

@JsModule("./folderspan-webui-login.mjs")
private external object LoginStorage {
    fun read(): Promise<JsString?>
    fun save(secret: String): Promise<JsAny?>
    fun clear(): Promise<JsAny?>
    fun listenLogout(onLogout: () -> Unit): () -> Unit
}

actual object WebUiRememberedLogin {
    actual suspend fun read(): String? = loginStorageOperation { LoginStorage.read().await<JsString?>()?.toString() }

    actual suspend fun save(secret: String) {
        loginStorageOperation { LoginStorage.save(secret).await<JsAny?>() }
    }

    actual suspend fun clear() {
        loginStorageOperation { LoginStorage.clear().await<JsAny?>() }
    }

    actual fun listenLogout(onLogout: () -> Unit): () -> Unit = LoginStorage.listenLogout(onLogout)
}
