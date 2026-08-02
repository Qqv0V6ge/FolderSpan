package com.folderspan.utils

import com.folderspan.service.http.tls.IosTlsIdentityWrappingKeyStore
import com.russhwolf.settings.Settings
import kotlin.io.encoding.Base64

private val iosCredentialEncryptionKey: String by lazy {
    Base64.encode(
        IosTlsIdentityWrappingKeyStore(
            service = "com.folderspan.security",
            account = "local-credential-encryption-key.v2",
        ).getOrCreateKey(),
    )
}

internal actual fun platformCredentialEncryptionKey(settings: Settings): String =
    iosCredentialEncryptionKey
