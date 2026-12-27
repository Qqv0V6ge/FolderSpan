package com.folderspan.di

import com.folderspan.AppBuildConfig
import com.folderspan.pluginStorageAccount
import com.folderspan.pluginCurrentUserProvider
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.FileEndpointPermissions
import com.folderspan.service.path.ScopedDirectoryChannel
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.main.SyncState
import com.folderspan.ui.screen.plugin.PluginManageScreen
import com.folderspan.ui.screen.settings.SettingsScreen
import com.folderspan.ui.screen.task.TaskListScreen
import kotlinx.coroutines.flow.MutableStateFlow
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.screen.plugin.PendingPluginDevelopmentPages
import com.folderspan.ui.screen.plugin.PluginProcessRuntimeCoordinator
import com.folderspan.ui.screen.plugin.closePluginWindow
import com.folderspan.ui.screen.plugin.runPluginProcessRuntime
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.*
import org.koin.core.qualifier.named
import org.koin.dsl.module

private val pluginScope = named("pluginScope")

val pluginModule = module {
    single(pluginScope) { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    single { PluginConsentController() }
    single {
        PluginDeviceDirectories(get(), share = { id ->
            val devices = getKoin().get<DeviceState>()
            val session = devices.shares.toList().singleOrNull {
                it.id == id && it.protocol == com.folderspan.data.main.share.ShareProtocol.Remote
            }?.session?.takeIf { it.isActive } ?: throw PluginApiException("not_connected", "Share disconnected")
            session.scopedRead ?: throw PluginApiException("unsupported", "No scoped share reader")
        }, network = { id ->
            val networks = getKoin().get<NetworkState>()
            val entry = networks.connectedEntries.toList().singleOrNull {
                pluginSourceId(com.folderspan.data.file.FileProtocol.Network, it.network.protocolId) == id
            }
                ?: throw PluginApiException("not_connected", "Network disconnected")
            PluginNetworkConnection(entry, { FileEndpointPermissions.from(entry.network.menuPermission) },
                entry.network::restrictedDirectory)
        }) { id, write ->
            val devices = getKoin().get<DeviceState>()
            val device = devices.resolveConnectedDevice(id)?.takeIf { it.id == id && it.token.isNotBlank() }
                ?: throw PluginApiException("not_connected", "Device disconnected")
            val connection = device.pathClient as? ScopedDirectoryChannel
                ?: throw PluginApiException("unsupported", "No scoped device session")
            val rights = FileEndpointPermissions.from(device.menuPermission)
            if (!rights.read || write && !rights.write) throw PluginApiException("permission_denied", "Device role changed")
            connection
        }
    }
    single { PluginFilePickerController() }
    single { PendingPluginDevelopmentPages() }
    single {
        PluginProcessRuntimeCoordinator(get(pluginScope), SettingsUtils.welcomeAgreementAccepted) { foreground, onReady ->
            runPluginProcessRuntime(
                settings = get(), repository = get(), manager = get(), development = get(),
                scheduler = get(), storage = get(), host = get(), foreground = foreground, onReady = onReady,
                taskState = get(), deviceState = get(), networkState = get(), fileState = get(),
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
        PluginRepository(get(), consent::confirm, { id -> get<PluginRuntimeManager>().stop(id) }, consent::confirmDirectories,
            installationReview = consent::reviewInstallation, mediaProfile = ::pluginStorageAccount, deviceDirectories = get())
    }
    single { PluginTransferTasks(get(), get()) }
    single {
        val tasks = get<PluginTransferTasks>()
        PluginFileApi(get(), tasks, tasks::transfer)
    }
    // Platform modules may bind a verified dynamic gateway. Without one the bridge remains fail-closed.
    single<PluginProviderFileApiGateway> { PluginProviderFileApiGateway(get(), get()) }
    single<PluginProviderDynamicGateway> { get<PluginProviderFileApiGateway>() }
    single { PluginProviderServiceRegistry() }
    single<PluginProviderHostAdapter> {
        PluginProviderHostBridge(get(), get(), dynamicGateway = get(), serviceRegistry = getOrNull())
    }
    single { PluginAppearance() }
    single {
        val koin = getKoin()
        val appearance = get<PluginAppearance>()
        val language = get<SettingsState>().resolvedAppLanguage
        val coordinator = get<PluginProcessRuntimeCoordinator>()
        PluginHostEnvironment(systemInfo = {
            val visible = coordinator.isForeground
            appearance.snapshot.value.copy(
                language = language.value.languageTag,
                foreground = visible,
                connected = koin.getOrNull<SyncState>()?.networkAvailable ?: pluginPlatformConnected(),
                targets = if (visible && koin.getOrNull<MainState>()?.navigator != null)
                    setOf("settings", "tasks", "plugins") else emptySet(),
            )
        }, disk = ::pluginLocalDisk)
    }
    single<PluginSystemServiceAdapter> {
        val koin = getKoin()
        PluginSystemServiceHostBridge(openTarget = { target ->
            withContext(Dispatchers.Main.immediate) {
                val main = koin.getOrNull<MainState>() ?: return@withContext false
                if (main.navigator == null || !koin.get<PluginProcessRuntimeCoordinator>().isForeground) return@withContext false
                when (target) {
                    "settings" -> main.requestOpenScreen(SettingsScreen())
                    "tasks" -> main.requestOpenScreen(TaskListScreen)
                    "plugins" -> main.requestOpenScreen(PluginManageScreen)
                    else -> return@withContext false
                }
                true
            }
        }, closePluginPage = { pluginId, pageId ->
            closePluginWindow(pluginId, pageId)
        }, deviceActions = PluginDeviceActionGateway { deviceId, action ->
            DeviceStatePluginDeviceActionGateway(koin.get<DeviceState>()).call(deviceId, action)
        })
    }
    single {
        val language = get<SettingsState>().resolvedAppLanguage
        PluginHostApi(get(), get(), get(pluginScope), get(), log = { id, message -> get<PluginRuntimeManager>().appendLog(id, "error", message) }, endpoints = get(),
            language = { language.value.languageTag }, storageCoordinator = get(), currentUser = pluginCurrentUserProvider(), filePicker = get(),
            environment = get(),
            systemServices = get(), providerHost = get())
    }
    single {
        val host = get<PluginHostApi>()
        PluginRuntimeManager(get(), get(pluginScope), host::call, host::stop, language = get<SettingsState>().resolvedAppLanguage).also { manager ->
            get<PluginProviderServiceRegistry>().registerRuntimeAdapters(get(), manager)
            host.bindExtensionInvoker(manager::invokeFromPlugin)
        }
    }
    single {
        val manager = get<PluginRuntimeManager>()
        PluginAlarmScheduler(get(), manager::send, { id, message -> manager.appendLog(id, "error", message) })
    }
    single {
        val consent = get<PluginConsentController>()
        PluginDevelopmentManager(get(), get(), get(pluginScope), consent::confirm, endpoints = get(), directoryConsent = consent::confirmDirectories,
            language = get<SettingsState>().resolvedAppLanguage, cloudOrigin = AppBuildConfig.PLUGIN_DEVELOPMENT_ORIGIN,
            currentUser = pluginCurrentUserProvider(), environment = get(), filePicker = get())
    }
}


internal class PluginAppearance {
    val snapshot = MutableStateFlow(PluginSystemInfoSnapshot())
}
