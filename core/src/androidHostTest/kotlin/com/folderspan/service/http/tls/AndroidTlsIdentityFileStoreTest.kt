package com.folderspan.service.http.tls

import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalPathApi::class)
class AndroidTlsIdentityFileStoreTest {
    @Test
    fun writesAndReadsIdentityThroughAtomicFileReplacement() {
        val directory = Files.createTempDirectory("folderspan-android-tls-store-test")
        try {
            val store = createStore(directory.toFile())
            val firstPayload = "first-pkcs12-payload".encodeToByteArray()
            val secondPayload = "second-pkcs12-payload".encodeToByteArray()

            store.writeIdentityPayload(firstPayload)
            assertContentEquals(firstPayload, store.readIdentityPayload())

            store.writeIdentityPayload(secondPayload)

            val files = directory.toFile().listFiles().orEmpty()
            assertEquals(1, files.size)
            assertEquals(store.identityFileName(), files.single().name)
            assertFalse(files.single().name.contains("identity", ignoreCase = true))
            assertFalse(files.single().name.contains("tls", ignoreCase = true))
            assertContentEquals(secondPayload, store.readIdentityPayload())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun ignoresAnIncompleteTemporaryFileFromAnInterruptedWrite() {
        val directory = Files.createTempDirectory("folderspan-android-tls-interrupted-write-test")
        try {
            val store = createStore(directory.toFile())
            val payload = "persisted-pkcs12-payload".encodeToByteArray()
            store.writeIdentityPayload(payload)
            directory.resolve(".${store.identityFileName()}.interrupted.tmp")
                .toFile()
                .writeBytes(byteArrayOf(1, 2, 3))

            assertContentEquals(payload, store.readIdentityPayload())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun persistedPkcs12KeepsFingerprintAcrossUncachedReloads() {
        val directory = Files.createTempDirectory("folderspan-android-tls-restart-test")
        try {
            val firstStore = createStore(directory.toFile())
            val firstIdentity = DeviceTlsIdentity.loadOrCreateUncached(firstStore)

            val secondStore = createStore(directory.toFile())
            val secondIdentity = DeviceTlsIdentity.loadOrCreateUncached(secondStore)

            assertTrue(firstIdentity.fingerprintSha256.matches(Regex("[0-9A-F]{64}")))
            assertEquals(firstIdentity.fingerprintSha256, secondIdentity.fingerprintSha256)
            assertEquals(1, directory.toFile().listFiles().orEmpty().size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun copiedIdentityCannotBeDecryptedWithAnotherInstallationKey() {
        val sourceDirectory = Files.createTempDirectory("folderspan-android-tls-source-test")
        val targetDirectory = Files.createTempDirectory("folderspan-android-tls-target-test")
        try {
            val sourceStore = createStore(sourceDirectory.toFile(), "source-installation-key")
            val targetStore = createStore(targetDirectory.toFile(), "target-installation-key")
            sourceStore.writeIdentityPayload("source-pkcs12-payload".encodeToByteArray())
            val encrypted = sourceDirectory.resolve(sourceStore.identityFileName()).toFile().readBytes()
            targetDirectory.resolve(targetStore.identityFileName()).toFile().writeBytes(encrypted)

            assertFailsWith<IOException> {
                targetStore.readIdentityPayload()
            }
        } finally {
            sourceDirectory.deleteRecursively()
            targetDirectory.deleteRecursively()
        }
    }

    @Test
    fun legacyIdentityFileIsRemovedBeforeIdentityRotation() {
        val directory = Files.createTempDirectory("folderspan-android-tls-legacy-test")
        try {
            val legacyFile = directory.resolve("legacy.fmi").toFile()
            legacyFile.writeBytes(byteArrayOf(1, 2, 3))
            val store = createStore(directory.toFile())

            assertNull(store.readIdentityPayload())
            assertFalse(legacyFile.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun createStore(
        directory: java.io.File,
        keyMaterial: String = "test-device-key-material",
    ): AndroidTlsIdentityFileStore {
        return AndroidTlsIdentityFileStore(
            directory = directory,
            cipher = TestAesGcmTlsIdentitySegmentCipher(keyMaterial.encodeToByteArray()),
            random = AndroidDeterministicStorageRandom(),
        )
    }
}

private class TestAesGcmTlsIdentitySegmentCipher(
    keyMaterial: ByteArray,
) : TlsIdentitySegmentCipher {
    override val ivSize: Int = 12
    private val key = SecretKeySpec(
        MessageDigest.getInstance("SHA-256").digest(keyMaterial),
        "AES",
    )

    override fun encrypt(plain: ByteArray, iv: ByteArray): ByteArray {
        return crypt(Cipher.ENCRYPT_MODE, plain, iv)
    }

    override fun decrypt(encrypted: ByteArray, iv: ByteArray): ByteArray {
        return crypt(Cipher.DECRYPT_MODE, encrypted, iv)
    }

    private fun crypt(mode: Int, data: ByteArray, iv: ByteArray): ByteArray {
        require(iv.size == ivSize)
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, key, GCMParameterSpec(128, iv))
            doFinal(data)
        }
    }
}

private class AndroidDeterministicStorageRandom : TlsIdentityStorageRandom {
    private var intValue = 0
    private var byteValue = 0

    override fun nextInt(until: Int): Int {
        return intValue++.mod(until)
    }

    override fun nextBytes(size: Int): ByteArray {
        return ByteArray(size) {
            byteValue = (byteValue + 1) and 0xFF
            byteValue.toByte()
        }
    }
}
