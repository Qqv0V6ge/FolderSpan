package com.folderspan.service.webui

import com.folderspan.data.main.network.CloudDriveExtras
import com.folderspan.data.main.network.NetworkDriveExtras
import com.folderspan.service.http.server.linkshare.*
import com.folderspan.service.network.*
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import java.nio.file.Files
import kotlin.test.*

class WebUiStorageContentPlatformTest {

    @Test
    fun encryptionContextIsSessionOwnedAndReconnectRequiresUnlock(): Unit = runBlocking {
        val directory = Files.createTempDirectory("content-platform-test")
        val settings = MapSettings()
        val provider = TestStorageContentProvider()
        val first = WebUiPlatformSession("first")
        val second = WebUiPlatformSession("second")
        val config = NetworkConnectionConfig("GoogleDrive", "", "", "",
            extras = NetworkDriveExtras(cloud = CloudDriveExtras(accountId = "account", connectionId = "connection", rootId = "root")))
        suspend fun request(session: WebUiPlatformSession, operation: String, input: WebUiStorageContentRequest): LinkShareHttpResponse =
            storageContentPlatformRequest(LinkShareHttpRequest.from("POST",
                "$WEB_UI_PLATFORM_PATH/storage/content/$operation",
                remoteHost = "127.0.0.1",
                body = LinkShareHttpRequestBody.Bytes(platformJson.encodeToString(input).encodeToByteArray())),
                session, createContext = { StorageContentHostContext(StorageContentKeyStore(settings), settings, directory, providerFactory = { provider }) }, resolveTask = { _, reference -> reference.hashCode().toLong() })
        fun LinkShareHttpResponse.bytes() = (body as LinkShareHttpResponseBody.Bytes).bytes
        fun LinkShareHttpResponse.handle() = platformJson.decodeFromString<WebUiHandle>(bytes().decodeToString()).id
        fun LinkShareHttpResponse.status() = platformJson.decodeFromString<StorageContentStatus>(bytes().decodeToString())
        try {
            val handle = request(first, "open", WebUiStorageContentRequest("")).handle()
            val base = WebUiStorageContentRequest(handle, config)
            val initial = request(first, "status", base).status()
            assertTrue(initial.available && initial.metadataProtectionAvailable)
            assertFalse(initial.enabled)
            request(first, "create", base)
            assertFails {
                storageContentPlatformRequest(LinkShareHttpRequest.from("POST",
                    "$WEB_UI_PLATFORM_PATH/storage/content/export", host = "untrusted.example", remoteHost = "192.0.2.1",
                    body = LinkShareHttpRequestBody.Bytes(platformJson.encodeToString(base).encodeToByteArray())), first)
            }
            val backup = platformJson.decodeFromString<ByteArray>(
                request(first, "export", base.copy(password = "recovery test password")).bytes().decodeToString())
            assertEquals(204, backup.size)
            assertContentEquals(byteArrayOf(0, 0, 0, 2), backup.copyOfRange(8, 12))
            request(first, "verify", base.copy(password = "recovery test password", backup = backup))
            assertTrue(request(first, "status", base).status().unlocked)
            assertFails { request(second, "status", base) }
            val encoded = request(first, "status", base).bytes().decodeToString()
            assertFalse(encoded.contains("recovery test password"))
            assertFalse(encoded.contains("auth.storage.content"))
            first.close()
            val reopened = request(second, "open", WebUiStorageContentRequest("")).handle()
            val after = base.copy(handle = reopened)
            assertFalse(request(second, "status", after).status().unlocked)
            request(second, "unlock", after)
            assertTrue(request(second, "status", after).status().unlocked)
            assertFails { request(second, "prepare", after.copy(taskKey = 123, stagedPath = "/not-owned")) }
            assertFails { request(second, "cleanup", after.copy(taskKey = 999)) }
            val taskReferenceA = java.util.UUID.randomUUID().toString()
            val taskReferenceB = java.util.UUID.randomUUID().toString()
            val taskA = after.copy(taskKey = 123, taskReference = taskReferenceA)
            request(second, "stage", taskA)
            val third = WebUiPlatformSession("third")
            try {
                val thirdHandle = request(third, "open", WebUiStorageContentRequest("")).handle()
                request(third, "stage", taskA.copy(handle = thirdHandle, taskReference = taskReferenceB))
                assertFails {
                    request(third, "cleanup", taskA.copy(handle = thirdHandle))
                }
            } finally { third.close() }

        } finally { first.close(); second.close(); directory.toFile().deleteRecursively() }
    }
    @Test
    fun expiredLeaseLocksContentAndDeletesOwnedPlaintext(): Unit = runBlocking {
        var now = 0L
        val directory = Files.createTempDirectory("content-lease-test")
        val settings = MapSettings()
        val provider = TestStorageContentProvider()
        val context = StorageContentHostContext(StorageContentKeyStore(settings), settings, directory, providerFactory = { provider })
        val session = WebUiPlatformSession("lease", now = { now })
        val nextSession = WebUiPlatformSession("reconnected", now = { now })
        val config = NetworkConnectionConfig("GoogleDrive", "", "", "",
            extras = NetworkDriveExtras(cloud = CloudDriveExtras(accountId = "account", connectionId = "connection", rootId = "root")))
        suspend fun request(owner: WebUiPlatformSession, operation: String, input: WebUiStorageContentRequest) =
            storageContentPlatformRequest(LinkShareHttpRequest.from("POST",
                "$WEB_UI_PLATFORM_PATH/storage/content/$operation", remoteHost = "127.0.0.1",
                body = LinkShareHttpRequestBody.Bytes(platformJson.encodeToString(input).encodeToByteArray())),
                owner, createContext = {
                    if (owner === session) context else StorageContentHostContext(StorageContentKeyStore(settings), settings, directory, providerFactory = { provider })
                }, resolveTask = { task, _ -> task })
        fun LinkShareHttpResponse.bytes() = (body as LinkShareHttpResponseBody.Bytes).bytes
        try {
            val handle = platformJson.decodeFromString<WebUiHandle>(
                request(session, "open", WebUiStorageContentRequest("")).bytes().decodeToString()).id
            val base = WebUiStorageContentRequest(handle, config)
            request(session, "create", base)
            val backup = platformJson.decodeFromString<ByteArray>(
                request(session, "export", base.copy(password = "recovery test password")).bytes().decodeToString())
            request(session, "verify", base.copy(password = "recovery test password", backup = backup))
            val stage = java.nio.file.Path.of(platformJson.decodeFromString<String>(
                request(session, "stage", base.copy(taskKey = 73, entryId = "plain",
                    taskReference = java.util.UUID.randomUUID().toString())).bytes().decodeToString()))
            Files.writeString(stage, "private plaintext")
            val unrelated = Files.writeString(directory.resolve("unrelated"), "keep")
            session.touchLease()
            now += WEB_UI_RESOURCE_LEASE_MS - 1
            assertFalse(session.expired())
            assertTrue(context.status(config).getOrThrow().unlocked)
            assertTrue(Files.exists(stage))
            now++
            assertTrue(session.expired())
            session.close()
            assertFalse(Files.exists(stage))
            assertTrue(Files.exists(unrelated))
            assertFalse(context.status(config).getOrThrow().unlocked)
            assertFails { request(session, "status", base) }
            assertFails { request(nextSession, "status", base) }
            val newHandle = platformJson.decodeFromString<WebUiHandle>(
                request(nextSession, "open", WebUiStorageContentRequest("")).bytes().decodeToString()).id
            val status = platformJson.decodeFromString<StorageContentStatus>(
                request(nextSession, "status", base.copy(handle = newHandle)).bytes().decodeToString())
            assertTrue(status.enabled)
            assertFalse(status.unlocked)
        } finally { session.close(); nextSession.close(); directory.toFile().deleteRecursively() }
    }

