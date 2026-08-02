package com.folderspan.pro.core.datastore

import com.russhwolf.settings.ExperimentalSettingsImplementation
import com.russhwolf.settings.KeychainSettings
import com.russhwolf.settings.Settings

@OptIn(ExperimentalSettingsImplementation::class)
actual fun createPlatformAuthSessionStore(settings: Settings): AuthSessionStore =
    createIosAuthSessionStore(
        rememberedEmailSettings = settings,
        keychainService = IOS_AUTH_SESSION_KEYCHAIN_SERVICE,
    )

@OptIn(ExperimentalSettingsImplementation::class)
internal fun createIosAuthSessionStore(
    rememberedEmailSettings: Settings,
    keychainService: String,
): AuthSessionStore {
    purgeInsecurePersistedAuthSettings(rememberedEmailSettings)
    val store = ProtectedAuthSessionStore(
        secureSettings = KeychainSettings(keychainService),
        rememberedEmailSettings = rememberedEmailSettings,
    )
    return store
}

private const val IOS_AUTH_SESSION_KEYCHAIN_SERVICE = "com.folderspan.auth-session.v1"
