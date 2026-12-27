package com.folderspan.di

import kotlinx.serialization.json.JsonObject

internal actual object PluginNativeMedia {
    actual suspend fun call(method: String, args: JsonObject): String? = "unsupported"
}
