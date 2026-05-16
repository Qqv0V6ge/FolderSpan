package app.filemanager.service.http.tls

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrustedDeviceCertificateStoreTest {
    @Test
    fun settingsKeyStaysShortForLongDeviceId() {
        val longDeviceId = "sphPp8b5mtG8zodD8OaJtRGWjNAFDiWOW9baQ1LfBsrFCkEwYTYhAa20YyFbYcK0"

        val key = TrustedDeviceCertificateStore.settingsKey(longDeviceId)

        assertTrue(key.length <= 80)
        assertTrue(key.startsWith("trustedTlsFp."))
    }

    @Test
    fun settingsKeyIsStable() {
        val deviceId = "device-1"

        assertEquals(
            TrustedDeviceCertificateStore.settingsKey(deviceId),
            TrustedDeviceCertificateStore.settingsKey(deviceId)
        )
    }
}
