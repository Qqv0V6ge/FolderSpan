package com.folderspan.di

/** Platform haptic feedback for an already reviewed plugin action. */
internal expect object PluginHaptics {
    val supported: Boolean
    fun perform(kind: String): Boolean
}
