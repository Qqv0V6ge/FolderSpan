package com.folderspan.pro.di

import com.folderspan.pro.core.network.AccountLifecycleRequestPlugin
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.datastore.AccountDeletionRecoveryStore
import com.folderspan.pro.domain.usecase.AccountSyncOwnership
import com.folderspan.pro.domain.usecase.AccountDeletionController
import com.folderspan.pro.domain.usecase.currentAccountIdentity
import com.folderspan.pro.core.network.KEY_PRO_API_HEADER_OVERRIDE
import com.folderspan.pro.core.network.attachmentDownloadHttpClient
import com.folderspan.pro.core.network.cache.FileApiResponseCacheStore
import com.folderspan.pro.core.network.decodeProApiHeaderOverride
import com.folderspan.pro.core.network.httpClient
import com.folderspan.pro.data.remote.api.FeedbackApiService
import com.folderspan.pro.data.remote.api.PluginApiService
import com.folderspan.pro.data.remote.api.PluginDeveloperApiService
import com.folderspan.pro.data.remote.api.SettingApiService
import com.folderspan.pro.data.remote.api.UserApiService
import com.folderspan.pro.data.repository.DefaultAccountManagementRepository
import com.folderspan.pro.data.repository.DefaultAuthRepository
import com.folderspan.pro.data.repository.DefaultFeedbackRepository
import com.folderspan.pro.data.repository.DefaultPluginRepository
import com.folderspan.pro.data.repository.DefaultSettingRepository
import com.folderspan.pro.data.repository.DefaultUserRepository
import com.folderspan.pro.domain.repository.FeedbackRepository
import com.folderspan.pro.domain.repository.MarketplaceRepository
import com.folderspan.pro.data.remote.api.MarketplaceApiService
import com.folderspan.pro.domain.repository.SettingRepository
import com.folderspan.pro.domain.repository.UserRepository
import com.folderspan.pro.domain.usecase.DefaultConfigurationSnapshots
import com.folderspan.pro.domain.usecase.DefaultSyncSnapshots
import com.folderspan.pro.domain.usecase.DeviceSettingsSyncService
import com.folderspan.pro.domain.usecase.PluginDeviceSettingsSync
import com.folderspan.pro.core.network.runtimeDeviceIdentity
import com.folderspan.pro.domain.usecase.FeedbackSessionService
import com.folderspan.ui.state.main.DrawerState
import com.folderspan.ui.state.settings.SettingsState
import com.russhwolf.settings.Settings
import io.ktor.client.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import com.folderspan.pro.core.datastore.SessionManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

