package com.folderspan.pro.domain.usecase

import com.folderspan.plugin.PluginBlobStore
import com.folderspan.plugin.PluginBusinessChangeKind
import com.folderspan.plugin.PluginRepository
import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.network.*
import com.folderspan.pro.data.remote.api.*
import com.folderspan.pro.data.repository.DefaultPluginRepository
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.domain.repository.MarketplaceRepository
import com.folderspan.pro.domain.repository.SettingRepository
import com.folderspan.utils.DataEncryptionKey
import com.folderspan.utils.PluginRecoveryStatus
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.test.*

class PluginDeviceSettingsSyncTest {
    private val id = "org.example.recovery"
    private val bytes = requireNotNull(javaClass.getResource("/plugin_recovery_v1.fsplugin")).readBytes()
    private val json = Json
    private fun pack(version: String = "1.0.0"): MarketplacePackage {
        val bytes = archive(version)
        val signature = java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null && entry.name != "signature.json") entry = zip.nextEntry
            json.parseToJsonElement(zip.readBytes().decodeToString()).jsonObject
        }
        return MarketplacePackage(id, if (version == "1.0.0") 7 else 8, version, "snapshot", "quote", "author", 0, "CNY",
            RequestSigner.sha256Hex(bytes), bytes.size.toLong(), signature.getValue("publicKey").jsonPrimitive.content,
            listOf("linux"), permissions = listOf("storage"), runtimeModules = emptyMap(), apiVersion = 1, canInstall = true)
    }
    private fun archive(version: String) = requireNotNull(javaClass.getResource("/plugin_recovery_v${version.first()}.fsplugin")).readBytes()
    private class MemoryStore : PluginBlobStore {
        val files = mutableMapOf<String, ByteArray>()
        override suspend fun get(path: String) = files[path]?.copyOf()
        override suspend fun put(path: String, bytes: ByteArray) { files[path] = bytes.copyOf() }
        override suspend fun delete(path: String) { files.remove(path) }
        override suspend fun list(prefix: String) = files.keys.filter { it.startsWith(prefix) }
    }
    private class SettingsRepository : SettingRepository {
        val remote = linkedMapOf<String, DeviceSettingEntry>()
        val writes = mutableListOf<String>()
        var fail = false
        var failIndex = false
        var maxEntries = Int.MAX_VALUE
        var loseBatchResponse = false
        var afterSave: (suspend (DeviceSettingEntry) -> Unit)? = null
        override suspend fun listDeviceSettings(targetId: String, timestamp: Long, token: String) = ApiResult.Success(remote.values.toList())
        override suspend fun saveDeviceSetting(targetId: String, entry: DeviceSettingEntry, token: String): JsonResult {
            writes += entry.key
            if (entry.key.startsWith(PluginInstallRecord.PREFIX)) {
                assertEquals(JsonPrimitive(1), entry.value.jsonObject["schemaVersion"])
            }
            if (fail || failIndex && entry.key.startsWith("plugin.backup.")) return ApiResult.Failure("offline")
            remote[entry.key] = entry
            afterSave?.invoke(entry)
            return ApiResult.Success(JsonNull)
        }
        override suspend fun batchSaveSettings(items: List<RemoteSettingSave>, token: String): JsonResult {
            if ((remote.keys + items.map { it.key }).size > maxEntries) return ApiResult.Failure("quota", statusCode = 429)
            for (item in items) {
                val result = saveDeviceSetting(item.targetId, DeviceSettingEntry(item.key, item.value), token)
                if (result is ApiResult.Failure) return result
            }
            if (loseBatchResponse) { loseBatchResponse = false; return ApiResult.Failure("lost response") }
            return ApiResult.Success(JsonNull)
        }
        override suspend fun batchDeleteSettings(items: List<RemoteSettingEntryKey>, token: String): JsonResult {
            items.forEach { remote.remove(it.key) }; return ApiResult.Success(JsonNull)
        }
    }
    private suspend fun scenario(canSync: suspend (String) -> Boolean = { true }, block: suspend (PluginDeviceSettingsSync, SettingsRepository, PluginRepository, MemoryStore, () -> Int) -> Unit) {
        val settings = MapSettings()
        DataEncryptionKey.init(settings)
        val store = MemoryStore()
        val host = PluginRepository(store, { true }, {})
        val remote = SettingsRepository()
        val client = HttpClient(MockEngine { error("不应走真实网络") })
        var installs = 0
        val marketplace = object : MarketplaceRepository by DefaultPluginRepository(PluginApiService(client), MarketplaceApiService(client), client, settings, host = { host }) {
            override suspend fun descriptor(id: String, versionId: Long) = ApiResult.Success(pack(if (versionId == 7L) "1.0.0" else "2.0.0"))
            override suspend fun install(pack: MarketplacePackage, token: String?, deferExecution: Boolean, onProgress: (Long, Long) -> Unit): ApiResult<Boolean> {
                installs++
                return ApiResult.Success(host.installFromMarketplace(archive(pack.version), pack.pluginId, pack.version, pack.publicKey,
                    pack.sha256, pack.size, pack.permissions.toSet(), pack.runtimeModules.orEmpty(), pack.apiVersion, deferExecution))
            }
        }
        val service = PluginDeviceSettingsSync(settings, remote, marketplace, { host }, { "device" }, { "account" }, { "token" }, canSync = canSync)
        try { block(service, remote, host, store) { installs } }
        finally { client.close(); PluginRecoveryStatus.replace(emptyMap()); DataEncryptionKey.init(MapSettings()) }
    }

    @Test fun coolingOffKeepsTheSamePendingCiphertextUntilWritesAreConfirmedAgain() = runTest {
        var allowed = true
        scenario(canSync = { allowed }) { service, remote, host, store, _ ->
            host.install(bytes)
            service.installed(pack(), "token")
            store.put("data/$id/kv.json", "{\"keep\":1}".encodeToByteArray())
            remote.loseBatchResponse = true
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            val candidate = remote.remote.filterKeys { it.startsWith("plugin.blob.") || it.startsWith("plugin.backup.") }.toMap()
            assertTrue(candidate.isNotEmpty())
            val count = remote.writes.size
            allowed = false
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            assertEquals(count, remote.writes.size)
            assertEquals(candidate, remote.remote.filterKeys { it in candidate })
            allowed = true
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertEquals(candidate, remote.remote.filterKeys { it in candidate })
        }
    }

    @Test fun remoteInstallIsAppliedOnceWithoutEchoingAnEmptyLocalListOrAnInstallRecord() = runTest {
        scenario { service, remote, host, _, installs ->
            val record = PluginInstallRecord(pluginId = id, versionId = 7, version = "1.0.0", desiredInstalled = true)
            remote.remote[PluginInstallRecord.PREFIX + id] = DeviceSettingEntry(PluginInstallRecord.PREFIX + id, json.encodeToJsonElement(record))
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertTrue(id in host.plugins.value)
            assertEquals(1, installs())
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertEquals(1, installs())
            assertTrue(remote.writes.none { it.startsWith(PluginInstallRecord.PREFIX) })
        }
    }

    @Test fun newerRequestedVersionUpgradesButOlderIntentNeverDowngrades() = runTest {
        scenario { service, remote, host, store, installs ->
            host.install(bytes)
            service.installed(pack(), "token")
            store.put("data/$id/kv.json", "{\"keep\":1}".encodeToByteArray())
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            val oldIndex = remote.remote.entries.single { it.key.startsWith("plugin.backup.") }.value
            val record = PluginInstallRecord(pluginId = id, versionId = 8, version = "2.0.0", desiredInstalled = true)
            val key = PluginInstallRecord.PREFIX + id
            remote.remote[key] = DeviceSettingEntry(key, json.encodeToJsonElement(record))
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertEquals("2.0.0", host.plugins.value.getValue(id).manifest.version)
            assertEquals("{\"keep\":1}", store.get("data/$id/kv.json")!!.decodeToString())
            assertEquals(1, installs())
            assertEquals(oldIndex, remote.remote.entries.single { it.key.startsWith("plugin.backup.") }.value)
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertEquals("2.0.0", remote.remote.entries.single { it.key.startsWith("plugin.backup.") }.value.value.jsonObject.getValue("version").jsonPrimitive.content)
            remote.remote[key] = DeviceSettingEntry(key, json.encodeToJsonElement(record.copy(versionId = 7, version = "1.0.0")))
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertEquals("2.0.0", host.plugins.value.getValue(id).manifest.version)
            assertEquals(1, installs())
        }
    }

    @Test fun interruptedDataRecoveryKeepsAStartupBarrierUntilTheSavedDataIsReady() = runTest {
        val sourceSettings = MapSettings()
        val targetSettings = MapSettings()
        val remote = SettingsRepository()
        val sourceStore = MemoryStore()
        var targetStore = MemoryStore()
        val source = PluginRepository(sourceStore, { true }, {})
        val client = HttpClient(MockEngine { error("不应走网络") })
        val pack = pack()
        var target = PluginRepository(targetStore, { true }, {})
        var installs = 0
        var failRestore = true
        val marketplace = object : MarketplaceRepository by DefaultPluginRepository(PluginApiService(client), MarketplaceApiService(client), client, sourceSettings, host = { source }) {
            override suspend fun descriptor(id: String, versionId: Long) = ApiResult.Success(pack)
            override suspend fun install(pack: MarketplacePackage, token: String?, deferExecution: Boolean, onProgress: (Long, Long) -> Unit): ApiResult<Boolean> {
                installs++
                return ApiResult.Success(target.installFromMarketplace(bytes, pack.pluginId, pack.version, pack.publicKey, pack.sha256,
                    pack.size, pack.permissions.toSet(), pack.runtimeModules.orEmpty(), pack.apiVersion, deferExecution))
            }
        }
        fun service(settings: MapSettings, host: () -> PluginRepository) = PluginDeviceSettingsSync(settings, remote, marketplace, host,
            { "device" }, { "account" }, { "token" }, restoreData = { data, _ ->
                if (failRestore) error("模拟在原子应用前退出")
                data.files.forEach { (path, value) -> targetStore.put("data/$id/$path", Base64.decode(value)) }
            })
        try {
            DataEncryptionKey.init(sourceSettings)
            source.install(bytes)
            val sourceSync = service(sourceSettings) { source }
            sourceSync.installed(pack, "token")
            sourceStore.put("data/$id/kv.json", "{\"saved\":1}".encodeToByteArray())
            assertIs<ApiResult.Success<Unit>>(sourceSync.synchronize("device", "token"))
            DataEncryptionKey.init(targetSettings)
            assertIs<ApiResult.Failure>(service(targetSettings) { target }.synchronize("device", "token"))
            assertFalse(target.plugins.value.getValue(id).enabled)
            target = PluginRepository(targetStore, { true }, {})
            failRestore = false
            assertIs<ApiResult.Success<Unit>>(service(targetSettings) { target }.synchronize("device", "token"))
            assertEquals(1, installs)
            assertTrue(target.plugins.value.getValue(id).enabled)
            assertEquals("{\"saved\":1}", targetStore.get("data/$id/kv.json")!!.decodeToString())
            val savedRemoteData = remote.remote.filterKeys { it.startsWith("plugin.backup.") || it.startsWith("plugin.blob.") }
            val reinstall = service(targetSettings) { target }
            assertTrue(target.uninstall(id, true))
            reinstall.changed(id, PluginBusinessChangeKind.Removed)
            assertIs<ApiResult.Success<Unit>>(reinstall.synchronize("device", "token"))
            target.install(bytes)
            reinstall.installed(pack, "token")
            assertIs<ApiResult.Success<Unit>>(reinstall.synchronize("device", "token"))
            assertIs<ApiResult.Success<Unit>>(reinstall.synchronize("device", "token"))
            assertEquals("{\"saved\":1}", targetStore.get("data/$id/kv.json")?.decodeToString())
            assertEquals(savedRemoteData, remote.remote.filterKeys { it.startsWith("plugin.backup.") || it.startsWith("plugin.blob.") })
            assertTrue(target.uninstall(id, true))
            reinstall.quarantineForeignChange(id, PluginBusinessChangeKind.Removed)
            target.install(bytes)
            reinstall.changed(id, PluginBusinessChangeKind.Removed)
            reinstall.installed(pack, "token")
            assertIs<ApiResult.Success<Unit>>(reinstall.synchronize("device", "token"))
            assertIs<ApiResult.Success<Unit>>(reinstall.synchronize("device", "token"))
            assertEquals("{\"saved\":1}", targetStore.get("data/$id/kv.json")?.decodeToString())
            assertEquals(savedRemoteData, remote.remote.filterKeys { it.startsWith("plugin.backup.") || it.startsWith("plugin.blob.") })
            assertTrue(target.uninstall(id, true))
            reinstall.quarantineForeignChange(id, PluginBusinessChangeKind.Removed)
            target.install(bytes)
            reinstall.changed(id, PluginBusinessChangeKind.Installed)
            reinstall.changed(id, PluginBusinessChangeKind.Removed)
            reinstall.installed(pack, "token")
            assertIs<ApiResult.Success<Unit>>(reinstall.synchronize("device", "token"))
            assertIs<ApiResult.Success<Unit>>(reinstall.synchronize("device", "token"))
            assertEquals("{\"saved\":1}", targetStore.get("data/$id/kv.json")?.decodeToString())
            assertEquals(savedRemoteData, remote.remote.filterKeys { it.startsWith("plugin.backup.") || it.startsWith("plugin.blob.") })
            targetStore = MemoryStore()
            target = PluginRepository(targetStore, { true }, {})
            assertIs<ApiResult.Success<Unit>>(reinstall.synchronize("device", "token"))
            assertEquals("{\"saved\":1}", targetStore.get("data/$id/kv.json")?.decodeToString())
            assertEquals(savedRemoteData, remote.remote.filterKeys { it.startsWith("plugin.backup.") || it.startsWith("plugin.blob.") })
            val explicitSettings = MapSettings()
            DataEncryptionKey.init(explicitSettings)
            targetStore = MemoryStore()
            target = PluginRepository(targetStore, { true }, {})
            target.install(bytes)
            val explicitInstall = service(explicitSettings) { target }
            explicitInstall.installed(pack, "token")
            assertIs<ApiResult.Success<Unit>>(explicitInstall.synchronize("device", "token"))
            assertEquals("{\"saved\":1}", targetStore.get("data/$id/kv.json")!!.decodeToString())
            assertEquals(savedRemoteData, remote.remote.filterKeys { it.startsWith("plugin.backup.") || it.startsWith("plugin.blob.") })
        } finally { client.close(); DataEncryptionKey.init(MapSettings()); PluginRecoveryStatus.replace(emptyMap()) }
    }

    @Test fun explicitInstallBacksUpEncryptedDataAndUninstallRetriesOnlyItsOwnKey() = runTest {
        scenario { service, remote, host, store, installs ->
            host.install(bytes)
            service.installed(pack(), "token")
            store.put("data/$id/kv.json", "{\"private\":\"本人业务数据\"}".encodeToByteArray())
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            val installKey = PluginInstallRecord.PREFIX + id
            assertTrue(json.decodeFromJsonElement<PluginInstallRecord>(remote.remote.getValue(installKey).value).desiredInstalled)
            assertEquals(1, remote.remote.keys.count { it.startsWith("plugin.backup.") })
            val encrypted = remote.remote.entries.single { it.key.startsWith("plugin.blob.") }.value.value.jsonPrimitive.content
            assertFalse(Base64.decode(encrypted).decodeToString().contains("本人业务数据"))
            host.uninstall(id, true)
            service.changed(id, PluginBusinessChangeKind.Removed)
            remote.fail = true
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            assertEquals(0, installs())
            remote.fail = false
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertFalse(json.decodeFromJsonElement<PluginInstallRecord>(remote.remote.getValue(installKey).value).desiredInstalled)
            assertEquals(0, installs())
        }
    }

    @Test fun failedIndexAndOversizeNeverReplaceTheLastConfirmedBackup() = runTest {
        scenario { service, remote, host, store, _ ->
            host.install(bytes)
            service.installed(pack(), "token")
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            val index = remote.remote.entries.single { it.key.startsWith("plugin.backup.") }.toPair()
            val oldBlobs = remote.remote.filterKeys { it.startsWith("plugin.blob.") }
            store.put("data/$id/kv.json", "{\"next\":1}".encodeToByteArray())
            service.changed(id, PluginBusinessChangeKind.Changed)
            remote.failIndex = true
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            assertEquals(index.second, remote.remote[index.first])
            oldBlobs.forEach { (key, value) -> assertEquals(value, remote.remote[key]) }
            remote.failIndex = false
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertEquals(1, remote.remote.keys.count { it.startsWith("plugin.blob.") })
            val latestIndex = remote.remote[index.first]
            service.changed(id, PluginBusinessChangeKind.Changed)
            store.put("data/$id/kv.json", ("{\"large\":\"" + "汉".repeat(25000) + "\"}").encodeToByteArray())
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            assertEquals(latestIndex, remote.remote[index.first])
            assertTrue(PluginRecoveryStatus.errors.value.isNotEmpty())
        }
    }

    @Test fun changedAccountCannotFlushAnotherAccountsOfflineInstallation() = runTest {
        val settings = MapSettings()
        var account = "account-a"
        val remote = SettingsRepository()
        val client = HttpClient(MockEngine { error("无下载") })
        val marketplace = DefaultPluginRepository(PluginApiService(client), MarketplaceApiService(client), client, settings) { error("无宿主访问") }
        val emptyHost = PluginRepository(MemoryStore(), { true }, {})
        val service = PluginDeviceSettingsSync(settings, remote, marketplace, { emptyHost }, { "device" }, { account }, { "token" })
        try {
            service.installed(pack(), "token")
            account = "account-b"
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertTrue(remote.writes.isEmpty())
        } finally { client.close(); PluginRecoveryStatus.replace(emptyMap()) }
    }

    @Test fun quotaPreflightAndLostIndexResponseDoNotLeakStagedBlobs() = runTest {
        scenario { service, remote, host, _, _ ->
            host.install(bytes)
            repeat(97) { remote.remote["other.$it"] = DeviceSettingEntry("other.$it", JsonPrimitive(it)) }
            remote.maxEntries = 100
            service.installed(pack(), "token")
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            assertEquals(99, remote.remote.size)
            assertTrue(remote.remote.keys.none { it.startsWith("plugin.blob.") })
            remote.remote.remove("other.0"); remote.remote.remove("other.1")
            remote.loseBatchResponse = true
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            assertEquals(1, remote.remote.keys.count { it.startsWith("plugin.blob.") })
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            assertEquals(1, remote.remote.keys.count { it.startsWith("plugin.blob.") })
            assertEquals(1, remote.remote.keys.count { it.startsWith("plugin.backup.") })
        }
    }

    @Test fun foreignWritesTaintTheInstallationAndCannotLaterLeakBackToItsOwner() = runTest {
        val settings = MapSettings()
        DataEncryptionKey.init(settings)
        var account = "account-a"
        val remote = SettingsRepository()
        val store = MemoryStore()
        val host = PluginRepository(store, { true }, {})
        val client = HttpClient(MockEngine { error("无下载") })
        val marketplace = DefaultPluginRepository(PluginApiService(client), MarketplaceApiService(client), client, settings) { host }
        val service = PluginDeviceSettingsSync(settings, remote, marketplace, { host }, { "device" }, { account }, { "token" })
        try {
            host.install(bytes)
            service.installed(pack(), "token")
            store.put("data/$id/kv.json", "{\"ownerA\":1}".encodeToByteArray())
            assertIs<ApiResult.Success<Unit>>(service.synchronize("device", "token"))
            val original = remote.remote.toMap()
            account = "account-b"
            remote.remote.clear(); remote.writes.clear()
            val record = PluginInstallRecord(pluginId = id, versionId = 7, version = "1.0.0", desiredInstalled = true)
            remote.remote[PluginInstallRecord.PREFIX + id] = DeviceSettingEntry(PluginInstallRecord.PREFIX + id, json.encodeToJsonElement(record))
            service.synchronize("device", "token")
            service.installed(pack(), "token")
            store.put("data/$id/kv.json", "{\"mixedB\":1}".encodeToByteArray())
            service.quarantineForeignChange(id, PluginBusinessChangeKind.Changed)
            service.synchronize("device", "token")
            assertTrue(remote.writes.none { it.startsWith("plugin.backup.") || it.startsWith("plugin.blob.") })
            account = "account-a"
            remote.remote.clear(); remote.remote.putAll(original); remote.writes.clear()
            service.changed(id, PluginBusinessChangeKind.Changed)
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            assertTrue(remote.writes.isEmpty())
            assertEquals(original, remote.remote)
        } finally {
            service.quarantineForeignChange(id, PluginBusinessChangeKind.Removed)
            client.close(); DataEncryptionKey.init(MapSettings()); PluginRecoveryStatus.replace(emptyMap())
        }
    }

    @Test fun foreignWriteDuringBackupCannotPassByReturningToTheOriginalAccount() = runTest {
        val settings = MapSettings()
        DataEncryptionKey.init(settings)
        var account = "account-a"
        val remote = SettingsRepository()
        val store = MemoryStore()
        val host = PluginRepository(store, { true }, {})
        val client = HttpClient(MockEngine { error("无下载") })
        val marketplace = DefaultPluginRepository(PluginApiService(client), MarketplaceApiService(client), client, settings) { host }
        val service = PluginDeviceSettingsSync(settings, remote, marketplace, { host }, { "device" }, { account }, { "token" })
        try {
            host.install(bytes)
            service.installed(pack(), "token")
            store.put("data/$id/kv.json", "{\"ownerA\":1}".encodeToByteArray())
            remote.afterSave = { entry ->
                if (entry.key == ProConfigurationSnapshotKeys.DATA_ENCRYPTION_KEY) {
                    remote.afterSave = null
                    account = "account-b"
                    store.put("data/$id/kv.json", "{\"mixedB\":1}".encodeToByteArray())
                    service.quarantineForeignChange(id, PluginBusinessChangeKind.Changed)
                    account = "account-a"
                }
            }
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            assertTrue(remote.writes.none { it.startsWith("plugin.backup.") || it.startsWith("plugin.blob.") })
            assertIs<ApiResult.Failure>(service.synchronize("device", "token"))
            assertTrue(remote.writes.none { it.startsWith("plugin.backup.") || it.startsWith("plugin.blob.") })
        } finally {
            service.quarantineForeignChange(id, PluginBusinessChangeKind.Removed)
            client.close(); DataEncryptionKey.init(MapSettings()); PluginRecoveryStatus.replace(emptyMap())
        }
    }

    @Test fun recordRejectsMismatchedIdentitySchemaAndUnsafeNumericVersions() {
        val record = PluginInstallRecord(pluginId = id, versionId = 7, version = "1.0.0", desiredInstalled = true)
        assertFails { record.validate("plugin.install.other.plugin") }
        for (valid in listOf("org.example.my_plugin", "my_org.plugin", "my_org.plugin-name")) {
            assertEquals(valid, record.copy(pluginId = valid).validate().pluginId)
        }
        assertFails { record.copy(pluginId = "1org.example").validate() }
        assertFails { record.copy(pluginId = "org.1plugin").validate() }
        assertFails { record.copy(schemaVersion = 2).validate() }
        assertFails { record.copy(versionId = 9007199254740992).validate() }
        assertFails { record.copy(version = "not-a-version").validate() }
    }
}
