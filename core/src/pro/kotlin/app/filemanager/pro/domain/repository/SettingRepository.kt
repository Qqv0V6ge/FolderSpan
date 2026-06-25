package app.filemanager.pro.domain.repository

import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.domain.model.CloneSettingTargetCommand
import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.domain.model.DeviceSettingEntry
import app.filemanager.pro.domain.model.RemoteSettingEntryKey
import app.filemanager.pro.domain.model.RemoteSettingSave

interface SettingRepository {
    suspend fun listDeviceTargets(token: String): JsonResult =
        ApiResult.Failure("Setting target listing is not supported.")

    suspend fun listSettings(type: String, targetId: String, timestamp: Long, token: String): ApiResult<List<DeviceSettingEntry>> =
        ApiResult.Failure("Setting listing is not supported.")

    suspend fun saveSetting(type: String, targetId: String, entry: DeviceSettingEntry, token: String): JsonResult =
        ApiResult.Failure("Setting save is not supported.")

    suspend fun batchSaveSettings(items: List<RemoteSettingSave>, token: String): JsonResult =
        ApiResult.Failure("Batch setting save is not supported.")

    suspend fun batchDeleteSettings(items: List<RemoteSettingEntryKey>, token: String): JsonResult =
        ApiResult.Failure("Batch setting delete is not supported.")

    suspend fun listDeviceSettings(targetId: String, timestamp: Long, token: String): ApiResult<List<DeviceSettingEntry>> =
        listSettings(type = "device", targetId = targetId, timestamp = timestamp, token = token)

    suspend fun saveDeviceSetting(targetId: String, entry: DeviceSettingEntry, token: String): JsonResult =
        saveSetting(type = "device", targetId = targetId, entry = entry, token = token)

    suspend fun cloneTargetSettings(command: CloneSettingTargetCommand, token: String): JsonResult =
        ApiResult.Failure("Setting target clone is not supported.")

    suspend fun deleteTargetSettings(type: String, targetId: String, token: String): JsonResult =
        ApiResult.Failure("Setting target delete is not supported.")
}
