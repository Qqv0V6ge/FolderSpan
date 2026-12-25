package com.folderspan

import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.settings.AesGcmSettingsSecretVault
import com.folderspan.settings.MemoryStringSecretVault
import com.folderspan.settings.RuntimeScopedSettings
import com.folderspan.settings.SensitiveSettings
import com.folderspan.settings.StringSecretVault
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.SettingsUtils.KEY_DEVICE_ID
import com.russhwolf.settings.Settings
import korlibs.crypto.sha256

internal fun browserRuntimeSettings(storage: Settings): Settings {
    val origin = WebUiAttachment.target?.origin ?: "unselected"
    val host = WebUiAttachment.authenticatedHost
    val id = host?.deviceId?.takeIf { value ->
        value.isNotBlank() && value.all { it in '!'..'~' }
    }
    val generation = WebUiAttachment.sessionGeneration
    // Never import a browser identity or its credentials into an authenticated host.
    val scope = if (host != null && id != null) {
        val identity = "${origin.length}:$origin:${id.length}:$id:${host.fingerprint}"
        "host:" + identity.encodeToByteArray().sha256().hexLower
    } else "pending:$origin"
    val plain = RuntimeScopedSettings(storage, scope)
    if (id != null && plain.size == 0) {
        importLegacyDisplayPreferences(RuntimeScopedSettings(storage, origin), plain)
    }
    val secrets = if (id == null) MemoryStringSecretVault() else AesGcmSettingsSecretVault(plain)
    val vault = object : StringSecretVault {
        private fun active() = generation == WebUiAttachment.sessionGeneration &&
            host === WebUiAttachment.authenticatedHost

        override fun get(key: String): String? = when {
            !active() -> null
            key == KEY_DEVICE_ID -> id
            else -> secrets.get(key)
        }

        override fun keys(): Set<String> = when {
            !active() -> emptySet()
            id == null -> secrets.keys() - KEY_DEVICE_ID
            else -> secrets.keys() + KEY_DEVICE_ID
        }

        override fun contains(key: String) = get(key) != null
        override fun put(key: String, value: String) {
            if (active() && key != KEY_DEVICE_ID) secrets.put(key, value)
        }

        override fun remove(key: String) {
            if (active() && key != KEY_DEVICE_ID) secrets.remove(key)
        }

        override fun clear() {
            if (active()) secrets.clear()
        }
    }
    return SensitiveSettings(plain, vault).also(::removeLegacyStoredDeviceName)
}

// An origin can be reassigned. Keep its vault untouched and never replay settings after a reset.
private fun importLegacyDisplayPreferences(legacy: Settings, destination: Settings) {
    val imported = "settings.web.displayPreferencesImported"
    if (legacy.hasKey(imported) || legacy.size == 0) return
    with(SettingsUtils) {
        legacy.getStringOrNull(KEY_APPEARANCE_LANGUAGE)
            ?.takeIf { it in listOf("System", "English", "SimplifiedChinese") }
            ?.let { destination.putString(KEY_APPEARANCE_LANGUAGE, it) }
        legacy.getStringOrNull(KEY_APPEARANCE_THEME_MODE)
            ?.takeIf { it in listOf("System", "Light", "Dark") }
            ?.let { destination.putString(KEY_APPEARANCE_THEME_MODE, it) }
        legacy.getStringOrNull(KEY_APPEARANCE_CUSTOM_PRIMARY)
            ?.takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) }
            ?.let { destination.putString(KEY_APPEARANCE_CUSTOM_PRIMARY, it) }
        for (key in listOf(
            KEY_APPEARANCE_DYNAMIC_COLOR, KEY_APPEARANCE_CUSTOM_COLOR_ENABLED,
            KEY_FILE_VIEW_GRID, KEY_FILE_FILTER_SHOW_HIDDEN,
            KEY_DRAWER_EXPAND_BOOKMARK, KEY_DRAWER_EXPAND_DEVICE, KEY_DRAWER_EXPAND_SHARE,
            KEY_DRAWER_EXPAND_NETWORK, KEY_DRAWER_EXPAND_SYNC, KEY_DRAWER_SHOW_DEVICE,
            KEY_DRAWER_SHOW_NETWORK, KEY_DRAWER_SHOW_SYNC,
            KEY_EDITOR_SHOW_LINE_NUMBERS, KEY_EDITOR_AUTOMATIC_WRAP,
        )) {
            legacy.getBooleanOrNull(key)?.let { destination.putBoolean(key, it) }
        }
    }
    legacy.putBoolean(imported, true)
}
