@file:OptIn(ExperimentalWasmJsInterop::class)

package com.folderspan

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal actual fun webQueryParameter(name: String): String? =
    js("new URLSearchParams(window.location.search).get(name)")

internal actual fun encodeWebComponent(value: String): String = js("encodeURIComponent(value)")

private fun openChannel(name: String, receive: (String) -> Unit): JsAny? =
    js("""{
        if (typeof BroadcastChannel !== 'function') return null;
        const channel = new BroadcastChannel(name);
        channel.onmessage = event => { if (typeof event.data === 'string') receive(event.data); };
        return channel;
    }""")

private fun sendChannel(channel: JsAny?, message: String): Unit = js("channel?.postMessage(message)")
private fun closeChannel(channel: JsAny?): Unit = js("channel?.close()")

internal actual class WebPluginChannel actual constructor(name: String, receive: (String) -> Unit) {
    private val channel = openChannel(name, receive)
    actual fun send(message: String) = sendChannel(channel, message)
    actual fun close() = closeChannel(channel)
}
