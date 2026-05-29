package app.filemanager.service.http.crypto

import app.filemanager.test.createInMemorySettings
import app.filemanager.utils.SettingsUtils
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HttpEncryptedPayloadTest {
    @Test
    fun httpBodyEncryptionRoundTrips() {
        SettingsUtils.init(createInMemorySettings(SettingsUtils.KEY_CRYPTO_KEY to "test-http-key"))
        val plain = "protobuf-bytes".encodeToByteArray()

        val encrypted = encryptHttpBody(plain)

        assertContentEquals(plain, decryptHttpBody(encrypted))
    }

    @Test
    fun httpHeaderEncryptionRoundTrips() {
        SettingsUtils.init(createInMemorySettings(SettingsUtils.KEY_CRYPTO_KEY to "test-http-key"))
        val plain = "Bearer token-value"

        val encrypted = encryptHttpHeaderValue(plain)

        assertEquals(plain, decryptHttpHeaderValue(encrypted))
    }

    @Test
    fun damagedHttpBodyPayloadFails() {
        SettingsUtils.init(createInMemorySettings(SettingsUtils.KEY_CRYPTO_KEY to "test-http-key"))

        assertFailsWith<Exception> {
            decryptHttpBody(byteArrayOf(1, 2, 3, 4))
        }
    }
}
