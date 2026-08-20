package com.folderspan.service.http.tls

import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.MapSettings
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalPathApi::class)
class JvmTlsIdentityFileStoreTest {
    @Test
    fun writesAndReadsIdentityThroughAtomicFileReplacement() {
        val directory = Files.createTempDirectory("fm-tls-store-test")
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
    fun reportsCorruptIdentityFile() {
        val directory = Files.createTempDirectory("fm-tls-store-corrupt-test")
        try {
            val store = createStore(directory.toFile())
            store.writeIdentityPayload("payload".encodeToByteArray())
            directory.toFile().listFiles().orEmpty().single().writeBytes(byteArrayOf(1, 2, 3))

            assertFailsWith<IOException> {
                store.readIdentityPayload()
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun ignoresAnIncompleteTemporaryFileFromAnInterruptedWrite() {
        val directory = Files.createTempDirectory("fm-tls-interrupted-write-test")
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
    fun failedAtomicReplacementPreservesPreviousIdentity() {
        val directory = Files.createTempDirectory("fm-tls-replacement-failure-test")
        try {
            val previousPayload = "previous-pkcs12-payload".encodeToByteArray()
            val store = createStore(directory.toFile())
            store.writeIdentityPayload(previousPayload)
            val failingStore = createStore(
                directory = directory.toFile(),
                replaceIdentityFile = { _, _ -> throw IOException("simulated atomic replacement failure") }
            )

            assertFailsWith<IOException> {
                failingStore.writeIdentityPayload("replacement-pkcs12-payload".encodeToByteArray())
            }

            assertContentEquals(previousPayload, store.readIdentityPayload())
            assertEquals(1, directory.toFile().listFiles().orEmpty().size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun persistedPkcs12KeepsFingerprintAcrossUncachedReloads() {
        val directory = Files.createTempDirectory("fm-tls-restart-test")
        try {
            val settings = MapSettings()
            val firstIdentity = DeviceTlsIdentity.loadOrCreateUncached(createStore(directory.toFile()), settings)
            val secondIdentity = DeviceTlsIdentity.loadOrCreateUncached(createStore(directory.toFile()), settings)

            assertTrue(firstIdentity.fingerprintSha256.matches(Regex("[0-9A-F]{64}")))
            assertEquals(firstIdentity.fingerprintSha256, secondIdentity.fingerprintSha256)
            assertEquals(1, directory.toFile().listFiles().orEmpty().size)
            val storedPassword = settings.getStringOrNull(SettingsUtils.KEY_DEVICE_TLS_PKCS12_PASSWORD)
            assertNotNull(storedPassword)
            assertTrue(storedPassword.isNotEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun createsEntropySaltAndReloadsTheSameIdentityPayload() {
        val directory = Files.createTempDirectory("fm-tls-salt-test")
        try {
            val deviceId = "device-for-salt"
            val payload = "pkcs12-payload".encodeToByteArray()
            val opened = openJvmTlsIdentityFileStore(
                directory = directory.toFile(),
                deviceId = deviceId,
                random = JvmDeterministicStorageRandom(),
            )
            opened.writeIdentityPayload(payload)

            assertTrue(directory.resolve(TlsIdentityStorageKeyMaterial.ENTROPY_SALT_FILE).toFile().isFile)
            assertContentEquals(payload, opened.readIdentityPayload())

            val reopened = openJvmTlsIdentityFileStore(
                directory = directory.toFile(),
                deviceId = deviceId,
                random = JvmDeterministicStorageRandom(),
            )
            assertContentEquals(payload, reopened.readIdentityPayload())
            assertEquals(opened.identityFileName(), reopened.identityFileName())
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun createStore(
        directory: File,
        replaceIdentityFile: ((source: File, destination: File) -> Unit)? = null
    ): JvmTlsIdentityFileStore {
        val random = JvmDeterministicStorageRandom()
        return if (replaceIdentityFile == null) {
            JvmTlsIdentityFileStore(
                directory = directory,
                keyMaterial = "test-device-key-material",
                random = random
            )
        } else {
            JvmTlsIdentityFileStore(
                directory = directory,
                keyMaterial = "test-device-key-material",
                random = random,
                replaceIdentityFile = replaceIdentityFile
            )
        }
    }
}

private class JvmDeterministicStorageRandom(
    private val nextInts: MutableList<Int> = mutableListOf()
) : TlsIdentityStorageRandom {
    private var byteValue = 0

    override fun nextInt(until: Int): Int {
        val value = if (nextInts.isEmpty()) 0 else nextInts.removeAt(0)
        return value.mod(until)
    }

    override fun nextBytes(size: Int): ByteArray {
        return ByteArray(size) {
            byteValue = (byteValue + 1) and 0xFF
            byteValue.toByte()
        }
    }
}