    @Test
    fun recoveryV2ImportStaysDisabledAndBeginRequiresOwnedTaskAndTarget(): Unit = runBlocking {
        val directory = Files.createTempDirectory("content-runtime-recovery-v2")
        val originalSettings = MapSettings()
        val restoredSettings = MapSettings()
        val provider = TestStorageContentProvider()
        val original = WebUiPlatformSession("original-device")
        val restored = WebUiPlatformSession("restored-device")
        val config = NetworkConnectionConfig("GoogleDrive", "", "", "",
            extras = NetworkDriveExtras(cloud = CloudDriveExtras(
                accountId = "account", connectionId = "connection", rootId = "root")))
        suspend fun request(owner: WebUiPlatformSession, operation: String, input: WebUiStorageContentRequest) =
            storageContentPlatformRequest(LinkShareHttpRequest.from("POST",
                "$WEB_UI_PLATFORM_PATH/storage/content/$operation", remoteHost = "127.0.0.1",
                body = LinkShareHttpRequestBody.Bytes(platformJson.encodeToString(input).encodeToByteArray())),
                owner, createContext = {
                    val settings = if (owner === original) originalSettings else restoredSettings
                    StorageContentHostContext(StorageContentKeyStore(settings), settings, directory,
                        providerFactory = { provider })
                }, resolveTask = { _, reference -> reference.hashCode().toLong() })
        fun LinkShareHttpResponse.bytes() = (body as LinkShareHttpResponseBody.Bytes).bytes
        suspend fun open(owner: WebUiPlatformSession) = WebUiStorageContentRequest(
            platformJson.decodeFromString<WebUiHandle>(
                request(owner, "open", WebUiStorageContentRequest("")).bytes().decodeToString()).id, config)
        suspend fun status(owner: WebUiPlatformSession, base: WebUiStorageContentRequest) =
            platformJson.decodeFromString<StorageContentStatus>(request(owner, "status", base).bytes().decodeToString())
        try {
            val source = open(original)
            request(original, "create", source)
            val backup = platformJson.decodeFromString<ByteArray>(
                request(original, "export", source.copy(password = "recovery test password")).bytes().decodeToString())
            assertEquals(204, backup.size)
            assertContentEquals(byteArrayOf(0, 0, 0, 2), backup.copyOfRange(8, 12))
            val destination = open(restored)
            assertFalse(status(restored, destination).hasKey)
            assertFails {
                request(restored, "import", destination.copy(password = "wrong recovery password", backup = backup))
            }
            val damaged = backup.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
            assertFails {
                request(restored, "import", destination.copy(password = "recovery test password", backup = damaged))
            }
            assertFalse(status(restored, destination).hasKey)
            request(restored, "import", destination.copy(password = "recovery test password", backup = backup))
            val imported = status(restored, destination)
            assertTrue(imported.available && imported.metadataProtectionAvailable && imported.hasKey && imported.backupVerified)
            assertFalse(imported.enabled || imported.unlocked)
            val task = destination.copy(taskKey = 73, entryId = "ordinary",
                taskReference = java.util.UUID.randomUUID().toString(), target = StoragePath("/selected-target"))
            // A disabled, restored scope may create a new ordinary object; it still authenticates the catalog.
            request(restored, "begin", task)
            assertFails { request(original, "begin", task) }
            assertFails { request(restored, "begin", task.copy(taskReference = java.util.UUID.randomUUID().toString())) }
            assertFails { request(restored, "begin", task.copy(taskKey = 74, target = null)) }
            request(restored, "unlock", destination)
            assertFalse(status(restored, destination).enabled)
            request(restored, "enabled", destination.copy(enabled = true))
            assertTrue(status(restored, destination).let { it.enabled && it.unlocked && it.backupVerified })
        } finally { original.close(); restored.close(); directory.toFile().deleteRecursively() }
    }

}
