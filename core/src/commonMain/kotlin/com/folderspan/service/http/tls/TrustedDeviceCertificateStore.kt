package com.folderspan.service.http.tls

import com.folderspan.createSettings
import korlibs.crypto.SHA256

object TrustedDeviceCertificateStore {
    private const val HASHED_KEY_PREFIX = "trustedTlsFp2."

    fun save(deviceId: String, fingerprint: String) {
        val normalized = normalizeTlsFingerprintSha256(fingerprint)
        if (deviceId.isBlank() || normalized.isBlank()) return
        createSettings().putString(settingsKey(deviceId), normalized)
    }

    fun verify(deviceId: String, fingerprint: String): Boolean {
        val expected = expectedFingerprint(deviceId)
        return expected.isNotBlank() && expected == normalizeTlsFingerprintSha256(fingerprint)
    }

    fun has(deviceId: String): Boolean {
        return expectedFingerprint(deviceId).isNotBlank()
    }

    fun remove(deviceId: String) {
        if (deviceId.isBlank()) return
        createSettings().remove(settingsKey(deviceId))
    }

    fun expectedFingerprint(deviceId: String): String {
        if (deviceId.isBlank()) return ""
        val settings = createSettings()
        val current = settings.getString(settingsKey(deviceId), "")
        return normalizeTlsFingerprintSha256(current)
    }

    internal fun settingsKey(deviceId: String): String {
        val digest = SHA256().apply { update(deviceId.encodeToByteArray()) }.digest().hexLower
        return HASHED_KEY_PREFIX + digest
    }

}
