package com.folderspan.localization

import com.folderspan.permission.PermissionIds
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import strings.AppStrings

object LocalizedMessageKeys {
    const val TASK_DEVICE_OFFLINE = "task.device_offline"
    const val TASK_CANCELLED = "task.cancelled"
    const val TASK_REQUEST_TIMEOUT = "task.request_timeout"
    const val TASK_SHARE_SESSION_EXPIRED = "task.share_session_expired"
    const val TASK_OPERATION_FAILED = "task.operation_failed"
    const val TASK_PERMISSION_DENIED = "task.permission_denied"

    const val NOTIFICATION_DEVICE_CONNECT_TITLE = "notification.device_connect.title"
    const val NOTIFICATION_DEVICE_CONNECT_BODY = "notification.device_connect.body"
    const val NOTIFICATION_DEVICE_SHARE_TITLE = "notification.device_share.title"
    const val NOTIFICATION_DEVICE_SHARE_BODY = "notification.device_share.body"
    const val NOTIFICATION_LINK_SHARE_TITLE = "notification.link_share.title"
    const val NOTIFICATION_LINK_SHARE_BODY = "notification.link_share.body"
    const val NOTIFICATION_LINK_UPLOAD_TITLE = "notification.link_upload.title"
    const val NOTIFICATION_LINK_UPLOAD_BODY = "notification.link_upload.body"
    const val NOTIFICATION_PERMISSION_TITLE = "notification.permission.title"
    const val NOTIFICATION_PERMISSION_BODY = "notification.permission.body"
    const val NOTIFICATION_PERMISSION_BODY_WITH_ITEMS = "notification.permission.body_with_items"
    const val CATEGORY_DEVICE = "category.device"
    const val CATEGORY_SHARE = "category.share"
    const val CATEGORY_PERMISSION = "category.permission"
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LocalizedMessage(
    @ProtoNumber(1) val key: String,
    @ProtoNumber(2) val args: Map<String, String> = emptyMap(),
    @ProtoNumber(3) val fallbackDetail: String? = null,
) {
    fun render(): String {
        val rendered = when (key) {
            LocalizedMessageKeys.TASK_DEVICE_OFFLINE -> AppStrings.message_task_device_offline
            LocalizedMessageKeys.TASK_CANCELLED -> AppStrings.message_task_cancelled
            LocalizedMessageKeys.TASK_REQUEST_TIMEOUT -> AppStrings.message_task_request_timeout
            LocalizedMessageKeys.TASK_SHARE_SESSION_EXPIRED -> AppStrings.message_task_share_session_expired
            LocalizedMessageKeys.TASK_OPERATION_FAILED -> AppStrings.message_task_operation_failed
            LocalizedMessageKeys.TASK_PERMISSION_DENIED -> {
                val detail = args["detail"].orEmpty()
                if (detail.isBlank()) {
                    AppStrings.message_task_permission_denied
                } else {
                    AppStrings.message_task_permission_denied_with_detail.format(detail = detail)
                }
            }

            LocalizedMessageKeys.NOTIFICATION_DEVICE_CONNECT_TITLE ->
                AppStrings.notification_device_connect_title

            LocalizedMessageKeys.NOTIFICATION_DEVICE_CONNECT_BODY ->
                AppStrings.notification_device_connect_body.format(
                    deviceName = args["deviceName"].orEmpty(),
                )

            LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_TITLE ->
                AppStrings.notification_device_share_title

            LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_BODY ->
                AppStrings.notification_device_share_body.format(
                    deviceName = args["deviceName"].orEmpty(),
                )

            LocalizedMessageKeys.NOTIFICATION_LINK_SHARE_TITLE ->
                AppStrings.notification_link_share_title

            LocalizedMessageKeys.NOTIFICATION_LINK_SHARE_BODY ->
                AppStrings.notification_link_share_body.format(
                    deviceName = args["deviceName"].orEmpty(),
                )

            LocalizedMessageKeys.NOTIFICATION_LINK_UPLOAD_TITLE ->
                AppStrings.notification_link_upload_title

            LocalizedMessageKeys.NOTIFICATION_LINK_UPLOAD_BODY ->
                AppStrings.notification_link_upload_body.format(
                    deviceName = args["deviceName"].orEmpty(),
                )

            LocalizedMessageKeys.NOTIFICATION_PERMISSION_TITLE ->
                AppStrings.notification_permission_title

            LocalizedMessageKeys.NOTIFICATION_PERMISSION_BODY ->
                AppStrings.notification_permission_body

            LocalizedMessageKeys.NOTIFICATION_PERMISSION_BODY_WITH_ITEMS ->
                AppStrings.notification_permission_body_with_items.format(
                    items = renderPermissionItems(),
                )

            LocalizedMessageKeys.CATEGORY_DEVICE -> AppStrings.notification_category_device
            LocalizedMessageKeys.CATEGORY_SHARE -> AppStrings.notification_category_share
            LocalizedMessageKeys.CATEGORY_PERMISSION -> AppStrings.notification_category_permission
            else -> null
        }
        return rendered ?: fallbackDetail.orEmpty()
    }

    private fun renderPermissionItems(): String {
        val ids = args["permissionIds"]
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        if (ids.isEmpty()) return args["items"].orEmpty()
        val titles = ids.map { id ->
            when (id) {
                PermissionIds.ReadExternalStorage -> AppStrings.permission_storage_title
                PermissionIds.AllFilesAccess -> AppStrings.permission_all_files_title
                PermissionIds.Notifications -> AppStrings.permission_notifications_title
                PermissionIds.BatteryOptimization -> AppStrings.permission_battery_title
                PermissionIds.Shizuku -> AppStrings.permission_shizuku_title
                PermissionIds.Root -> AppStrings.permission_root_title
                PermissionIds.LoginStartup -> AppStrings.permission_login_startup_title
                else -> id
            }
        }
        val preview = titles.take(3).joinToString(AppStrings.list_separator)
        return if (titles.size > 3) {
            AppStrings.notification_permission_more_items.format(
                items = preview,
                count = (titles.size - 3).toString(),
            )
        } else {
            preview
        }
    }

    companion object {
        fun fromLegacy(text: String?): LocalizedMessage? {
            val legacy = text?.trim().orEmpty()
            if (legacy.isEmpty()) return null
            return when (legacy) {
                "设备离线" -> LocalizedMessage(LocalizedMessageKeys.TASK_DEVICE_OFFLINE)
                "任务已取消" -> LocalizedMessage(LocalizedMessageKeys.TASK_CANCELLED)
                "请求超时，请检查连接状态" ->
                    LocalizedMessage(LocalizedMessageKeys.TASK_REQUEST_TIMEOUT)

                "共享会话已失效" ->
                    LocalizedMessage(LocalizedMessageKeys.TASK_SHARE_SESSION_EXPIRED)

                "操作失败" -> LocalizedMessage(LocalizedMessageKeys.TASK_OPERATION_FAILED)
                "没有权限" -> LocalizedMessage(LocalizedMessageKeys.TASK_PERMISSION_DENIED)
                "设备连接请求" ->
                    LocalizedMessage(LocalizedMessageKeys.NOTIFICATION_DEVICE_CONNECT_TITLE)

                "设备分享请求" ->
                    LocalizedMessage(LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_TITLE)

                "链接访问请求" ->
                    LocalizedMessage(LocalizedMessageKeys.NOTIFICATION_LINK_SHARE_TITLE)

                "上传权限请求" ->
                    LocalizedMessage(LocalizedMessageKeys.NOTIFICATION_LINK_UPLOAD_TITLE)

                "权限提醒" -> LocalizedMessage(LocalizedMessageKeys.NOTIFICATION_PERMISSION_TITLE)
                "设备" -> LocalizedMessage(LocalizedMessageKeys.CATEGORY_DEVICE)
                "分享" -> LocalizedMessage(LocalizedMessageKeys.CATEGORY_SHARE)
                "权限" -> LocalizedMessage(LocalizedMessageKeys.CATEGORY_PERMISSION)
                else -> recognizedLegacyPattern(legacy)
                    ?: LocalizedMessage(key = "", fallbackDetail = text)
            }
        }

        private fun recognizedLegacyPattern(legacy: String): LocalizedMessage? {
            Regex("""^(.+) 请求与您建立连接。$""").matchEntire(legacy)?.let { match ->
                return LocalizedMessage(
                    key = LocalizedMessageKeys.NOTIFICATION_DEVICE_CONNECT_BODY,
                    args = mapOf("deviceName" to match.groupValues[1]),
                )
            }
            Regex("""^(.+) 请求向您发送文件或文件夹。$""").matchEntire(legacy)?.let { match ->
                return LocalizedMessage(
                    key = LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_BODY,
                    args = mapOf("deviceName" to match.groupValues[1]),
                )
            }
            Regex("""^(.+) 请求通过链接访问分享内容。$""").matchEntire(legacy)?.let { match ->
                return LocalizedMessage(
                    key = LocalizedMessageKeys.NOTIFICATION_LINK_SHARE_BODY,
                    args = mapOf("deviceName" to match.groupValues[1]),
                )
            }
            Regex("""^(.+) 请求上传文件或文件夹。$""").matchEntire(legacy)?.let { match ->
                return LocalizedMessage(
                    key = LocalizedMessageKeys.NOTIFICATION_LINK_UPLOAD_BODY,
                    args = mapOf("deviceName" to match.groupValues[1]),
                )
            }
            return null
        }
    }
}

fun LocalizedMessage?.renderOrLegacy(legacy: String): String {
    val rendered = this?.render().orEmpty()
    return rendered.ifBlank { legacy }
}
