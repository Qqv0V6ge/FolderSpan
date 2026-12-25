package com.folderspan

internal actual fun webQueryParameter(name: String): String? =
    js("new URLSearchParams(window.location.search).get(name)")

internal actual fun encodeWebComponent(value: String): String = js("encodeURIComponent(value)")

internal actual class WebPluginChannel actual constructor(name: String, receive: (String) -> Unit) {
    private val channel = js("typeof BroadcastChannel === 'function' ? new BroadcastChannel(name) : null")

    init {
        if (channel != null) channel.onmessage = { event: dynamic ->
            (event.data as? String)?.let(receive)
        }
    }

    actual fun send(message: String) { channel?.postMessage(message) }
    actual fun close() { channel?.close() }
}