class AppServices(
    val settings: Settings,
    val client: HttpClient = httpClient(),
    val attachmentDownloadClient: HttpClient = attachmentDownloadHttpClient(),
) : KoinComponent {
    private val syncOwnership = AccountSyncOwnership(settings)
    private val lifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val guardedClient = client.config { install(AccountLifecycleRequestPlugin) { controller = { accountDeletionController } } }
    val accountDeletionController: AccountDeletionController by lazy {
        AccountDeletionController(userRepository, AccountDeletionRecoveryStore(settings), GatewayConfig().baseUrl.trimEnd('/'))
    }
    private val apiResponseCacheStore = FileApiResponseCacheStore()
    val userApiService: UserApiService = UserApiService(guardedClient, cacheStore = apiResponseCacheStore)
    val pluginApiService: PluginApiService = PluginApiService(guardedClient, cacheStore = apiResponseCacheStore)
    val pluginDeveloperApiService: PluginDeveloperApiService = PluginDeveloperApiService(guardedClient)
    val settingApiService: SettingApiService = SettingApiService(
        guardedClient,
        cacheStore = apiResponseCacheStore,
        headerOverrideProvider = { settings.proApiHeaderOverride() },
    )
    val feedbackApiService: FeedbackApiService = FeedbackApiService(
        client = guardedClient,
        attachmentDownloadClient = attachmentDownloadClient,
    )
    val authRepository: DefaultAuthRepository = DefaultAuthRepository(userApiService)
    val userRepository: UserRepository = DefaultUserRepository(userApiService)
    private val marketplaceApiService = MarketplaceApiService(guardedClient)
    val accountManagementRepository = DefaultAccountManagementRepository(pluginDeveloperApiService, pluginApiService, marketplaceApiService, settings)
    val pluginRepository: MarketplaceRepository = DefaultPluginRepository(pluginApiService, marketplaceApiService,
        attachmentDownloadClient, settings, onInstalled = { pack, token -> pluginDeviceSettingsSync.installed(pack, token) }) {
        get<com.folderspan.plugin.PluginRepository>()
    }
    val settingRepository: SettingRepository = DefaultSettingRepository(settingApiService)
    val feedbackRepository: FeedbackRepository = DefaultFeedbackRepository(feedbackApiService)
    val feedbackSessionService: FeedbackSessionService = FeedbackSessionService(feedbackRepository, userRepository)
    val syncSnapshots: DefaultSyncSnapshots = DefaultSyncSnapshots(settings)
    val configurationSnapshots: DefaultConfigurationSnapshots = DefaultConfigurationSnapshots()
    val pluginDeviceSettingsSync = PluginDeviceSettingsSync(settings, settingRepository,
        DefaultPluginRepository(pluginApiService, marketplaceApiService, attachmentDownloadClient, settings) {
            get<com.folderspan.plugin.PluginRepository>()
        }, { get<com.folderspan.plugin.PluginRepository>() },
        { settings.proApiHeaderOverride()?.deviceKey ?: runtimeDeviceIdentity().key },
        canSync = { token -> syncOwnership.canUse() && accountDeletionController.ensureWritable(token) },
        generationProvider = { SessionManager.generation },
        lifecycleAllows = { token -> currentAccountIdentity(accountDeletionController.origin)?.let { accountDeletionController.access.canWrite(it) } == true && SessionManager.currentToken() == token })
    val deviceSettingsSyncService: DeviceSettingsSyncService = DeviceSettingsSyncService(
        repository = settingRepository,
        requestHeaderDeviceKeyProvider = { settings.proApiHeaderOverride()?.deviceKey },
        syncSnapshots = syncSnapshots,
        pluginSync = pluginDeviceSettingsSync,
        configurationSnapshots = configurationSnapshots.providers,
        onSettingsApplied = { reloadAppSettingStates() },
        canSync = { token -> syncOwnership.canUse() && accountDeletionController.ensureWritable(token) },
        generationProvider = { SessionManager.generation },
        sessionMatches = { token -> SessionManager.currentToken() == token && syncOwnership.canUse() },
    )

    init {
        listOf(userApiService, pluginApiService, pluginDeveloperApiService, settingApiService, feedbackApiService, marketplaceApiService).forEach { api ->
            api.lifecycleIdentity = { currentAccountIdentity(accountDeletionController.origin) }
            api.onLifecycleFailure = { identity, key ->
                accountDeletionController.access.restrict(identity, key == AccountDeletionController.Expired)
                lifecycleScope.launch { accountDeletionController.refresh() }
            }
        }
    }

    fun close() {
        lifecycleScope.cancel()
        guardedClient.close()
        client.close()
        if (attachmentDownloadClient !== client) attachmentDownloadClient.close()
    }
}

private fun Settings.proApiHeaderOverride() =
    decodeProApiHeaderOverride(getString(KEY_PRO_API_HEADER_OVERRIDE, ""))

private fun KoinComponent.optionalSettingsState(): SettingsState? =
    runCatching { get<SettingsState>() }.getOrNull()

private fun KoinComponent.optionalDrawerState(): DrawerState? =
    runCatching { get<DrawerState>() }.getOrNull()

private fun KoinComponent.reloadAppSettingStates() {
    optionalSettingsState()?.reloadFromSettings()
    optionalDrawerState()?.reloadFromSettings()
}
