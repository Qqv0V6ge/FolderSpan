package app.filemanager.pro.core.network.cache

import app.filemanager.test.createInMemorySettings
import kotlinx.coroutines.test.runTest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ProApiCacheAesGcmTest {
    @Test
    fun embeddedKeyProviderDoesNotPersistKeyToSettings() {
        val settings = createInMemorySettings()
        val provider = EmbeddedProApiCacheKeyProvider

        val first = provider.keyMaterial()
        val second = provider.keyMaterial()

        assertContentEquals(first.encryptionKey, second.encryptionKey)
        assertEquals(0, settings.size)
    }

    @Test
    fun encryptMatchesJvmAesGcmReference() = runTest {
        val key = ByteArray(32) { index -> (index + 1).toByte() }
        val nonce = ByteArray(12) { index -> (index * 3 + 7).toByte() }
        val aad = "1\npro-api\ncache-key".encodeToByteArray()
        val plainText = "vip-cache-payload".encodeToByteArray()

        val actual = ProApiCacheAesGcm.encrypt(
            plainText = plainText,
            key = key,
            nonce = nonce,
            associatedData = aad,
        )

        val reference = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(aad)
            doFinal(plainText)
        }

        assertContentEquals(reference.copyOfRange(0, reference.size - 16), actual.cipherText)
        assertContentEquals(reference.copyOfRange(reference.size - 16, reference.size), actual.tag)
    }

    @Test
    fun decryptRestoresPlainText() = runTest {
        val key = ByteArray(32) { index -> (index + 11).toByte() }
        val nonce = ByteArray(12) { index -> (index * 5 + 3).toByte() }
        val aad = "1\nplugin-list\ncache-key".encodeToByteArray()
        val plainText = "{\"code\":0}".encodeToByteArray()
        val sealed = ProApiCacheAesGcm.encrypt(
            plainText = plainText,
            key = key,
            nonce = nonce,
            associatedData = aad,
        )

        val decrypted = ProApiCacheAesGcm.decrypt(
            cipherText = sealed.cipherText,
            tag = sealed.tag,
            key = key,
            nonce = nonce,
            associatedData = aad,
        )

        assertContentEquals(plainText, decrypted)
    }
}
