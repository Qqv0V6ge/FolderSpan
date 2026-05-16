package app.filemanager.service.http.tls

import app.filemanager.createSettings
import platform.Foundation.NSUUID

actual object DeviceTlsIdentity {
    private const val FINGERPRINT_KEY = "deviceTlsIdentity.placeholderFingerprintSha256.v1"

    actual fun loadOrCreate(): DeviceTlsIdentityInfo {
        val settings = createSettings()
        val existing = settings.getString(FINGERPRINT_KEY, "")
        if (existing.isNotBlank()) return DeviceTlsIdentityInfo(normalizeTlsFingerprintSha256(existing))

        val generated = (NSUUID().UUIDString + NSUUID().UUIDString)
            .replace("-", "")
            .padEnd(64, '0')
            .take(64)
            .uppercase()
        settings.putString(FINGERPRINT_KEY, generated)
        return DeviceTlsIdentityInfo(generated)
    }
}

