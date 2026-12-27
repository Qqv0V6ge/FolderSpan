package com.folderspan.ui.screen.plugin

/** Invoked directly by the host confirmation gesture. A handoff does not imply delivery. */
internal expect object PluginSystemShare {
    val textSupported: Boolean
    val fileSupported: Boolean
    suspend fun shareText(text: String): String
    suspend fun shareFile(name: String, bytes: ByteArray): String
}
