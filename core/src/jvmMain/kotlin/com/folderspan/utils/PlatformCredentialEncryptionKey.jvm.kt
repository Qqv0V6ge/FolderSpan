package com.folderspan.utils

import com.folderspan.service.http.tls.JvmTlsIdentityInstallationKeyStore
import com.russhwolf.settings.Settings
import java.io.File
import java.util.Locale
import kotlin.io.encoding.Base64

private val desktopCredentialEncryptionKey: String by lazy {
    val keyFile = File(
        resolveFolderSpanApplicationDataDirectory(),
        "security/local-credential-encryption-key.v2",
    )
    Base64.encode(
        JvmTlsIdentityInstallationKeyStore(keyFile = keyFile).getOrCreateKey(),
    )
}

internal actual fun platformCredentialEncryptionKey(settings: Settings): String =
    desktopCredentialEncryptionKey

private fun resolveFolderSpanApplicationDataDirectory(): File {
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
    val home = PathUtils.getHomePath()
    return when {
        osName.contains("mac") -> File(home, "Library/Application Support/FolderSpan")
        osName.contains("win") -> File(System.getenv("APPDATA") ?: home, "FolderSpan")
        else -> File(home, ".local/share/FolderSpan")
    }
}
