package com.folderspan.service.http.tls

import com.folderspan.test.createInMemorySettings
import com.folderspan.utils.SettingsUtils
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrustedDeviceCertificateStoreTest {
    @Test
    fun settingsKeyStaysShortForLongDeviceId() {
        val longDeviceId = "sphPp8b5mtG8zodD8OaJtRGWjNAFDiWOW9baQ1LfBsrFCkEwYTYhAa20YyFbYcK0"

        val key = TrustedDeviceCertificateStore.settingsKey(longDeviceId)

        assertTrue(key.length <= 80)
        assertTrue(key.startsWith("trustedTlsFp2."))
        assertEquals(64, key.removePrefix("trustedTlsFp2.").length)
    }

    @Test
    fun settingsKeyIsStable() {
        val deviceId = "device-1"

        assertEquals(
            TrustedDeviceCertificateStore.settingsKey(deviceId),
            TrustedDeviceCertificateStore.settingsKey(deviceId)
        )
    }

    @Test
    fun removeClearsSavedFingerprint() {
        SettingsUtils.init(createInMemorySettings())
        val deviceId = "device-1"
        val fingerprint = "AA:BB:CC"
        TrustedDeviceCertificateStore.save(deviceId, fingerprint)

        TrustedDeviceCertificateStore.remove(deviceId)

        assertFalse(TrustedDeviceCertificateStore.has(deviceId))
        assertFalse(TrustedDeviceCertificateStore.verify(deviceId, fingerprint))
    }

    @Test
    fun oldFingerprintKeysAreNotAccepted() {
        val settings = createInMemorySettings()
        SettingsUtils.init(settings)
        val deviceId = "device-old-key"
        settings.putString("trustedDeviceTlsFingerprintSha256.$deviceId", "AA:BB:CC")
        settings.putString("trustedTlsFp.29C07A8479B7E723", "AA:BB:CC")

        assertFalse(TrustedDeviceCertificateStore.has(deviceId))
        assertFalse(TrustedDeviceCertificateStore.verify(deviceId, "AA:BB:CC"))
    }
}
