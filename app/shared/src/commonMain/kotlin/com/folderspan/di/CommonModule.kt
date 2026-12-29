package com.folderspan.di

import app.cash.sqldelight.db.SqlDriver
import com.folderspan.ui.state.main.SyncLocalStore

import com.folderspan.runtime.RuntimeServiceFailures
import kotlinx.coroutines.flow.map
import com.folderspan.proBindings
import com.folderspan.createSettings
import com.folderspan.cleanup.ApplicationDataCleanupState
import com.folderspan.data.file.ShareHistoryStore
import com.folderspan.data.file.TempShareHistoryStore
import com.folderspan.service.DriverFactory
import com.folderspan.service.createDatabase
import com.folderspan.service.bookmark.BookmarkSourceAvailability
import com.folderspan.service.bookmark.ScopedBookmarkRepository
import com.folderspan.service.account.AccountDeviceAutomation
import com.folderspan.service.account.AccountDeviceNonceReplayCache
import com.folderspan.service.account.AccountDeviceTrustRegistry
import com.folderspan.service.account.InMemoryAccountDeviceTrustRegistry
import com.folderspan.service.http.server.PlatformHttpCallbacks
import com.folderspan.service.http.server.HttpShareFileServerInterface
import com.folderspan.service.http.server.SocketClientIPEnum
import com.folderspan.service.http.server.getAllIPAddresses
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadEngine
import com.folderspan.service.http.clipboard.ClipboardUrlDownloader
import com.folderspan.service.http.clipboard.ClipboardUrlShareInspector
import com.folderspan.service.http.clipboard.DefaultClipboardUrlShareInspector
import com.folderspan.service.mcp.McpServerSettingsStore
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.automation.McpAutomationFacade
import com.folderspan.service.mcp.automation.McpCatalogFacade
import com.folderspan.service.mcp.automation.McpDeviceFacade
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.automation.McpFileSharing
import com.folderspan.service.mcp.automation.McpFileSharingFacade
import com.folderspan.service.mcp.automation.McpNetworkFacade
import com.folderspan.service.mcp.automation.McpShareAddressProvider
import com.folderspan.service.mcp.automation.McpSyncFacade
import com.folderspan.service.mcp.automation.McpTaskFacade
import com.folderspan.service.mcp.file.FileContentReader
import com.folderspan.service.mcp.file.FileContentWriter
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileGatewayTransferCoordinator
import com.folderspan.service.mcp.file.FolderSpanFileEndpointResolver
import com.folderspan.service.mcp.http.McpAllowedHostProvider
import com.folderspan.service.mcp.http.McpHttpRequestHandler
import com.folderspan.service.mcp.http.McpHttpSecurityPolicy
import com.folderspan.service.mcp.http.McpHttpService
import com.folderspan.service.mcp.http.McpHttpServiceInterface
import com.folderspan.service.mcp.http.mcpAdvertisedHosts
import com.folderspan.service.mcp.protocol.RawMcpStreamableHttpTransport
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationStore
import com.folderspan.service.mcp.tools.McpToolRegistry
import com.folderspan.service.mcp.tools.McpSettingsAccess
import com.folderspan.service.mcp.tools.McpServiceAccess
import com.folderspan.service.mcp.tools.McpDeviceAccessService
import com.folderspan.service.mcp.tools.McpShareAccess
import com.folderspan.service.mcp.tools.McpDownloadAccess
import com.folderspan.service.mcp.tools.McpPluginHost
import com.folderspan.service.mcp.tools.McpAccountHost
import com.folderspan.service.mcp.tools.McpMaintenanceAccess
import com.folderspan.service.mcp.tools.McpUpdateCheck
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DevicePermissionState
import com.folderspan.ui.state.device.DeviceRoleState
import com.folderspan.ui.state.device.DeviceSettingsState
import com.folderspan.ui.state.file.*
import com.folderspan.ui.state.main.*
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.currentAppVersion
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.dsl.module

val commonModule = module {
    single {
        val settings = createSettings()
        SettingsUtils.init(settings)
        settings
    }
}

