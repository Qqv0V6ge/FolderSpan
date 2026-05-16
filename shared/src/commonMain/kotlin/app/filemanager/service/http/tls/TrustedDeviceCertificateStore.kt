package app.filemanager.service.http.tls

import app.filemanager.createSettings

object TrustedDeviceCertificateStore {
    private const val KEY_PREFIX = "trustedDeviceTlsFingerprintSha256."

    fun save(deviceId: String, fingerprint: String) {
        val normalized = normalizeTlsFingerprintSha256(fingerprint)
        if (deviceId.isBlank() || normalized.isBlank()) return
        createSettings().putString(KEY_PREFIX + deviceId, normalized)
    }

    fun verify(deviceId: String, fingerprint: String): Boolean {
        val expected = expectedFingerprint(deviceId)
        if (expected.isBlank()) return false
        return expected == normalizeTlsFingerprintSha256(fingerprint)
    }

    fun has(deviceId: String): Boolean {
        return expectedFingerprint(deviceId).isNotBlank()
    }

    fun expectedFingerprint(deviceId: String): String {
        if (deviceId.isBlank()) return ""
        return normalizeTlsFingerprintSha256(
            createSettings().getString(KEY_PREFIX + deviceId, "")
        )
    }
}

