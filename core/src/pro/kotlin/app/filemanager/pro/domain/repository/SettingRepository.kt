package app.filemanager.pro.domain.repository

import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.domain.model.CloneSettingTargetCommand
import app.filemanager.pro.domain.model.DeviceSettingEntry
import app.filemanager.pro.domain.model.RemoteSettingEntryKey
import app.filemanager.pro.domain.model.RemoteSettingSave

interface SettingRepository {
    suspend fun listDeviceTargets(token: String): JsonResult =
        ApiResult.Failure("暂时无法读取可用设置，请稍后重试。")

    suspend fun listSettings(type: String, targetId: String, timestamp: Long, token: String): ApiResult<List<DeviceSettingEntry>> =
        ApiResult.Failure("暂时无法读取设置，请稍后重试。")

    suspend fun saveSetting(type: String, targetId: String, entry: DeviceSettingEntry, token: String): JsonResult =
        ApiResult.Failure("暂时无法保存设置，请稍后重试。")

    suspend fun batchSaveSettings(items: List<RemoteSettingSave>, token: String): JsonResult =
        ApiResult.Failure("暂时无法批量保存设置，请稍后重试。")

    suspend fun batchDeleteSettings(items: List<RemoteSettingEntryKey>, token: String): JsonResult =
        ApiResult.Failure("暂时无法批量删除设置，请稍后重试。")

    suspend fun listDeviceSettings(targetId: String, timestamp: Long, token: String): ApiResult<List<DeviceSettingEntry>> =
        listSettings(type = "device", targetId = targetId, timestamp = timestamp, token = token)

    suspend fun saveDeviceSetting(targetId: String, entry: DeviceSettingEntry, token: String): JsonResult =
        saveSetting(type = "device", targetId = targetId, entry = entry, token = token)

    suspend fun cloneTargetSettings(command: CloneSettingTargetCommand, token: String): JsonResult =
        ApiResult.Failure("暂时无法复制设置，请稍后重试。")

    suspend fun deleteTargetSettings(type: String, targetId: String, token: String): JsonResult =
        ApiResult.Failure("暂时无法删除设置，请稍后重试。")
}