val commonScreenModule = module {
    single { MainState() }
    single<TaskFailureResultStore> { TempTaskFailureResultStore() }
    single<TaskRuntimePersistenceStore> { TempTaskRuntimePersistenceStore() }
    single<SyncTaskStore> { TempSyncTaskStore() }
    single<ShareHistoryStore> { TempShareHistoryStore() }
    single { TaskState(get(), get()) }
    single { NotificationState() }
    single { DrawerState(get()) }
    single { CrashState(get()) }
    single { DeviceState() }
    single<AccountDeviceTrustRegistry> { InMemoryAccountDeviceTrustRegistry() }
    single { AccountDeviceNonceReplayCache() }
    single<AccountDeviceAutomation> { get<DeviceState>() }
    single { NetworkState(get()) }
    single { SyncState(get()) }
    single { FileState() }
    single { HomeState() }
    single<ClipboardUrlDownloader> { ClipboardUrlDownloadEngine() }
    single<ClipboardUrlShareInspector> { DefaultClipboardUrlShareInspector() }
    single<ClipboardUrlDownloadResultPresenter> {
        val fileState = get<FileState>()
        ClipboardUrlDownloadResultPresenter { staged ->
            if (ClipboardUrlShareFiles.add(staged)) {
                fileState.mainScope.launch { fileState.openSystemShareFiles() }
                true
            } else {
                false
            }
        }
    }
    single {
        ClipboardUrlDownloadCoordinator(
            engine = get(),
            taskState = get(),
            resultPresenter = get(),
        )
    }
    single { FileFilterState(get()) }
    single { FileOperationState() }
    single<BookmarkSourceAvailability> {
        BookmarkSourceAvailability { scope ->
            when (scope.protocol) {
                com.folderspan.data.file.FileProtocol.Local -> true
                com.folderspan.data.file.FileProtocol.Device ->
                    get<DeviceState>().devices.any { device -> device.id == scope.sourceId }
                com.folderspan.data.file.FileProtocol.Share ->
                    get<DeviceState>().shares.any { share -> share.id == scope.sourceId }
                com.folderspan.data.file.FileProtocol.Network ->
                    get<NetworkState>().connectedNetworks.any { network -> network.protocolId == scope.sourceId }
            }
        }
    }
    single { ScopedBookmarkRepository(get(), get()) }
    single {
        FileBookmarkState(
            repository = get(),
            currentDesk = { get<FileState>().deskType.value },
        )
    }
    single { FileFavoriteState() }
    single { FileRecentState() }
    single { FileShareState() }
    single { SettingsState(get()) }
    proBindings()
    single { ApplicationDataCleanupState() }
    single { DeviceRoleState(get(), get<SqlDriver>()) }
    single { DevicePermissionState(get()) }
    single { DeviceSettingsState(get()) }
    single { DeviceCertificateState(get()) }

    single { McpServerSettingsStore() }
    single { McpTokenRepository(get(), driver = get()) }
    single { McpOperationStore(get(), get<SqlDriver>()) }
    single { McpApprovalQueue(get(), get(), get<FileState>().mainScope) }
    single { FolderSpanFileEndpointResolver(get(), get()).resolver }
    single { FileContentReader(get()) }
    single { FileContentWriter(get()) }
    single { FileGatewayTransferCoordinator(get()) }
    single {
        FileGatewayTaskSubmitter(
            taskState = get(),
            coordinator = get(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
    single<HttpShareFileServerInterface> { get<FileShareState>().httpServer }
    single<McpShareAddressProvider> {
        McpShareAddressProvider { getAllIPAddresses(SocketClientIPEnum.ALL).ifEmpty { listOf("localhost") } }
    }
    single<McpFileSharing> { McpFileSharingFacade(get(), get(), get(), get(), get()) }
    single { McpCatalogFacade(get(), get(), get()) }
    single { McpTaskFacade(get()) }
    single { McpDeviceFacade(get()) }
    single { McpNetworkFacade(get()) }
    single { McpSyncFacade(get()) }
    single { McpFileFacade(get(), get(), get(), get(), get()) }
    single { McpAutomationFacade(get(), get(), get(), get(), get(), get()) }
    single { McpSettingsAccess(get(), get<DrawerState>(), get()) }
    single {
        val koin = getKoin()
        McpServiceAccess(get(), get()) { koin.get<McpHttpServiceInterface>().status() }
    }
    single { McpDeviceAccessService(get(), get<SqlDriver>(), get(), get(), get()) }
    single { McpShareAccess(get(), get()) }
    single { McpDownloadAccess(get(), get(), get()) }
    single { McpMaintenanceAccess(get<TaskState>(), getOrNull<McpUpdateCheck>()) }
    single {
        McpToolRegistry(get(), operations = get(), approvals = get(), settings = get(),
            services = get(), deviceAccess = get(), shares = get(), tokens = get(),
            downloads = get(), plugins = getOrNull<McpPluginHost>(), account = getOrNull<McpAccountHost>(),
            maintenance = get())
    }
    single { RawMcpStreamableHttpTransport(get(), serverVersion = currentAppVersion()) }
    single<McpAllowedHostProvider> {
        McpAllowedHostProvider {
            val lanAccess = get<McpServerSettingsStore>().read().lanAccess
            mcpAdvertisedHosts(
                lanAccess = lanAccess,
                lanAddresses = if (lanAccess) getAllIPAddresses(SocketClientIPEnum.ALL) else emptyList(),
            ).map { item -> item.removePrefix("[").removeSuffix("]") }.toSet()
        }
    }
    single { McpHttpSecurityPolicy(get()) }
    single { McpHttpRequestHandler(get(), get(), get()) }
    single<McpHttpServiceInterface> {
        val handler = get<McpHttpRequestHandler>()
        McpHttpService(PlatformHttpCallbacks(handler::handle, handler::clearSessions))
    }
}

val commonDatabaseModule = module {
    single<SqlDriver> { DriverFactory().createDriver() }
    single { createDatabase(get<SqlDriver>()) }
    single { SyncLocalStore(get(), get<SqlDriver>()) }
}
