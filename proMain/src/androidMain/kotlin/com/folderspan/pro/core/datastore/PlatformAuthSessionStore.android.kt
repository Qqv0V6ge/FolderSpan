package com.folderspan.pro.core.datastore

import com.russhwolf.settings.Settings

actual fun createPlatformAuthSessionStore(settings: Settings): AuthSessionStore =
    ProtectedAuthSessionStore(
        secureSettings = settings,
        rememberedEmailSettings = settings,
    )
