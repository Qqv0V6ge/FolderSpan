package com.folderspan.di

import kotlinx.serialization.json.JsonObject

/** Native media handoff. A handoff never claims that a photo or scan was delivered. */
internal expect object PluginNativeMedia {
    suspend fun call(method: String, args: JsonObject): String?
}
