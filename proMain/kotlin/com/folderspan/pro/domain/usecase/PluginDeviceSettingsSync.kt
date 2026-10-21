package com.folderspan.pro.domain.usecase

import com.folderspan.plugin.PluginBusinessChangeKind
import com.folderspan.plugin.PluginBusinessSnapshot
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.isPluginVersionNewer
import com.folderspan.plugin.snapshotFilesDigest
import com.folderspan.plugin.pluginBusinessSnapshotIsEmpty
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.network.RequestSigner
import com.folderspan.pro.domain.model.DeviceSettingEntry
import com.folderspan.pro.domain.model.MarketplacePackage
import com.folderspan.pro.domain.model.ProConfigurationSnapshotKeys
import com.folderspan.pro.domain.model.RemoteSettingEntryKey
import com.folderspan.pro.domain.model.RemoteSettingSave
import com.folderspan.pro.domain.model.requireMarketplacePluginId
import com.folderspan.pro.domain.repository.MarketplaceRepository
import com.folderspan.pro.domain.repository.SettingRepository
import com.folderspan.utils.*
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid
import strings.AppStrings

@Serializable
data class PluginInstallRecord(
    val schemaVersion: Int = 1,
    val pluginId: String,
    val versionId: Long,
    val version: String,
    val desiredInstalled: Boolean,
) {
    fun validate(key: String = PREFIX + pluginId): PluginInstallRecord = apply {
        require(schemaVersion == 1 && key == PREFIX + pluginId)
        requireMarketplacePluginId(pluginId)
        require(versionId in 1..9007199254740991L)
        isPluginVersionNewer(version, version)
    }
    companion object { const val PREFIX = "plugin.install." }
}

@Serializable
private data class PluginBackupIndex(
    val schemaVersion: Int = 1, val pluginId: String, val version: String, val publicKey: String,
    val dataKey: String, val digest: String, val enabled: Boolean,
)

@Serializable
private data class PluginBusinessOwner(val account: String, val target: String, val tainted: Boolean = false)

@Serializable
private data class LocalPluginRecovery(
    val account: String, val target: String, val pluginId: String,
    val record: PluginInstallRecord? = null, val pendingInstall: Boolean = false,
    val dirtyData: Boolean = false, val appliedBackup: String? = null, val declinedIntent: String? = null,
    val pendingRestoreEnable: Boolean? = null,
    val pendingBlobKey: String? = null, val pendingPreviousBlobKey: String? = null, val pendingBlobDigest: String? = null,
    val pendingBusinessDigest: String? = null, val pendingBackup: PluginBackupIndex? = null, val pendingPayloadChunks: Int = 0,
)

