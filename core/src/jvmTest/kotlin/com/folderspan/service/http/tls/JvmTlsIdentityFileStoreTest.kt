package com.folderspan.service.http.tls

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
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
            val firstIdentity = DeviceTlsIdentity.loadOrCreateUncached(createStore(directory.toFile()))
            val secondIdentity = DeviceTlsIdentity.loadOrCreateUncached(createStore(directory.toFile()))

            assertTrue(firstIdentity.fingerprintSha256.matches(Regex("[0-9A-F]{64}")))
            assertEquals(firstIdentity.fingerprintSha256, secondIdentity.fingerprintSha256)
            assertEquals(1, directory.toFile().listFiles().orEmpty().size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun copiedIdentityCannotBeDecryptedWithAnotherInstallationKey() {
        val sourceDirectory = Files.createTempDirectory("fm-tls-source-installation-test")
        val targetDirectory = Files.createTempDirectory("fm-tls-target-installation-test")
        try {
            val sourceStore = createStore(
                directory = sourceDirectory.toFile(),
                wrappingKey = testWrappingKey(1),
            )
            val targetStore = createStore(
                directory = targetDirectory.toFile(),
                wrappingKey = testWrappingKey(101),
            )
            sourceStore.writeIdentityPayload("source-pkcs12-payload".encodeToByteArray())
            val copiedIdentity = sourceDirectory.resolve(sourceStore.identityFileName()).toFile().readBytes()
            targetDirectory.resolve(targetStore.identityFileName()).toFile().writeBytes(copiedIdentity)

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
        val directory = Files.createTempDirectory("fm-tls-legacy-identity-test")
        try {
            val legacyFile = directory.resolve("legacy-derived-name.fmi").toFile()
            legacyFile.writeBytes(byteArrayOf(1, 2, 3))
            val store = createStore(directory.toFile())

            assertNull(store.readIdentityPayload())
            assertFalse(legacyFile.exists())
            val rotatedPayload = "rotated-pkcs12-payload".encodeToByteArray()
            store.writeIdentityPayload(rotatedPayload)
            assertContentEquals(rotatedPayload, store.readIdentityPayload())
            assertEquals(
                setOf(store.identityFileName()),
                directory.toFile().listFiles().orEmpty().map { it.name }.toSet(),
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun installationKeyIsStableLocallyAndDifferentAcrossInstallations() {
        val firstRoot = Files.createTempDirectory("fm-tls-first-installation-key-test")
        val secondRoot = Files.createTempDirectory("fm-tls-second-installation-key-test")
        try {
            val firstKeyFile = firstRoot.resolve("security/device-tls-key.v2").toFile()
            val secondKeyFile = secondRoot.resolve("security/device-tls-key.v2").toFile()
            val firstStore = JvmTlsIdentityInstallationKeyStore(
                keyFile = firstKeyFile,
                random = JvmDeterministicStorageRandom(initialByteValue = 0),
            )
            val secondStore = JvmTlsIdentityInstallationKeyStore(
                keyFile = secondKeyFile,
                random = JvmDeterministicStorageRandom(initialByteValue = 100),
            )

            val firstKey = firstStore.getOrCreateKey()
            val reloadedFirstKey = JvmTlsIdentityInstallationKeyStore(
                keyFile = firstKeyFile,
                random = JvmDeterministicStorageRandom(initialByteValue = 200),
            ).getOrCreateKey()
            val secondKey = secondStore.getOrCreateKey()

            assertEquals(32, firstKey.size)
            assertContentEquals(firstKey, reloadedFirstKey)
            assertFalse(firstKey.contentEquals(secondKey))
            assertContentEquals(firstKey, firstKeyFile.readBytes())
            assertContentEquals(secondKey, secondKeyFile.readBytes())
        } finally {
            firstRoot.deleteRecursively()
            secondRoot.deleteRecursively()
        }
    }

    @Test
    fun concurrentInstallationKeyCreationKeepsOneAtomicWinner() {
        val root = Files.createTempDirectory("fm-tls-concurrent-installation-key-test")
        val executor = Executors.newFixedThreadPool(2)
        try {
            val keyFile = root.resolve("security/device-tls-key.v2").toFile()
            val start = CountDownLatch(1)
            val futures = listOf(1, 101).map { initialByteValue ->
                executor.submit<ByteArray> {
                    start.await()
                    JvmTlsIdentityInstallationKeyStore(
                        keyFile = keyFile,
                        random = JvmDeterministicStorageRandom(
                            initialByteValue = initialByteValue - 1,
                        ),
                    ).getOrCreateKey()
                }
            }

            start.countDown()
            val keys = futures.map { it.get() }

            assertContentEquals(keys[0], keys[1])
            assertContentEquals(keys[0], keyFile.readBytes())
            assertEquals(32L, Files.size(keyFile.toPath()))
        } finally {
            executor.shutdownNow()
            root.deleteRecursively()
        }
    }

    @Test
    fun usesOwnerOnlyPermissionsAndSeparatesKeyFromIdentity() {
        val root = Files.createTempDirectory("fm-tls-private-permissions-test")
        try {
            val identityDirectory = root.resolve("tls-identity")
            val keyFile = root.resolve("security/device-tls-key.v2").toFile()
            val wrappingKey = JvmTlsIdentityInstallationKeyStore(
                keyFile = keyFile,
                random = JvmDeterministicStorageRandom(),
            ).getOrCreateKey()
            val store = createStore(identityDirectory.toFile(), wrappingKey)
            store.writeIdentityPayload("private-pkcs12-payload".encodeToByteArray())
            val identityFile = identityDirectory.resolve(store.identityFileName())

            assertFalse(keyFile.toPath().startsWith(identityDirectory))
            if (root.fileSystem.supportedFileAttributeViews().contains("posix")) {
                assertEquals(
                    PosixFilePermissions.fromString("rwx------"),
                    Files.getPosixFilePermissions(keyFile.parentFile.toPath()),
                )
                assertEquals(
                    PosixFilePermissions.fromString("rwx------"),
                    Files.getPosixFilePermissions(identityDirectory),
                )
                assertEquals(
                    PosixFilePermissions.fromString("rw-------"),
                    Files.getPosixFilePermissions(keyFile.toPath()),
                )
                assertEquals(
                    PosixFilePermissions.fromString("rw-------"),
                    Files.getPosixFilePermissions(identityFile),
                )
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun createStore(
        directory: File,
        wrappingKey: ByteArray = testWrappingKey(1),
        replaceIdentityFile: ((source: File, destination: File) -> Unit)? = null,
    ): JvmTlsIdentityFileStore {
        val random = JvmDeterministicStorageRandom()
        return if (replaceIdentityFile == null) {
            JvmTlsIdentityFileStore(
                directory = directory,
                wrappingKey = wrappingKey,
                random = random,
            )
        } else {
            JvmTlsIdentityFileStore(
                directory = directory,
                wrappingKey = wrappingKey,
                random = random,
                replaceIdentityFile = replaceIdentityFile,
            )
        }
    }

    private fun testWrappingKey(initialByteValue: Int): ByteArray {
        return ByteArray(32) { index -> (initialByteValue + index).toByte() }
    }
}

private class JvmDeterministicStorageRandom(
    private val nextInts: MutableList<Int> = mutableListOf(),
    initialByteValue: Int = 0,
) : TlsIdentityStorageRandom {
    private var byteValue = initialByteValue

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
