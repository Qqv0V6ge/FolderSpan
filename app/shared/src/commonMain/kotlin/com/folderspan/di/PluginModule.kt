package com.folderspan.di

import com.folderspan.AppBuildConfig
import com.folderspan.pluginStorageAccount
import com.folderspan.pluginCurrentUserProvider
import com.folderspan.data.StatusEnum
import com.folderspan.plugin.*
import com.folderspan.service.mcp.tools.McpPluginHost
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileGatewayTransferCoordinator
import com.folderspan.service.mcp.file.FileTransferReport
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.screen.plugin.PendingPluginDevelopmentPages
import com.folderspan.ui.screen.plugin.PluginProcessRuntimeCoordinator
import com.folderspan.ui.screen.plugin.runPluginProcessRuntime
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.qualifier.named
import org.koin.dsl.module

private val pluginScope = named("pluginScope")

val pluginModule = module {
    single(pluginScope) { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    single { PluginConsentController() }
    single<McpPluginHost> { McpInstalledPlugins(get(), get(), get(), get(), get(), get(), get(), get()) }
    single { PluginFilePickerController() }
    single { PendingPluginDevelopmentPages() }
    single {
        PluginProcessRuntimeCoordinator(get(pluginScope), SettingsUtils.welcomeAgreementAccepted) { foreground, onReady ->
            runPluginProcessRuntime(
                settings = get(), repository = get(), manager = get(), development = get(),
                scheduler = get(), storage = get(), host = get(), foreground = foreground, onReady = onReady,
            )
        }
    }
    single {
        val devices = get<DeviceState>()
        val networks = get<NetworkState>()
        PluginEndpointApi { pluginEndpointSources(devices, networks) }
    }
    single<PluginBlobStore> { createPluginBlobStore() }
    single {
        PluginStorageCoordinator(get(), get(pluginScope), { id, error ->
            get<PluginRepository>().storageFailed(id, error)
            get<PluginRuntimeManager>().appendLog(id, "error", "Plugin storage write failed")
        }, ::pluginStorageAccount, initiallyReady = false)
    }
    single {
        val consent = get<PluginConsentController>()
        PluginRepository(get(), consent::confirm, { id -> get<PluginRuntimeManager>().stop(id) }, consent::confirmDirectories, mediaProfile = ::pluginStorageAccount)
    }
    single {
        val submitter = get<FileGatewayTaskSubmitter>()
        val tasks = get<TaskState>()
        PluginFileApi(get()) { move, sources, target, conflict, resolver ->
            val coordinator = FileGatewayTransferCoordinator(resolver)
            val id = if (move) submitter.submitMove(sources, target, conflict, coordinator) else submitter.submitCopy(sources, target, conflict, coordinator)
            try {
                while (true) {
                    val task = tasks.getTask(id) ?: throw PluginApiException("cancelled", "File task was removed")
                    if (tasks.isTaskCancelled(id)) throw PluginApiException("cancelled", "File task was cancelled")
                    if (task.status == StatusEnum.SUCCESS || task.status == StatusEnum.FAILURE) {
                        val report = task.values["mcpTransferReport"]?.let { Json.decodeFromString<FileTransferReport>(it) }
                            ?: throw PluginApiException("io_error", "File task failed")
                        return@PluginFileApi buildJsonObject {
                            put("taskId", id); put("succeeded", report.copiedCount); put("skipped", report.skippedCount)
                            put("failed", report.failedCount + report.sourceDeleteFailedCount)
                        }
                    }
                    delay(100)
                }
                @Suppress("UNREACHABLE_CODE") error("Unreachable task state")
            } catch (cancelled: CancellationException) {
                tasks.getTask(id)?.let(tasks::requestCancel)
                throw cancelled
            }
        }
    }
    single {
        val language = get<SettingsState>().resolvedAppLanguage
        PluginHostApi(get(), get(), get(pluginScope), get(), log = { id, message -> get<PluginRuntimeManager>().appendLog(id, "error", message) }, endpoints = get(),
            language = { language.value.languageTag }, storageCoordinator = get(), currentUser = pluginCurrentUserProvider(), filePicker = get())
    }
    single {
        val host = get<PluginHostApi>()
        PluginRuntimeManager(get(), get(pluginScope), host::call, host::stop, language = get<SettingsState>().resolvedAppLanguage)
    }
    single {
        val manager = get<PluginRuntimeManager>()
        PluginAlarmScheduler(get(), manager::send, { id, message -> manager.appendLog(id, "error", message) })
    }
    single {
        val consent = get<PluginConsentController>()
        PluginDevelopmentManager(get(), get(), get(pluginScope), consent::confirm, endpoints = get(), directoryConsent = consent::confirmDirectories,
            language = get<SettingsState>().resolvedAppLanguage, cloudOrigin = AppBuildConfig.PLUGIN_DEVELOPMENT_ORIGIN,
            currentUser = pluginCurrentUserProvider(), filePicker = get())
    }
}
