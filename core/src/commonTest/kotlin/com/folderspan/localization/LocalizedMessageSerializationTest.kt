package com.folderspan.localization

import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.ui.state.main.Notification
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskRetryEntry
import com.folderspan.ui.state.main.TaskRetryStage
import com.folderspan.ui.state.main.TaskType
import io.github.skeptick.libres.LibresSettings
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalSerializationApi::class)
class LocalizedMessageSerializationTest {
    @AfterTest
    fun resetLanguage() {
        LibresSettings.languageCode = "en"
    }

    @Test
    fun legacyTaskPayloadWithoutLocalizationFieldsStillDecodes() {
        val legacy = LegacyTask(
            taskType = TaskType.Copy,
            key = 7L,
            status = StatusEnum.FAILURE,
            result = mapOf("/tmp/a" to "设备离线"),
        )

        val decoded = ProtoBuf.decodeFromByteArray<Task>(
            ProtoBuf.encodeToByteArray(LegacyTask.serializer(), legacy),
        )

        assertEquals(legacy.result, decoded.result)
        assertTrue(decoded.resultMessages.isEmpty())
        LibresSettings.languageCode = "en"
        assertEquals("Device offline", decoded.resultMessage("/tmp/a", "设备离线"))

        LibresSettings.languageCode = "zhHans"
        assertEquals("设备离线", decoded.resultMessage("/tmp/a", "设备离线"))
    }

    @Test
    fun keyedOnlyNotificationRendersUsingCurrentLanguage() {
        val source = Notification(
            id = 1L,
            title = "",
            message = "",
            localizedTitle = LocalizedMessage(
                LocalizedMessageKeys.NOTIFICATION_DEVICE_CONNECT_TITLE,
            ),
            localizedMessage = LocalizedMessage(
                LocalizedMessageKeys.NOTIFICATION_DEVICE_CONNECT_BODY,
                args = mapOf("deviceName" to "Laptop"),
            ),
        )
        val decoded = ProtoBuf.decodeFromByteArray<Notification>(
            ProtoBuf.encodeToByteArray(source),
        )

        LibresSettings.languageCode = "en"
        assertEquals("Device connection request", decoded.displayTitle())
        assertEquals("Laptop wants to connect to you.", decoded.displayMessage())
    }

    @Test
    fun serverFailureNotificationRendersUsingCurrentLanguage() {
        val source = Notification(
            id = 2L,
            title = "",
            message = "",
            category = "",
            localizedTitle = LocalizedMessage(
                key = LocalizedMessageKeys.NOTIFICATION_SERVER_START_FAILURE_TITLE,
                args = mapOf(
                    "service" to LocalizedMessageValues.SERVER_SERVICE_FILE_SHARING,
                ),
            ),
            localizedMessage = LocalizedMessage(
                key = LocalizedMessageKeys.NOTIFICATION_SERVER_PORT_IN_USE_BODY,
                args = mapOf("port" to "12040"),
            ),
            localizedCategory = LocalizedMessage(LocalizedMessageKeys.CATEGORY_SERVICE),
        )
        val decoded = ProtoBuf.decodeFromByteArray<Notification>(
            ProtoBuf.encodeToByteArray(source),
        )

        LibresSettings.languageCode = "en"
        assertEquals("File sharing service failed to start", decoded.displayTitle())
        assertEquals(
            "Port 12040 is already in use. Change the port in Settings and try again, or close the app using it.",
            decoded.displayMessage(),
        )
        assertEquals("Service", decoded.displayCategory())

        LibresSettings.languageCode = "zhHans"
        assertEquals("文件共享服务启动失败", decoded.displayTitle())
        assertEquals(
            "端口 12040 已被占用，请在设置中更换端口后重试，或关闭占用端口的应用。",
            decoded.displayMessage(),
        )
        assertEquals("服务", decoded.displayCategory())
    }

    @Test
    fun persistedLegacyServerFailureNotificationMigratesAtRenderTime() {
        val source = Notification(
            id = 3L,
            title = "File sharing service启动失败",
            message = "端口 12040 已被占用，请在设置中更换端口后重试，或关闭占用端口的应用。",
            category = "服务",
            localizedTitle = LocalizedMessage(
                key = "",
                fallbackDetail = "File sharing service启动失败",
            ),
            localizedMessage = LocalizedMessage(
                key = "",
                fallbackDetail = "端口 12040 已被占用，请在设置中更换端口后重试，或关闭占用端口的应用。",
            ),
            localizedCategory = LocalizedMessage(
                key = "",
                fallbackDetail = "服务",
            ),
        )
        val decoded = ProtoBuf.decodeFromByteArray<Notification>(
            ProtoBuf.encodeToByteArray(source),
        )

        LibresSettings.languageCode = "en"
        assertEquals("File sharing service failed to start", decoded.displayTitle())
        assertEquals(
            "Port 12040 is already in use. Change the port in Settings and try again, or close the app using it.",
            decoded.displayMessage(),
        )
        assertEquals("Service", decoded.displayCategory())
    }