/** 复用设备设置逐插件同步意愿和业务备份，不把初始安装目录当成删除操作。 */
class PluginDeviceSettingsSync(
    private val settings: Settings,
    private val repository: SettingRepository,
    private val marketplace: MarketplaceRepository,
    private val host: () -> PluginRepository,
    private val targetProvider: () -> String?,
    private val accountProvider: () -> String? = { SessionManager.currentSession()?.userUuid },
    private val tokenProvider: () -> String? = SessionManager::currentToken,
    private val canSync: suspend (String) -> Boolean = { true },
    private val generationProvider: () -> Long? = { null },
    private val lifecycleAllows: (String) -> Boolean = { true },
    private val restoreData: suspend (PluginBusinessSnapshot, () -> Boolean) -> Unit = { data, guard -> host().restoreBusinessData(data, canCommit = guard); Unit },
) {
    companion object {
        private val mutex = Mutex()
        private val quarantined = MutableStateFlow<Set<String>>(emptySet())
        private const val LOCAL_PREFIX = "plugin.sync."
        private const val BACKUP_PREFIX = "plugin.backup."
        private const val BLOB_PREFIX = "plugin.blob."
        private const val MAX_VALUE_BYTES = 64 * 1024
        private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
    }

    suspend fun installed(pack: MarketplacePackage, token: String?) = mutex.withLock {
        val account = accountProvider() ?: return@withLock
        val target = targetProvider()?.takeIf(String::isNotBlank) ?: return@withLock
        if (token == null || tokenProvider() != token) return@withLock
        val local = local(account, target, pack.pluginId)
        val existingOwner = owner(pack.pluginId)
        val newEmptyInstallation = existingOwner == null && businessIsEmpty(pack.pluginId)
        val ownsData = existingOwner == PluginBusinessOwner(account, target) || newEmptyInstallation
        if (ownsData) bindOwner(account, target, pack.pluginId)
        save(local.copy(record = PluginInstallRecord(pluginId = pack.pluginId, versionId = pack.versionId,
            version = pack.version, desiredInstalled = true).validate(), pendingInstall = true, dirtyData = ownsData, declinedIntent = null,
            appliedBackup = if (newEmptyInstallation) null else local.appliedBackup,
            pendingRestoreEnable = if (newEmptyInstallation) null else local.pendingRestoreEnable))
        SyncSnapshotChangeNotifier.onPluginsChanged()
    }

    /** 在真实提交现场调用，防止异步事件合并丢失其他账号写入造成的来源混合。 */
    fun quarantineForeignChange(id: String, kind: PluginBusinessChangeKind) {
        if (kind == PluginBusinessChangeKind.Removed) {
            quarantined.update { it - id }
            runCatching { settings.remove(ownerKey(id)) }
            return
        }
        if (kind != PluginBusinessChangeKind.Changed) return
        val existing = runCatching { owner(id) }.getOrNull() ?: return
        if (existing == PluginBusinessOwner(accountProvider().orEmpty(), targetProvider().orEmpty())) return
        quarantined.update { it + id }
        runCatching { settings.putString(ownerKey(id), json.encodeToString(existing.copy(tainted = true))) }
    }

    suspend fun changed(id: String, kind: PluginBusinessChangeKind) = mutex.withLock {
        if (kind == PluginBusinessChangeKind.Restored) return@withLock
        val account = accountProvider() ?: return@withLock
        val target = targetProvider()?.takeIf(String::isNotBlank) ?: return@withLock
        var local = local(account, target, id)
        val existingOwner = owner(id)
        if (kind == PluginBusinessChangeKind.Removed) {
            // 仅取消当前账号自己的意愿；不能借另一个账号的卸载提交旧账号写入。
            if (host().plugins.value.containsKey(id)) return@withLock
            quarantineForeignChange(id, kind)
            if (local.record == null) return@withLock
            save(local.copy(record = local.record.copy(desiredInstalled = false), pendingInstall = true, dirtyData = false,
                appliedBackup = null, pendingRestoreEnable = null))
        } else {
            if (kind == PluginBusinessChangeKind.Installed && existingOwner == null && businessIsEmpty(id)) {
                bindOwner(account, target, id)
                local = local.copy(appliedBackup = null, pendingRestoreEnable = null)
                save(local)
            }
            if (owner(id) != PluginBusinessOwner(account, target)) {
                if (kind == PluginBusinessChangeKind.Changed && existingOwner != null) {
                    quarantineForeignChange(id, kind)
                    PluginRecoveryStatus.replace(PluginRecoveryStatus.errors.value + (id to AppStrings.plugin_backup_failed))
                }
                return@withLock
            }
            if (kind == PluginBusinessChangeKind.Installed && local.record != null) return@withLock
            save(local.copy(dirtyData = true))
        }
        SyncSnapshotChangeNotifier.onPluginsChanged()
    }

    suspend fun synchronize(target: String, token: String, remote: List<DeviceSettingEntry>? = null): ApiResult<Unit> = mutex.withLock {
        if (!canSync(token)) return@withLock ApiResult.Failure(AppStrings.ui_account_deletion_restricted)
        val account = accountProvider() ?: return@withLock ApiResult.Success(Unit)
        val errors = linkedMapOf<String, String>()
        val context = currentCoroutineContext()
        val generation = generationProvider()
        fun canCommit() = context.isActive && generationProvider() == generation && lifecycleAllows(token) && accountProvider() == account && tokenProvider() == token && targetProvider() == target
        fun ensureSession() { context.ensureActive(); check(canCommit()) }
        try {
            ensureSession()
            val entries = remote ?: when (val result = repository.listDeviceSettings(target, 1L, token)) {
                is ApiResult.Success -> result.data
                is ApiResult.Failure -> if (result.statusCode == 404) emptyList() else {
                    ensureSession()
                    PluginRecoveryStatus.replace(mapOf("*" to AppStrings.plugin_recovery_failed))
                    return@withLock result
                }
            }
            ensureSession()
            val pending = locals(account, target)
            val remoteKey = entries.firstOrNull { it.key == ProConfigurationSnapshotKeys.DATA_ENCRYPTION_KEY }
                ?.value?.jsonPrimitive?.content
            if (remoteKey != null) {
                check(pending.none { it.dirtyData } || DataEncryptionKey.encodedOrNull().let { it == null || it == remoteKey })
                check(DataEncryptionKey.replaceFromRemote(remoteKey))
            }
            val dirtyIds = pending.filter { it.pendingInstall || it.dirtyData }.map { it.pluginId }.toSet()
            val backups = linkedMapOf<String, PluginBackupIndex>()
            entries.filter { it.key.startsWith(BACKUP_PREFIX) }.forEach { entry ->
                try {
                    val index = json.decodeFromJsonElement<PluginBackupIndex>(entry.value)
                    require(index.schemaVersion == 1 && entry.key == backupKey(index.pluginId))
                    require(index.dataKey.startsWith(BLOB_PREFIX) && index.digest.matches(Regex("[0-9a-f]{64}")))
                    backups[index.pluginId] = index
                } catch (_: Exception) { errors[entry.key] = AppStrings.plugin_recovery_failed }
            }
            val protectedBackupIds = pending.filter { it.dirtyData && it.appliedBackup == null && it.pluginId in backups }
                .map { it.pluginId }.toSet()
            val records = linkedMapOf<String, PluginInstallRecord>()
            entries.filter { it.key.startsWith(PluginInstallRecord.PREFIX) }.forEach { entry ->
                try {
                    val record = json.decodeFromJsonElement<PluginInstallRecord>(entry.value).validate(entry.key)
                    records[record.pluginId] = record
                    if (record.pluginId !in dirtyIds) save(local(account, target, record.pluginId).copy(record = record))
                } catch (_: Exception) { errors[entry.key] = AppStrings.plugin_recovery_failed }
            }
            host().initialize()
            ensureSession()
            pending.forEach { local ->
                try {
                    ensureSession()
                    var next = settlePendingBlob(local, target, token, entries, ::ensureSession)
                    if (next.pendingInstall) {
                        val record = requireNotNull(next.record).validate()
                        repository.saveDeviceSetting(target, DeviceSettingEntry(PluginInstallRecord.PREFIX + record.pluginId,
                            json.encodeToJsonElement(record)), token).requireSuccess()
                        ensureSession()
                        next = next.copy(pendingInstall = false); save(next)
                    }
                    if (owner(next.pluginId)?.tainted == true) errors[next.pluginId] = AppStrings.plugin_backup_failed
                    if (next.dirtyData && next.pluginId !in protectedBackupIds && owner(next.pluginId) == PluginBusinessOwner(account, target)) {
                        uploadBackup(next, target, token, entries, ::ensureSession)
                        ensureSession()
                    }
                } catch (cancelled: CancellationException) { throw cancelled
                } catch (_: Exception) { errors[local.pluginId] = AppStrings.plugin_backup_failed }
            }
            (records.keys + backups.keys).forEach { id ->
                if (id in dirtyIds && id !in protectedBackupIds) return@forEach
                try {
                    ensureSession()
                    val record = records[id]
                    if (record?.desiredInstalled == false) return@forEach
                    val backup = backups[id]
                    var installed = host().plugins.value[id]
                    val hadInstallation = installed != null
                    val intent = entries.firstOrNull { it.key == PluginInstallRecord.PREFIX + id }
                        ?.let { hash((it.value.toString() + ":" + it.updatedAt).encodeToByteArray()) }
                    if (record?.desiredInstalled == true && (installed == null || isPluginVersionNewer(record.version, installed.manifest.version))) {
                        check(intent == null || local(account, target, id).declinedIntent != intent)
                        val pack = marketplace.descriptor(id, record.versionId).requireSuccess()
                        ensureSession()
                        require(pack.pluginId == id && pack.versionId == record.versionId && pack.version == record.version && pack.canInstall)
                        val needsDataRestore = backup != null && !hadInstallation
                        if (needsDataRestore) {
                            require(backup!!.version == pack.version && backup.publicKey == pack.publicKey)
                            save(local(account, target, id).copy(appliedBackup = null, pendingRestoreEnable = backup.enabled))
                        }
                        val accepted = marketplace.install(pack, token, deferExecution = needsDataRestore) { _, _ -> }.requireSuccess()
                        ensureSession()
                        if (!accepted) {
                            save(local(account, target, id).copy(declinedIntent = intent))
                            error("用户未同意安装")
                        }
                        installed = host().plugins.value[id]
                        if (!hadInstallation) bindOwner(account, target, id)
                        if (!needsDataRestore && owner(id) == PluginBusinessOwner(account, target)) {
                            save(local(account, target, id).copy(dirtyData = true))
                            SyncSnapshotChangeNotifier.onPluginsChanged()
                        }
                    }
                    if (record?.desiredInstalled == true && installed != null) {
                        require(installed.manifest.version == record.version || isPluginVersionNewer(installed.manifest.version, record.version))
                        host().readPackage(id)
                    }
                    if (backup != null && installed != null && isPluginVersionNewer(installed.manifest.version, backup.version)) return@forEach
                    if (backup != null && local(account, target, id).appliedBackup != backup.digest) {
                        require(owner(id).let { it == null || it == PluginBusinessOwner(account, target) })
                        require(installed != null && installed.manifest.version == backup.version && installed.signer?.publicKey == backup.publicKey)
                        val value = entries.single { it.key == backup.dataKey }.value.jsonPrimitive.content
                        require(value.length <= MAX_VALUE_BYTES)
                        val encrypted = Base64.decode(value)
                        require(hash(encrypted) == backup.digest && encrypted.size > AesGcm.NONCE_BYTES + AesGcm.TAG_BYTES)
                        val key = requireNotNull(DataEncryptionKey.encodedOrNull()).let(Base64::decode)
                        val bytes = AesGcm.decrypt(key, encrypted.copyOfRange(0, AesGcm.NONCE_BYTES),
                            encrypted.copyOfRange(AesGcm.NONCE_BYTES, encrypted.size), aad(account, target, id))
                        val data = json.decodeFromString<PluginBusinessSnapshot>(bytes.decodeToString())
                        require(data.pluginId == id && data.version == backup.version && data.publicKey == backup.publicKey)
                        ensureSession()
                        restoreData(data, ::canCommit)
                        ensureSession()
                        bindOwner(account, target, id)
                        save(local(account, target, id).copy(appliedBackup = backup.digest, dirtyData = false))
                    }
                    val restored = local(account, target, id)
                    if (backup != null && restored.appliedBackup == backup.digest && restored.pendingRestoreEnable != null) {
                        if (restored.pendingRestoreEnable) host().setEnabled(id, true)
                        ensureSession()
                        save(restored.copy(pendingRestoreEnable = null))
                    }
                } catch (cancelled: CancellationException) { throw cancelled
                } catch (_: Exception) { errors[id] = AppStrings.plugin_recovery_failed }
            }
            ensureSession()
            PluginRecoveryStatus.replace(errors)
            if (errors.isEmpty()) ApiResult.Success(Unit) else ApiResult.Failure(AppStrings.plugin_recovery_failed)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) {
            if (canCommit()) PluginRecoveryStatus.replace(mapOf("*" to AppStrings.plugin_recovery_failed))
            ApiResult.Failure(AppStrings.plugin_recovery_failed)
        }
    }

    private suspend fun uploadBackup(local: LocalPluginRecovery, target: String, token: String,
        entries: List<DeviceSettingEntry>, ensureSession: () -> Unit) {
        fun ensureOwner() {
            ensureSession()
            check(owner(local.pluginId) == PluginBusinessOwner(local.account, target))
        }
        val installed = host().plugins.value[local.pluginId] ?: return
        if (installed.developmentBuild != null) return
        val data = host().exportBusinessData(local.pluginId, MAX_VALUE_BYTES)
        ensureOwner()
        val nonce = secureRandomBytes(AesGcm.NONCE_BYTES)
        val encrypted = nonce + AesGcm.encrypt(DataEncryptionKey.keyBytes(), nonce, json.encodeToString(data).encodeToByteArray(),
            aad(local.account, target, local.pluginId))
        val value = JsonPrimitive(Base64.encode(encrypted))
        require(json.encodeToString(value).encodeToByteArray().size <= MAX_VALUE_BYTES)
        ensureOwner()
        repository.saveDeviceSetting(target, DeviceSettingEntry(ProConfigurationSnapshotKeys.DATA_ENCRYPTION_KEY,
            JsonPrimitive(requireNotNull(DataEncryptionKey.encodedForSync()))), token).requireSuccess()
        ensureOwner()
        val dataKey = BLOB_PREFIX + Uuid.random().toString()
        val index = PluginBackupIndex(pluginId = data.pluginId, version = data.version, publicKey = data.publicKey,
            dataKey = dataKey, digest = hash(encrypted), enabled = installed.enabled)
        // 先持久记下本次数据版本；响应丢失时重读索引确认，不能盲删可能已提交的数据。
        val previous = entries.firstOrNull { it.key == backupKey(data.pluginId) }?.value?.let {
            runCatching { json.decodeFromJsonElement<PluginBackupIndex>(it) }.getOrNull()
        }
        val chunks = value.content.chunked(6000)
        chunks.forEachIndexed { index, chunk -> settings.putString(payloadKey(local, index), chunk) }
        val staged = local.copy(pendingBlobKey = dataKey, pendingPreviousBlobKey = previous?.dataKey,
            pendingBlobDigest = index.digest, pendingBusinessDigest = snapshotFilesDigest(data),
            pendingBackup = index, pendingPayloadChunks = chunks.size)
        save(staged)
        writePendingCandidate(staged, target, token, ::ensureOwner)
        completePendingBackup(staged, target, token, ::ensureOwner)
    }

    private suspend fun settlePendingBlob(local: LocalPluginRecovery, target: String, token: String,
        entries: List<DeviceSettingEntry>, ensureSession: () -> Unit): LocalPluginRecovery {
        val pendingKey = local.pendingBlobKey ?: return local
        ensureSession()
        val index = entries.firstOrNull { it.key == backupKey(local.pluginId) }?.value?.let {
            json.decodeFromJsonElement<PluginBackupIndex>(it)
        }
        val blob = entries.firstOrNull { it.key == pendingKey }?.value?.jsonPrimitive?.content
        val confirmed = index?.dataKey == pendingKey && index.digest == local.pendingBlobDigest &&
            blob != null && blob.length <= MAX_VALUE_BYTES && hash(Base64.decode(blob)) == index.digest
        // 读取旧索引不能证明旧请求已结束；结果未知时只重发同一密文和索引，不换版本、不盲删。
        if (!confirmed) writePendingCandidate(local, target, token, ensureSession)
        return completePendingBackup(local, target, token, ensureSession)
    }

    private suspend fun writePendingCandidate(local: LocalPluginRecovery, target: String, token: String,
        ensureSession: () -> Unit) {
        val index = requireNotNull(local.pendingBackup)
        require(index.dataKey == local.pendingBlobKey && index.digest == local.pendingBlobDigest)
        require(local.pendingPayloadChunks in 1..16)
        val encoded = (0 until local.pendingPayloadChunks).joinToString("") { index ->
            requireNotNull(settings.getStringOrNull(payloadKey(local, index)))
        }
        require(encoded.length <= MAX_VALUE_BYTES && hash(Base64.decode(encoded)) == index.digest)
        ensureSession()
        repository.batchSaveSettings(listOf(RemoteSettingSave("device", target, index.dataKey, JsonPrimitive(encoded)),
            RemoteSettingSave("device", target, backupKey(local.pluginId), json.encodeToJsonElement(index))), token).requireSuccess()
        ensureSession()
    }

    private suspend fun completePendingBackup(local: LocalPluginRecovery, target: String, token: String,
        ensureSession: () -> Unit): LocalPluginRecovery {
        ensureSession()
        val current = if (host().plugins.value[local.pluginId] == null) null else try {
            snapshotFilesDigest(host().exportBusinessData(local.pluginId, MAX_VALUE_BYTES))
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { "unavailable" }
        val committed = local.copy(appliedBackup = local.pendingBlobDigest,
            dirtyData = local.dirtyData && current != null && current != local.pendingBusinessDigest)
        save(committed)
        local.pendingPreviousBlobKey?.takeIf { it != local.pendingBlobKey }?.let { previous ->
            ensureSession(); deleteBlob(target, previous, token)
        }
        ensureSession()
        val cleared = committed.copy(pendingBlobKey = null, pendingPreviousBlobKey = null,
            pendingBlobDigest = null, pendingBusinessDigest = null, pendingBackup = null, pendingPayloadChunks = 0)
        save(cleared)
        repeat(local.pendingPayloadChunks) { settings.remove(payloadKey(local, it)) }
        return cleared
    }

    private fun payloadKey(local: LocalPluginRecovery, index: Int) = "plugin.buf." +
        hash("${local.account}\u0000${local.target}\u0000${local.pluginId}".encodeToByteArray()) + ".$index"

    private suspend fun deleteBlob(target: String, key: String, token: String) {
        require(key.startsWith(BLOB_PREFIX))
        val result = repository.batchDeleteSettings(listOf(RemoteSettingEntryKey("device", target, key)), token)
        if (result !is ApiResult.Failure || result.statusCode != 404) result.requireSuccess()
    }

    private suspend fun businessIsEmpty(id: String): Boolean = try {
        pluginBusinessSnapshotIsEmpty(host().exportBusinessData(id, MAX_VALUE_BYTES))
    } catch (cancelled: CancellationException) { throw cancelled
    } catch (_: Exception) { false }

    private fun ownerKey(id: String) = "plugin.own." + hash(id.encodeToByteArray())
    private fun owner(id: String): PluginBusinessOwner? = settings.getStringOrNull(ownerKey(id))?.let {
        json.decodeFromString<PluginBusinessOwner>(it).let { value -> if (id in quarantined.value) value.copy(tainted = true) else value }
    }
    private fun bindOwner(account: String, target: String, id: String) {
        val value = PluginBusinessOwner(account, target, tainted = owner(id)?.tainted == true || id in quarantined.value)
        settings.putString(ownerKey(id), json.encodeToString(value))
        if (id in quarantined.value) settings.putString(ownerKey(id), json.encodeToString(value.copy(tainted = true)))
    }

    private fun local(account: String, target: String, id: String): LocalPluginRecovery =
        settings.getStringOrNull(localKey(account, target, id))?.let {
            json.decodeFromString<LocalPluginRecovery>(it).also { value ->
                require(value.account == account && value.target == target && value.pluginId == id)
            }
        } ?: LocalPluginRecovery(account, target, id)
    private fun locals(account: String, target: String): List<LocalPluginRecovery> = settings.keys.filter { it.startsWith(LOCAL_PREFIX) }
        .mapNotNull { settings.getStringOrNull(it)?.let { value -> runCatching { json.decodeFromString<LocalPluginRecovery>(value) }.getOrNull() } }
        .filter { it.account == account && it.target == target }
    private fun save(value: LocalPluginRecovery) = settings.putString(localKey(value.account, value.target, value.pluginId), json.encodeToString(value))
    private fun localKey(account: String, target: String, id: String) = LOCAL_PREFIX + hash("$account\u0000$target\u0000$id".encodeToByteArray())
    private fun backupKey(id: String) = BACKUP_PREFIX + hash(id.encodeToByteArray())
    private fun aad(account: String, target: String, id: String) = "FolderSpan/plugin-backup/v1\u0000$account\u0000$target\u0000$id".encodeToByteArray()
    private fun hash(bytes: ByteArray) = RequestSigner.sha256Hex(bytes)
    private fun <T> ApiResult<T>.requireSuccess(): T = when (this) {
        is ApiResult.Success -> data
        is ApiResult.Failure -> error("插件同步未完成")
    }
}
