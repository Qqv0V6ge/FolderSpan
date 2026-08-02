package com.folderspan.service.http.tls

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosTlsIdentityFileStoreTest {
    @Test
    fun replacesVerifiedTemporaryFileAtomicallyInSameDirectory() {
        val files = FakeIosTlsIdentityFileOperations()
        val store = createStore(files)
        val firstPayload = "first-ios-tls-identity".encodeToByteArray()
        val secondPayload = "second-ios-tls-identity".encodeToByteArray()

        store.writeIdentityPayload(firstPayload)
        store.writeIdentityPayload(secondPayload)

        assertContentEquals(secondPayload, store.readIdentityPayload())
        assertEquals(2, files.atomicReplacements.size)
        files.atomicReplacements.forEachIndexed { index, (source, destination) ->
            assertEquals(source.substringBeforeLast('/'), destination.substringBeforeLast('/'))
            assertEquals(source, files.syncedPaths[index])
        }
        assertEquals(setOf("$TEST_DIRECTORY/${store.identityFileName()}"), files.paths())
    }

    @Test
    fun failedTemporaryFileVerificationPreservesOldIdentity() {
        val files = FakeIosTlsIdentityFileOperations()
        val store = createStore(files)
        val oldPayload = "old-ios-tls-identity".encodeToByteArray()
        store.writeIdentityPayload(oldPayload)
        files.corruptNextWrite = true

        assertFailsWith<IllegalStateException> {
            store.writeIdentityPayload("new-ios-tls-identity".encodeToByteArray())
        }

        assertContentEquals(oldPayload, store.readIdentityPayload())
        assertEquals(setOf("$TEST_DIRECTORY/${store.identityFileName()}"), files.paths())
    }

    @Test
    fun failedAtomicReplacementPreservesOldIdentity() {
        val files = FakeIosTlsIdentityFileOperations()
        val store = createStore(files)
        val oldPayload = "old-ios-tls-identity".encodeToByteArray()
        store.writeIdentityPayload(oldPayload)
        files.failNextAtomicReplacement = true

        assertFailsWith<IllegalStateException> {
            store.writeIdentityPayload("new-ios-tls-identity".encodeToByteArray())
        }

        assertContentEquals(oldPayload, store.readIdentityPayload())
        assertEquals(setOf("$TEST_DIRECTORY/${store.identityFileName()}"), files.paths())
    }

    @Test
    fun corruptPersistedIdentityIsReportedInsteadOfTreatedAsMissing() {
        val files = FakeIosTlsIdentityFileOperations()
        val store = createStore(files)
        store.writeIdentityPayload("ios-tls-identity".encodeToByteArray())
        files.overwrite("$TEST_DIRECTORY/${store.identityFileName()}", byteArrayOf(1, 2, 3))

        val error = assertFailsWith<IllegalStateException> {
            store.readIdentityPayload()
        }

        assertTrue(error.message.orEmpty().contains("无效或已损坏"))
    }

    @Test
    fun leftoverTemporaryFileDoesNotAffectPersistedIdentity() {
        val files = FakeIosTlsIdentityFileOperations()
        val store = createStore(files)
        val payload = "persisted-ios-tls-identity".encodeToByteArray()
        store.writeIdentityPayload(payload)
        files.put(
            "$TEST_DIRECTORY/.${store.identityFileName()}.interrupted.tmp",
            byteArrayOf(1, 2, 3),
        )

        assertContentEquals(payload, store.readIdentityPayload())
    }

    @Test
    fun copiedIdentityCannotBeDecryptedWithAnotherInstallationKey() {
        val sourceFiles = FakeIosTlsIdentityFileOperations()
        val targetFiles = FakeIosTlsIdentityFileOperations()
        val sourceStore = createStore(sourceFiles, testWrappingKey(1))
        val targetStore = createStore(targetFiles, testWrappingKey(101))
        sourceStore.writeIdentityPayload("source-ios-tls-identity".encodeToByteArray())
        targetFiles.put(
            "$TEST_DIRECTORY/${targetStore.identityFileName()}",
            sourceFiles.copy("$TEST_DIRECTORY/${sourceStore.identityFileName()}"),
        )

        assertFailsWith<IllegalStateException> {
            targetStore.readIdentityPayload()
        }
    }

    @Test
    fun legacyIdentityFileIsRemovedBeforeIdentityRotation() {
        val files = FakeIosTlsIdentityFileOperations()
        val legacyPath = "$TEST_DIRECTORY/legacy-derived-name.fmi"
        files.put(legacyPath, byteArrayOf(1, 2, 3))
        val store = createStore(files)

        assertNull(store.readIdentityPayload())
        assertFalse(legacyPath in files.paths())
        val rotatedPayload = "rotated-ios-tls-identity".encodeToByteArray()
        store.writeIdentityPayload(rotatedPayload)
        assertContentEquals(rotatedPayload, store.readIdentityPayload())
        assertEquals(
            setOf("$TEST_DIRECTORY/${store.identityFileName()}"),
            files.paths(),
        )
    }

    @Test
    fun keychainWrappingKeyIsStableLocallyAndDifferentAcrossInstallations() {
        val firstKeychain = FakeIosTlsIdentityKeychainOperations()
        val secondKeychain = FakeIosTlsIdentityKeychainOperations()
        val firstStore = IosTlsIdentityWrappingKeyStore(
            keychainOperations = firstKeychain,
            random = IosDeterministicStorageRandom(initialByteValue = 0),
        )
        val secondStore = IosTlsIdentityWrappingKeyStore(
            keychainOperations = secondKeychain,
            random = IosDeterministicStorageRandom(initialByteValue = 100),
        )

        val firstKey = firstStore.getOrCreateKey()
        val reloadedFirstKey = IosTlsIdentityWrappingKeyStore(
            keychainOperations = firstKeychain,
            random = IosDeterministicStorageRandom(initialByteValue = 200),
        ).getOrCreateKey()
        val secondKey = secondStore.getOrCreateKey()

        assertEquals(32, firstKey.size)
        assertContentEquals(firstKey, reloadedFirstKey)
        assertFalse(firstKey.contentEquals(secondKey))
    }

    @Test
    fun malformedLegacyKeychainValueIsRotated() {
        val keychain = FakeIosTlsIdentityKeychainOperations(
            initialValue = byteArrayOf(1, 2, 3),
        )
        val store = IosTlsIdentityWrappingKeyStore(
            keychainOperations = keychain,
            random = IosDeterministicStorageRandom(),
        )

        val key = store.getOrCreateKey()

        assertEquals(32, key.size)
        assertContentEquals(key, keychain.value)
        assertEquals(1, keychain.deleteCount)
    }

    private fun createStore(
        fileOperations: FakeIosTlsIdentityFileOperations,
        wrappingKey: ByteArray = testWrappingKey(1),
    ): IosTlsIdentityFileStore {
        return IosTlsIdentityFileStore(
            directory = TEST_DIRECTORY,
            wrappingKey = wrappingKey,
            random = IosDeterministicStorageRandom(),
            fileOperations = fileOperations,
        )
    }

    private fun testWrappingKey(initialByteValue: Int): ByteArray {
        return ByteArray(32) { index -> (initialByteValue + index).toByte() }
    }
}

