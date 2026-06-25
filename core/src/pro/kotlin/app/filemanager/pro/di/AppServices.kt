package app.filemanager.pro.di

import app.filemanager.pro.core.network.KEY_PRO_API_HEADER_OVERRIDE
import app.filemanager.pro.core.network.cache.FileApiResponseCacheStore
import app.filemanager.pro.core.network.decodeProApiHeaderOverride
import app.filemanager.pro.core.network.httpClient
import app.filemanager.pro.data.remote.api.PluginApiService
import app.filemanager.pro.data.remote.api.SettingApiService
import app.filemanager.pro.data.remote.api.UserApiService
import app.filemanager.pro.data.repository.DefaultAuthRepository
import app.filemanager.pro.data.repository.DefaultPluginRepository
import app.filemanager.pro.data.repository.DefaultSettingRepository
import app.filemanager.pro.data.repository.DefaultUserRepository
import app.filemanager.pro.domain.repository.PluginRepository
import app.filemanager.pro.domain.repository.SettingRepository
import app.filemanager.pro.domain.repository.UserRepository
import app.filemanager.pro.domain.usecase.DefaultConfigurationSnapshots
import app.filemanager.pro.domain.usecase.DefaultSyncSnapshots
import app.filemanager.pro.domain.usecase.DeviceSettingsSyncService
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.settings.SettingsState
import com.russhwolf.settings.Settings
import io.ktor.client.*
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

class AppServices(
    val settings: Settings,
    val client: HttpClient = httpClient(),
) : KoinComponent {
    private val apiResponseCacheStore = FileApiResponseCacheStore()
    val userApiService: UserApiService = UserApiService(client, cacheStore = apiResponseCacheStore)
    val pluginApiService: PluginApiService = PluginApiService(client, cacheStore = apiResponseCacheStore)
    val settingApiService: SettingApiService = SettingApiService(
        client,
        cacheStore = apiResponseCacheStore,
        headerOverrideProvider = { settings.proApiHeaderOverride() },
    )
    val authRepository: DefaultAuthRepository = DefaultAuthRepository(userApiService)
    val userRepository: UserRepository = DefaultUserRepository(userApiService)
    val pluginRepository: PluginRepository = DefaultPluginRepository(pluginApiService)
    val settingRepository: SettingRepository = DefaultSettingRepository(settingApiService)
    val syncSnapshots: DefaultSyncSnapshots = DefaultSyncSnapshots()
    val configurationSnapshots: DefaultConfigurationSnapshots = DefaultConfigurationSnapshots()
    val deviceSettingsSyncService: DeviceSettingsSyncService = DeviceSettingsSyncService(
        repository = settingRepository,
        requestHeaderDeviceKeyProvider = { settings.proApiHeaderOverride()?.deviceKey },
        syncSnapshots = syncSnapshots,
        configurationSnapshots = configurationSnapshots.providers,
        onSettingsApplied = { reloadAppSettingStates() },
    )

    fun close() {
        client.close()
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
