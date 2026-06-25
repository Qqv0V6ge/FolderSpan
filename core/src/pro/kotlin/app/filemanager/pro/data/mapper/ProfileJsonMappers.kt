package app.filemanager.pro.data.mapper

import app.filemanager.pro.data.mapper.intValue
import app.filemanager.pro.data.mapper.longValue
import app.filemanager.pro.data.mapper.stringValue
import app.filemanager.pro.presentation.screen.profile.UserDeviceViewData
import app.filemanager.pro.presentation.screen.profile.UserDevicesPayload
import app.filemanager.pro.presentation.screen.profile.UserProfileViewData
import app.filemanager.pro.core.common.apiDataOrSelf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

fun JsonElement.toUserProfileViewData(): UserProfileViewData? {
    val data = apiDataOrSelf() as? JsonObject ?: return null
    val name = data.stringValue("name").orEmpty().ifBlank { "未命名用户" }
    val email = data.stringValue("email").orEmpty().ifBlank { "未提供邮箱" }
    val uuid = data.stringValue("uuid").orEmpty().ifBlank { "未提供 UUID" }

    return UserProfileViewData(
        uuid = uuid,
        name = name,
        email = email,
        avatar = data.stringValue("avatar"),
        signature = data.stringValue("signature"),
        status = data.intValue("status"),
    )
}

fun JsonElement.toUserDevicesPayload(): UserDevicesPayload? {
    val data = apiDataOrSelf() as? JsonObject ?: return null
    val items = (data["devices"] as? JsonArray)
        ?.mapNotNull { element -> element.toUserDeviceViewData() }
        .orEmpty()

    return UserDevicesPayload(
        devices = items,
        total = data.intValue("total") ?: items.size,
    )
}

private fun JsonElement.toUserDeviceViewData(): UserDeviceViewData? {
    val obj = this as? JsonObject ?: return null
    val id = obj.longValue("id") ?: return null
    val deviceType = obj.stringValue("device_type") ?: return null
    val deviceName = obj.stringValue("device_name") ?: return null
    val deviceKey = obj.stringValue("device_key") ?: return null
    val createdAt = obj.longValue("created_at") ?: 0L

    return UserDeviceViewData(
        id = id,
        deviceType = deviceType,
        deviceName = deviceName,
        deviceKey = deviceKey,
        createdAt = createdAt,
    )
}
