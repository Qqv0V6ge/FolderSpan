package com.folderspan

import com.folderspan.plugin.*
import com.folderspan.service.message.deviceMessageSha256
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.isUnauthorized
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.data.remote.api.SettingApiService
import com.folderspan.pro.data.remote.dto.SettingBatchSaveRequest
import com.folderspan.pro.data.remote.dto.SettingListQuery
import com.folderspan.pro.data.remote.dto.SettingSaveRequest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

internal class PluginStorageTransport(
    private val api: SettingApiService,
    private val session: () -> AuthSession? = SessionManager::currentSession,
) : PluginStorageSyncTransport {
    override suspend fun read(pluginId: String, ticket: PluginStorageTicket): PluginStorageTransferResult<List<PluginStorageRemoteEntry>> {
        val account = session()?.takeIf { !it.userUuid.isNullOrBlank() && it.accessToken.isNotBlank() && it.userUuid?.encodeToByteArray()?.deviceMessageSha256() == ticket.space }
            ?: return failure(PluginStorageSyncProblem.Authentication)
        val entries = linkedMapOf<String, PluginStorageRemoteEntry>()
        var page = 1
        try {
            while (true) {
                if (session()?.userUuid != account.userUuid) return failure(PluginStorageSyncProblem.Authentication)
                when (val result = api.listSettings(SettingListQuery("plugin", pluginId, 1, page, 100), account.accessToken)) {
                    is ApiResult.Failure -> {
                        if (page == 1 && result.apiCode == 40400 && result.messageKey == "common.not_found") {
                            return PluginStorageTransferResult.Success(emptyList())
                        }
                        return failure(result.problem())
                    }
                    is ApiResult.Success -> {
                        val root = result.data as? JsonObject ?: return failure(PluginStorageSyncProblem.InvalidRemote)
                        val data = (root["data"] ?: root) as? JsonObject ?: return failure(PluginStorageSyncProblem.InvalidRemote)
                        val pageSize = (data["pageSize"] as? JsonPrimitive)?.intOrNull ?: 100
                        if (pageSize !in 1..100) return failure(PluginStorageSyncProblem.InvalidRemote)
                        val list = data["list"] as? JsonArray ?: return failure(PluginStorageSyncProblem.InvalidRemote)
                        val total = (data["total"] as? JsonPrimitive)?.longOrNull ?: return failure(PluginStorageSyncProblem.InvalidRemote)
                        if (total < 0 || total > 1000 || list.size > 100 || (list.isEmpty() && (page - 1) * pageSize.toLong() < total)) {
                            return failure(PluginStorageSyncProblem.InvalidRemote)
                        }
                        for (item in list) {
                            val entry = parseEntry(item) ?: PluginStorageRemoteEntry("", "", "", JsonNull)
                            entries[entry.key] = entry
                        }
                        if (page * pageSize.toLong() >= total) return PluginStorageTransferResult.Success(entries.values.toList())
                        page++
                    }
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { return failure(PluginStorageSyncProblem.Network) }
    }

    private fun parseEntry(value: JsonElement): PluginStorageRemoteEntry? {
        val entry = value as? JsonObject ?: return null
        fun string(key: String) = (entry[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return PluginStorageRemoteEntry(string("type") ?: return null, string("targetId") ?: return null,
            string("key") ?: return null, entry["value"] ?: return null)
    }

    override suspend fun upload(pluginId: String, ticket: PluginStorageTicket, entries: List<PluginStorageRemoteEntry>): PluginStorageTransferResult<Unit> {
        require(entries.size in 1..100)
        require(entries.all { PluginStorageWire.decode(pluginId, it) != null })
        val account = session()?.takeIf { !it.userUuid.isNullOrBlank() && it.accessToken.isNotBlank() && it.userUuid?.encodeToByteArray()?.deviceMessageSha256() == ticket.space }
            ?: return failure(PluginStorageSyncProblem.Authentication)
        return try {
            when (val result = api.batchSaveSettings(SettingBatchSaveRequest(entries.map {
                SettingSaveRequest("plugin", pluginId, it.key, it.value)
            }), account.accessToken)) {
                is ApiResult.Success -> {
                    val root = result.data as? JsonObject ?: return failure(PluginStorageSyncProblem.InvalidRemote)
                    val data = (root["data"] ?: root) as? JsonObject ?: return failure(PluginStorageSyncProblem.InvalidRemote)
                    val list = data["list"] as? JsonArray ?: return failure(PluginStorageSyncProblem.InvalidRemote)
                    val acknowledged = list.mapNotNull(::parseEntry)
                    if ((data["total"] as? JsonPrimitive)?.intOrNull != entries.size || acknowledged.size != entries.size ||
                        acknowledged.map { it.key }.toSet() != entries.map { it.key }.toSet() ||
                        acknowledged.any { PluginStorageWire.decode(pluginId, it) == null }) {
                        failure(PluginStorageSyncProblem.InvalidRemote)
                    } else PluginStorageTransferResult.Success(Unit)
                }
                is ApiResult.Failure -> failure(result.problem())
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failure(PluginStorageSyncProblem.Network) }
    }

    private fun ApiResult.Failure.problem() = when {
        cause is SerializationException -> PluginStorageSyncProblem.InvalidRemote
        isUnauthorized() -> PluginStorageSyncProblem.Authentication
        apiCode == 42900 || statusCode == 429 || messageKey == "setting.quota_exceeded" -> PluginStorageSyncProblem.Quota
        apiCode?.let { it < 50000 } == true -> PluginStorageSyncProblem.InvalidRemote
        (statusCode ?: 500) >= 500 -> PluginStorageSyncProblem.Network
        else -> PluginStorageSyncProblem.InvalidRemote
    }
    private fun failure(problem: PluginStorageSyncProblem) = PluginStorageTransferResult.Failure(problem)
}
