package app.filemanager.pro.data.mapper

import app.filemanager.pro.core.common.apiDataOrSelf
import app.filemanager.pro.presentation.screen.profile.SettingTargetViewData
import app.filemanager.pro.presentation.screen.profile.SettingTargetsPayload
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

fun JsonElement.toSettingTargetsPayload(): SettingTargetsPayload? {
    val data = apiDataOrSelf()
    val records = when (data) {
        is JsonArray -> data
        is JsonObject -> data.arrayValue("records")
            ?: data.arrayValue("items")
            ?: data.arrayValue("list")
            ?: JsonArray(emptyList())

        else -> return null
    }
    val targets = records.mapNotNull { it.toSettingTargetViewData() }
    return SettingTargetsPayload(
        targets = targets,
        total = (data as? JsonObject)?.intValue("total") ?: targets.size,
    )
}

private fun JsonElement.toSettingTargetViewData(): SettingTargetViewData? {
    val obj = this as? JsonObject ?: return null
    val id = obj.stringValue("targetId")
        ?: obj.stringValue("id")
        ?: obj.stringValue("uuid")
        ?: obj.stringValue("deviceKey")
        ?: obj.stringValue("device_key")
        ?: return null
    return SettingTargetViewData(
        id = id,
        name = obj.stringValue("name")
            ?: obj.stringValue("deviceName")
            ?: obj.stringValue("device_name")
            ?: obj.stringValue("title")
            ?: obj.stringValue("label")
            ?: "未命名设备目标",
        deviceKey = obj.stringValue("deviceKey") ?: obj.stringValue("device_key"),
        type = obj.stringValue("type")
            ?: obj.stringValue("deviceType")
            ?: obj.stringValue("device_type"),
        subType = obj.stringValue("subType")
            ?: obj.stringValue("sub_type"),
        description = obj.stringValue("description") ?: obj.stringValue("summary"),
    )
}
