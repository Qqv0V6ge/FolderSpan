package com.folderspan.ui.screen.plugin

internal actual object PluginSystemShare {
    actual val textSupported = false
    actual val fileSupported = false
    actual suspend fun shareText(text: String): String = "unsupported"
    actual suspend fun shareFile(name: String, bytes: ByteArray): String = "unsupported"
}
