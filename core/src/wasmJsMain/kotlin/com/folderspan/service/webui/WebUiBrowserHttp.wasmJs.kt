@file:OptIn(ExperimentalWasmJsInterop::class)

package com.folderspan.service.webui

import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.browser.window
import kotlin.js.ExperimentalWasmJsInterop

actual object WebUiBrowserHttp {
    private val client = HttpClient(Js) {
        expectSuccess = false
        followRedirects = false
        engine {
            configureRequest {
                redirect = "error".toJsString()
                credentials = "omit".toJsString()
            }
        }
    }

    actual suspend fun exchange(
        method: String,
        path: String,
        headers: Map<String, String>,
        body: ByteArray?,
        contentType: String?,
    ): WebUiHttpExchange {
        val response = client.request(path) {
            this.method = HttpMethod.parse(method)
            headers.forEach { (name, value) -> header(name, value) }
            if (contentType != null) {
                contentType(ContentType.parse(contentType))
            }
            if (body != null) {
                setBody(body)
            }
        }
        return WebUiHttpExchange(
            status = response.status.value,
            headers = response.headers.entries().associate { entry ->
                entry.key.lowercase() to (entry.value.firstOrNull().orEmpty())
            },
            body = response.bodyAsBytes(),
        )
    }

    actual fun selectedTarget(): String? = runCatching {
        window.sessionStorage.getItem("folderspan.webui.target")
    }.getOrNull()

    actual fun selectTargetAndReload(address: String) {
        window.sessionStorage.setItem("folderspan.webui.target", address)
        window.location.reload()
    }

    actual fun origin(): String = window.location.origin

    actual fun isPlainHttp(): Boolean =
        window.location.protocol.equals("http:", ignoreCase = true)

    actual suspend fun probeBootstrap(): Boolean {
        val response = runCatching {
            exchange(method = "GET", path = WEB_UI_BOOTSTRAP_PATH)
        }.getOrNull() ?: return false
        if (response.status != 200) return false
        val text = response.body.decodeToString()
        return text.contains("\"mode\"") && text.contains("attached")
    }
}
