package com.folderspan.di

internal actual object PluginHaptics {
    actual val supported = false
    actual fun perform(kind: String): Boolean = false
}
