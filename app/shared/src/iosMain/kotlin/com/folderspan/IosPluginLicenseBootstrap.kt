package com.folderspan

import com.folderspan.service.security.IosEd25519KeyStoreBridge

object IosPluginLicenseBootstrap {
    fun initialize(publicKey: (String) -> String?, signature: (String, String) -> String?) {
        IosEd25519KeyStoreBridge.configure(publicKey, signature)
        initializeIosPluginRuntimeLifecycle()
    }
}