private class FakeIosTlsIdentityFileOperations : IosTlsIdentityFileOperations {
    private val files = mutableMapOf<String, ByteArray>()
    val atomicReplacements = mutableListOf<Pair<String, String>>()
    val syncedPaths = mutableListOf<String>()
    var corruptNextWrite: Boolean = false
    var failNextAtomicReplacement: Boolean = false

    override fun ensureDirectory(path: String) = Unit

    override fun fileExists(path: String): Boolean = path in files

    override fun readFile(path: String): ByteArray {
        return files[path]?.copyOf() ?: error("Missing fake file: $path")
    }

    override fun listFileNames(path: String): List<String> {
        val prefix = path.trimEnd('/') + "/"
        return files.keys.mapNotNull { filePath ->
            filePath.removePrefix(prefix)
                .takeIf { filePath.startsWith(prefix) && '/' !in it }
        }
    }

    override fun writeNewFile(path: String, bytes: ByteArray) {
        check(path !in files) { "Fake file already exists: $path" }
        files[path] = if (corruptNextWrite) {
            corruptNextWrite = false
            byteArrayOf(1, 2, 3)
        } else {
            bytes.copyOf()
        }
    }

    override fun syncFile(path: String) {
        check(path in files) { "Missing fake file to sync: $path" }
        syncedPaths += path
    }

    override fun replaceFileAtomically(source: String, destination: String) {
        if (failNextAtomicReplacement) {
            failNextAtomicReplacement = false
            throw IllegalStateException("Injected atomic replacement failure")
        }
        val sourceBytes = files.remove(source) ?: error("Missing fake source file: $source")
        files[destination] = sourceBytes
        atomicReplacements += source to destination
    }

    override fun deleteFileIfExists(path: String) {
        files.remove(path)
    }

    fun paths(): Set<String> = files.keys.toSet()

    fun overwrite(path: String, bytes: ByteArray) {
        check(path in files) { "Missing fake file: $path" }
        files[path] = bytes.copyOf()
    }

    fun put(path: String, bytes: ByteArray) {
        check(path !in files) { "Fake file already exists: $path" }
        files[path] = bytes.copyOf()
    }

    fun copy(path: String): ByteArray {
        return files[path]?.copyOf() ?: error("Missing fake file: $path")
    }
}

private class FakeIosTlsIdentityKeychainOperations(
    initialValue: ByteArray? = null,
) : IosTlsIdentityKeychainOperations {
    var value: ByteArray? = initialValue?.copyOf()
        private set
    var deleteCount: Int = 0
        private set

    override fun read(service: String, account: String): ByteArray? = value?.copyOf()

    override fun addIfAbsent(
        service: String,
        account: String,
        value: ByteArray,
    ): Boolean {
        if (this.value != null) return false
        this.value = value.copyOf()
        return true
    }

    override fun delete(service: String, account: String) {
        value = null
        deleteCount += 1
    }
}

private class IosDeterministicStorageRandom(
    initialByteValue: Int = 0,
) : TlsIdentityStorageRandom {
    private var intValue = 0
    private var byteValue = initialByteValue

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

private const val TEST_DIRECTORY = "/ios-tls-store-test"
