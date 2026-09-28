package com.folderspan.service.webui

import com.folderspan.data.file.FileProtocol
import com.folderspan.localization.AppLanguageMode
import com.folderspan.runtime.RuntimeServiceFailures
import com.folderspan.service.mcp.McpServerSettings
import com.folderspan.service.mcp.McpServerSettingsStore
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.automation.McpNetworkFacade
import com.folderspan.service.mcp.automation.McpTaskFacade
import com.folderspan.service.mcp.file.FileConflictPolicy
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.file.toFileSimpleInfo
import com.folderspan.service.mcp.http.McpHttpServiceInterface
import com.folderspan.service.mcp.http.McpHttpServiceLifecycle
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.state.settings.ThemeMode
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class WebUiFacade(
    private val files: McpFileFacade,
    private val tasks: McpTaskFacade,
    private val networks: McpNetworkFacade,
    private val taskSubmitter: FileGatewayTaskSubmitter,
    private val settingsState: SettingsState,
    private val mcpSettingsStore: McpServerSettingsStore,
    private val mcpService: McpHttpServiceInterface,
    private val devices: WebUiDeviceController,
    private val plaintextHttp: () -> Boolean = { true },
    val changes: Flow<List<String>> = emptyFlow(),
) {
    suspend fun apply(
        session: WebUiSession,
        intent: WebUiIntent,
        onProgress: suspend (WebUiEnvelope) -> Unit = {},
    ): WebUiEnvelope {
        if (intent.type in setOf(WebUiIntentType.List, WebUiIntentType.QueryFiles, WebUiIntentType.StreamFiles, WebUiIntentType.FileInfo, WebUiIntentType.FileDetails)) {
            require(intent.path.isNotBlank()) { "path is required" }
        }
        var taskKey = 0L
        val operationSession = session.copy(protocol = intent.protocol, sourceId = intent.sourceId)
        val targetSession = if (intent.targetProtocol.isBlank()) operationSession else session.copy(
            protocol = intent.targetProtocol, sourceId = intent.targetSourceId,
        )
        when (intent.type) {
            WebUiIntentType.Navigate -> {
                val target = operationSession.copy(currentPath = intent.path.ifBlank { defaultPath(operationSession) }, selectedPaths = emptyList())
                val result = snapshot(target, requireListing = true, domains = setOf("files"))
                session.protocol = target.protocol
                session.sourceId = intent.sourceId
                session.currentPath = target.currentPath
                session.selectedPaths = emptyList()
                return WebUiEnvelope(kind = WebUiEnvelopeKind.Result, snapshot = result)
            }
            WebUiIntentType.Select -> session.selectedPaths = intent.selectedPaths
            WebUiIntentType.List -> return WebUiEnvelope(kind = WebUiEnvelopeKind.Result,
                snapshot = snapshot(operationSession.copy(currentPath = intent.path), requireListing = true, domains = setOf("files")))
            WebUiIntentType.QueryFiles -> {
                val page = files.list(locator(operationSession, intent.path), intent.cursor.takeIf(String::isNotEmpty), 100)
                return WebUiEnvelope(kind = WebUiEnvelopeKind.Result, snapshotIncluded = false,
                    resultJson = json.encodeToString(page.items.map { it.toFileSimpleInfo() }), cursor = page.nextCursor.orEmpty())
            }
            WebUiIntentType.StreamFiles -> {
                files.streamEntries(locator(operationSession, intent.path)) { batch ->
                    onProgress(WebUiEnvelope(kind = WebUiEnvelopeKind.Progress, snapshotIncluded = false,
                        resultJson = json.encodeToString(batch.map { it.toFileSimpleInfo() })))
                }
                return WebUiEnvelope(kind = WebUiEnvelopeKind.Result, snapshotIncluded = false, resultJson = "[]")
            }
            WebUiIntentType.FileInfo -> return WebUiEnvelope(kind = WebUiEnvelopeKind.Result, snapshotIncluded = false,
                resultJson = json.encodeToString(files.info(locator(operationSession, intent.path)).toFileSimpleInfo()))
            WebUiIntentType.FileDetails -> return WebUiEnvelope(kind = WebUiEnvelopeKind.Result, snapshotIncluded = false,
                resultJson = json.encodeToString(files.details(locator(operationSession, intent.path))))
            WebUiIntentType.FileRoots -> return WebUiEnvelope(kind = WebUiEnvelopeKind.Result, snapshotIncluded = false,
                resultJson = json.encodeToString(files.roots(FileEndpointRef(FileProtocol.valueOf(intent.protocol), intent.sourceId))))
            WebUiIntentType.SummarizeFiles -> {
                require(intent.sources.isNotEmpty()) { "sources are required" }
                val summary = files.summarize(intent.sources.map { path -> locator(operationSession, path) }) { progress ->
                    onProgress(WebUiEnvelope(kind = WebUiEnvelopeKind.Progress, snapshotIncluded = false,
                        resultJson = json.encodeToString(progress)))
                }
                return WebUiEnvelope(
                    kind = WebUiEnvelopeKind.Result,
                    snapshotIncluded = false,
                    resultJson = json.encodeToString(summary),
                )
            }
            WebUiIntentType.CreateDirectory ->
                files.createDirectory(locator(operationSession, join(operationSession, intent.name.ifBlank { intent.path }, intent.path)))
            WebUiIntentType.CreateFile ->
                files.createFile(locator(operationSession, join(operationSession, intent.name.ifBlank { intent.path }, intent.path)))
            WebUiIntentType.Rename ->
                files.rename(locator(operationSession,
                    if (intent.oldName.isNotEmpty()) join(operationSession, intent.oldName, intent.path)
                    else intent.path.ifBlank { session.currentPath }), intent.name)
            WebUiIntentType.Delete -> {
                val sources = intent.sources.ifEmpty { intent.selectedPaths }.ifEmpty {
                    listOf(intent.path).filter(String::isNotBlank)
                }
                taskKey = taskSubmitter.submitDelete(sources.map { path -> locator(operationSession, path) })
            }
            WebUiIntentType.Copy -> taskKey = taskSubmitter.submitCopy(
                sources = intent.sources.map { path -> locator(operationSession, path) },
                target = locator(targetSession, intent.targetPath.ifBlank { session.currentPath }),
                policy = FileConflictPolicy.Overwrite,
            )
            WebUiIntentType.Move -> taskKey = taskSubmitter.submitMove(
                sources = intent.sources.map { path -> locator(operationSession, path) },
                target = locator(targetSession, intent.targetPath.ifBlank { session.currentPath }),
                policy = FileConflictPolicy.Overwrite,
            )
            WebUiIntentType.PauseTask -> tasks.pause(intent.taskKey)
            WebUiIntentType.ResumeTask -> tasks.resume(intent.taskKey)
            WebUiIntentType.CancelTask -> tasks.cancel(intent.taskKey)
            WebUiIntentType.RetryTask -> {
                if (!taskSubmitter.retryDeleteSources(intent.taskKey)) {
                    tasks.resume(intent.taskKey)
                }
            }
            WebUiIntentType.SetSetting -> applySetting(intent.settingKey, intent.settingValue)
            WebUiIntentType.ConnectNetwork -> networks.connect(intent.networkId)
            WebUiIntentType.ConnectDevice, WebUiIntentType.DisconnectDevice,
            WebUiIntentType.DecideDeviceRequest, WebUiIntentType.DismissDeviceFailure,
            WebUiIntentType.TrustDeviceCertificate -> devices.apply(intent)
            WebUiIntentType.DeviceRoots -> return WebUiEnvelope(kind = WebUiEnvelopeKind.Result, snapshot = snapshot(session, domains = setOf("devices")).copy(endpointRoots = devices.roots(intent.deviceId)))
            WebUiIntentType.ConfigureMcp -> {
                require(intent.mcpPort in 1..65535) { "invalid MCP port" }
                val settings = mcpSettingsStore.write(
                    McpServerSettings(
                        enabled = intent.mcpEnabled,
                        port = intent.mcpPort,
                        lanAccess = intent.mcpLanAccess,
                    ),
                )
                val status = McpHttpServiceLifecycle(mcpService, { settings }).enterForeground()
                check(!settings.enabled || status.running) { status.errorMessage ?: "MCP could not start" }
            }
            WebUiIntentType.Ping -> Unit
            else -> throw IllegalArgumentException("unknown command")
        }
        val domains = when (intent.type) {
            WebUiIntentType.SetSetting -> setOf("settings")
            WebUiIntentType.ConfigureMcp -> setOf("mcp")
            WebUiIntentType.ConnectNetwork -> setOf("networks")
            WebUiIntentType.Copy, WebUiIntentType.Move, WebUiIntentType.Delete,
            WebUiIntentType.PauseTask, WebUiIntentType.ResumeTask, WebUiIntentType.CancelTask,
            WebUiIntentType.RetryTask -> setOf("tasks")
            WebUiIntentType.ConnectDevice, WebUiIntentType.DisconnectDevice,
            WebUiIntentType.DecideDeviceRequest, WebUiIntentType.DismissDeviceFailure,
            WebUiIntentType.TrustDeviceCertificate -> setOf("devices")
            WebUiIntentType.Ping -> intent.domains.toSet().ifEmpty { WEB_UI_SNAPSHOT_DOMAINS }
            else -> setOf("files")
        }
        require(domains.all { it in WEB_UI_SNAPSHOT_DOMAINS }) { "unknown snapshot domain" }
        return WebUiEnvelope(kind = WebUiEnvelopeKind.Result, snapshot = snapshot(session, domains = domains), taskKey = taskKey)
    }

    suspend fun snapshot(session: WebUiSession, requireListing: Boolean = false, domains: Set<String> = WEB_UI_SNAPSHOT_DOMAINS): WebUiSnapshot {
        val path = session.currentPath.ifBlank { defaultPath(session) }
        val listing = if ("files" !in domains) emptyList() else runCatching {
            files.list(locator(session, path), cursor = null, limit = null).items.map { entry ->
                entry.toFileSimpleInfo()
            }
        }.let { result -> if (requireListing) result.getOrThrow() else result.getOrDefault(emptyList()) }
        val mcpSettings = mcpSettingsStore.read()
        val language = settingsState.resolvedAppLanguage.value.toString()
        return WebUiSnapshot(
            sessionId = session.id,
            currentPath = path,
            protocol = session.protocol,
            sourceId = session.sourceId,
            selectedPaths = session.selectedPaths,
            files = listing,
            roots = if ("files" in domains) PathUtils.getRootPaths(FileAccessPermission.Allowed).getOrDefault(emptyList()) else emptyList(),
            pathSeparator = PathUtils.getPathSeparator(),
            homePath = PathUtils.getHomePath(),
            cachePath = PathUtils.getCachePath(),
            tasksJson = if ("tasks" in domains) json.encodeToString(tasks.list(cursor = null, limit = null).items) else "[]",
            networksJson = if ("networks" in domains) json.encodeToString(networks.list(cursor = null, limit = null).items) else "[]",
            settings = if ("settings" in domains) WebUiSettingsSnapshot(
                themeMode = settingsState.themeMode.value.name,
                language = language,
                dynamicColor = settingsState.dynamicColorEnabled.value,
            ) else WebUiSettingsSnapshot(),
            mcp = if ("mcp" in domains) mcpService.status().toWebUiSnapshot(mcpSettings.enabled, mcpSettings.lanAccess) else WebUiMcpSnapshot(),
            plaintextHttp = plaintextHttp(),
            devices = if ("devices" in domains) devices.snapshot() else WebUiDevicesSnapshot(),
            serviceFailures = if ("services" in domains) RuntimeServiceFailures.state.value else emptyMap(),
            populatedDomains = domains.toList(),
        )
    }

    fun locator(session: WebUiSession, path: String): FileLocator {
        val protocol = FileProtocol.valueOf(session.protocol)
        return FileLocator(FileEndpointRef(protocol, session.sourceId), path)
    }

    private fun defaultPath(session: WebUiSession): String {
        return if (session.protocol == "Local") PathUtils.getHomePath() else files.pathSeparator(FileEndpointRef(FileProtocol.valueOf(session.protocol), session.sourceId))
    }

    private fun join(session: WebUiSession, name: String, directory: String): String {
        val parent = directory.ifBlank { session.currentPath.ifBlank { defaultPath(session) } }
        val separator = files.pathSeparator(FileEndpointRef(FileProtocol.valueOf(session.protocol), session.sourceId))
        if (name.startsWith("/") || name.startsWith("\\") || (name.length >= 2 && name[1] == ':')) return name
        return if (parent.endsWith(separator)) parent + name else parent + separator + name
    }

    private fun applySetting(key: String, value: String) {
        when (key) {
            SettingsUtils.KEY_APPEARANCE_THEME_MODE ->
                settingsState.setThemeMode(ThemeMode.valueOf(value))
            SettingsUtils.KEY_APPEARANCE_LANGUAGE ->
                settingsState.setAppLanguageMode(
                    AppLanguageMode.entries
                        .firstOrNull { mode -> mode.name.equals(value, ignoreCase = true) }
                        ?: throw IllegalArgumentException("invalid language"),
                )
            SettingsUtils.KEY_APPEARANCE_DYNAMIC_COLOR ->
                settingsState.setDynamicColorEnabled(value.toBooleanStrict())
            else -> throw IllegalArgumentException("setting is not writable from Web UI")
        }
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
