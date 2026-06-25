package app.filemanager.pro.data.remote.dto

import app.filemanager.pro.core.network.defaultJson
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement

@Serializable
data class SettingEntryKey(
    val type: String,
    val targetId: String,
    val key: String,
)

@Serializable
data class SettingSaveRequest(
    val type: String,
    val targetId: String,
    val key: String,
    val value: JsonElement,
) {
    companion object {
        fun <T> fromSerializable(
            type: String,
            targetId: String,
            key: String,
            value: T,
            serializer: SerializationStrategy<T>,
            json: Json = defaultJson,
        ): SettingSaveRequest =
            SettingSaveRequest(
                type = type,
                targetId = targetId,
                key = key,
                value = json.encodeToJsonElement(serializer, value),
            )
    }
}

@Serializable
data class SettingBatchSaveRequest(
    val items: List<SettingSaveRequest>,
)

@Serializable
data class SettingBatchDeleteRequest(
    val items: List<SettingEntryKey>,
)

@Serializable
data class SettingDeleteTargetRequest(
    val type: String,
    val targetId: String,
)

@Serializable
data class SettingCloneTargetRequest(
    val type: String,
    val sourceTargetId: String,
    val targetId: String,
    val name: String,
    val description: String? = null,
    val subType: String? = null,
)

data class SettingListQuery(
    val type: String,
    val targetId: String,
    val timestamp: Long,
)

data class SettingTargetQuery(
    val type: String,
    val keyword: String? = null,
    val page: Int? = null,
    val pageSize: Int? = null,
)
