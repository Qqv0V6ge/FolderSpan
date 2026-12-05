package com.folderspan.service.security

import kotlinx.coroutines.flow.MutableStateFlow

/** CryptoKit is Swift-only. The app installs its native Keychain implementation before opening shared UI. */
object IosEd25519KeyStoreBridge {
    private data class Provider(val publicKey: (String) -> String?, val signature: (String, String) -> String?)
    private val provider = MutableStateFlow<Provider?>(null)
    fun configure(publicKey: (String) -> String?, signature: (String, String) -> String?) {
        provider.value = Provider(publicKey, signature)
    }
    fun publicKey(scope: String): String = checkNotNull(provider.value?.publicKey?.invoke(scope)) { "iOS 付费插件设备密钥不可用" }
    fun signature(scope: String, message: String): String = checkNotNull(provider.value?.signature?.invoke(scope, message)) { "iOS 付费插件设备证明不可用" }
}
