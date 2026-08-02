package com.folderspan.utils

import com.russhwolf.settings.Settings
import kotlin.io.encoding.Base64

private val browserSessionCredentialEncryptionKey: String by lazy {
    Base64.encode(secureRandomBytes(32))
}

internal actual fun platformCredentialEncryptionKey(settings: Settings): String =
    browserSessionCredentialEncryptionKey
