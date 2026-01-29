package app.filemanager.signaling

import java.io.FileInputStream
import java.security.KeyStore

internal data class KeyStoreBundle(
    val keyStore: KeyStore,
    val keyAlias: String,
    val keyStorePassword: CharArray,
    val privateKeyPassword: CharArray
)

internal fun loadKeyStoreBundle(tls: TlsConfig): KeyStoreBundle {
    val keyStoreType = when {
        tls.keystorePath.toString().endsWith(".p12", ignoreCase = true) -> "PKCS12"
        tls.keystorePath.toString().endsWith(".pfx", ignoreCase = true) -> "PKCS12"
        else -> "JKS"
    }
    val keyStore = KeyStore.getInstance(keyStoreType)
    val keyStorePassword = tls.keystorePassword.toCharArray()
    val privateKeyPassword = (tls.privateKeyPassword ?: tls.keystorePassword).toCharArray()

    FileInputStream(tls.keystorePath.toFile()).use { stream ->
        keyStore.load(stream, keyStorePassword)
    }

    val alias = keyStore.aliases().toList().firstOrNull()
        ?: throw IllegalStateException("No key alias found in keystore")

    return KeyStoreBundle(
        keyStore = keyStore,
        keyAlias = alias,
        keyStorePassword = keyStorePassword,
        privateKeyPassword = privateKeyPassword
    )
}
