package com.folderspan.service.webui

import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.localization.AppLanguageMode
import com.folderspan.service.mcp.automation.McpTaskDto
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.state.settings.ThemeMode
import kotlinx.serialization.json.Json

object WebUiSnapshotBinder {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun apply(
        snapshot: WebUiSnapshot,
        fileState: FileState,
        settingsState: SettingsState,
        taskState: TaskState = fileState.taskState,
    ) {
        WebUiAttachment.applyHostPaths(snapshot)
        if (snapshot.includes("settings")) applySettings(snapshot.settings, settingsState)
        if (snapshot.includes("tasks")) applyTasks(snapshot.tasksJson, taskState)
    }

    private fun applySettings(settings: WebUiSettingsSnapshot, settingsState: SettingsState) {
        settingsState.applyWebUiAppearance(
            theme = ThemeMode.entries.firstOrNull { it.name.equals(settings.themeMode, ignoreCase = true) },
            language = AppLanguageMode.entries.firstOrNull {
                it.name.equals(settings.language, ignoreCase = true) || it.toString().equals(settings.language, ignoreCase = true)
            },
            dynamicColor = settings.dynamicColor,
        )
    }

    private fun applyTasks(tasksJson: String, taskState: TaskState) {
        val remote = runCatching { json.decodeFromString<List<McpTaskDto>>(tasksJson) }.getOrDefault(emptyList())
            .mapNotNull(::toTask)
        taskState.applyWebUiTasks(remote)
    }

    private fun toTask(dto: McpTaskDto): Task? {
        val type = TaskType.entries.firstOrNull { item -> item.name.equals(dto.type, ignoreCase = true) }
            ?: return null
        val status = StatusEnum.entries.firstOrNull { item -> item.name.equals(dto.status, ignoreCase = true) }
            ?: StatusEnum.LOADING
        return Task(
            taskType = type,
            key = dto.id,
            status = status,
            values = dto.values,
            protocol = dto.protocol,
            protocolId = dto.sourceId,
        )
    }
}