    @Test
    fun deviceShareResultMessagesRenderUsingCurrentLanguage() {
        val title = LocalizedMessage(
            LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_FAILURE_TITLE,
        )
        val message = LocalizedMessage(
            key = LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_FAILURE_BODY_WITH_DETAIL,
            args = mapOf(
                "deviceName" to "Laptop",
                "reason" to "Connection refused",
            ),
        )

        LibresSettings.languageCode = "en"
        assertEquals("Failed to connect to device share", title.render())
        assertEquals("Unable to connect to Laptop: Connection refused", message.render())

        LibresSettings.languageCode = "zhHans"
        assertEquals("设备分享连接失败", title.render())
        assertEquals("无法连接到 Laptop: Connection refused", message.render())
    }

    @Test
    fun mixedTaskPayloadPrefersLocalizedMessage() {
        val source = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.FAILURE,
            result = mapOf("/tmp/a" to "设备离线"),
            resultMessages = mapOf(
                "/tmp/a" to LocalizedMessage(LocalizedMessageKeys.TASK_DEVICE_OFFLINE),
            ),
        )
        val decoded = ProtoBuf.decodeFromByteArray<Task>(
            ProtoBuf.encodeToByteArray(source),
        )

        LibresSettings.languageCode = "en"
        assertEquals("Device offline", decoded.resultMessage("/tmp/a", "设备离线"))
    }

    @Test
    fun formattedArgumentsRoundTrip() {
        val message = LocalizedMessage(
            key = LocalizedMessageKeys.NOTIFICATION_LINK_UPLOAD_BODY,
            args = mapOf("deviceName" to "Phone"),
        )
        val decoded = ProtoBuf.decodeFromByteArray<LocalizedMessage>(
            ProtoBuf.encodeToByteArray(message),
        )

        LibresSettings.languageCode = "zhHans"
        assertEquals("Phone 请求上传文件或文件夹。", decoded.render())
    }

    @Test
    fun permissionArgumentsRenderInCurrentLanguage() {
        val message = LocalizedMessage(
            key = LocalizedMessageKeys.NOTIFICATION_PERMISSION_BODY_WITH_ITEMS,
            args = mapOf(
                "permissionIds" to "all_files_access,notifications",
            ),
        )

        LibresSettings.languageCode = "en"
        assertTrue(message.render().contains("All files access"))
        assertTrue(message.render().contains("Notification permission"))

        LibresSettings.languageCode = "zhHans"
        assertTrue(message.render().contains("所有文件访问"))
        assertTrue(message.render().contains("通知权限"))
    }

    @Test
    fun recognizedLegacyMessageMigratesLazily() {
        val migrated = assertNotNull(LocalizedMessage.fromLegacy("设备离线"))

        assertEquals(LocalizedMessageKeys.TASK_DEVICE_OFFLINE, migrated.key)
        LibresSettings.languageCode = "en"
        assertEquals("Device offline", migrated.render())
    }

    @Test
    fun unknownLegacyMessageRetainsOriginalFallback() {
        val migrated = assertNotNull(LocalizedMessage.fromLegacy("远端返回：E_CUSTOM"))

        assertEquals("", migrated.key)
        assertEquals("远端返回：E_CUSTOM", migrated.render())
    }

    @Test
    fun unknownLegacyFailurePreservesOriginalDetail() {
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.FAILURE,
            result = mapOf("/tmp/a" to "创建父目录失败"),
        )

        LibresSettings.languageCode = "en"
        assertEquals("创建父目录失败", task.resultMessage("/tmp/a", "创建父目录失败"))

        LibresSettings.languageCode = "zhHans"
        assertEquals("创建父目录失败", task.resultMessage("/tmp/a", "创建父目录失败"))
    }

    @Test
    fun localizedNotificationPreservesFailureDetail() {
        val message = LocalizedMessage(
            key = LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_FAILURE_BODY_WITH_DETAIL,
            args = mapOf(
                "deviceName" to "Laptop",
                "reason" to "远端路径不存在",
            ),
        )

        LibresSettings.languageCode = "en"
        assertEquals("Unable to connect to Laptop: 远端路径不存在", message.render())

        LibresSettings.languageCode = "zhHans"
        assertEquals("无法连接到 Laptop: 远端路径不存在", message.render())
    }

    @Test
    fun retryEntryStoresLegacyAndStructuredFailureTogether() {
        val source = TaskRetryEntry(
            entryKey = "retry",
            taskType = TaskType.Copy,
            stage = TaskRetryStage.COPY,
        ).withFailureMessage("请求超时，请检查连接状态")
        val decoded = ProtoBuf.decodeFromByteArray<TaskRetryEntry>(
            ProtoBuf.encodeToByteArray(source),
        )

        assertEquals("请求超时，请检查连接状态", decoded.failureMessage)
        assertEquals(
            LocalizedMessageKeys.TASK_REQUEST_TIMEOUT,
            decoded.localizedFailureMessage?.key,
        )
    }

    @Serializable
    private data class LegacyTask(
        @ProtoNumber(1) val taskType: TaskType,
        @ProtoNumber(2) val key: Long,
        @ProtoNumber(3) val status: StatusEnum,
        @ProtoNumber(4) val values: Map<String, String> = emptyMap(),
        @ProtoNumber(5) val result: Map<String, String> = emptyMap(),
        @ProtoNumber(6) val protocol: FileProtocol = FileProtocol.Local,
        @ProtoNumber(7) val protocolId: String = "",
        @ProtoNumber(8) val retryEntries: List<TaskRetryEntry> = emptyList(),
        @ProtoNumber(9) val activeResults: Map<String, String> = emptyMap(),
    )
}
