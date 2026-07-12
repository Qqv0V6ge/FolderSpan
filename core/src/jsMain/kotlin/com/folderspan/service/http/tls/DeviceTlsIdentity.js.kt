package com.folderspan.service.http.tls

actual object DeviceTlsIdentity {
    actual fun loadOrCreate(): DeviceTlsIdentityInfo = DeviceTlsIdentityInfo("")
}

