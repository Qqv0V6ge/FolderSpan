package com.folderspan

import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginBusinessChangeKind
import com.folderspan.plugin.PluginRuntimeManager
import com.folderspan.plugin.PluginStorageCoordinator
import com.folderspan.plugin.PluginStorageSyncService
import com.folderspan.plugin.UnavailablePluginOnlineAuthorization
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.di.AppServices
import com.folderspan.utils.LogKit
import com.russhwolf.settings.Settings
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal fun pluginStorageAccount(): String? = SessionManager.currentSession()?.userUuid?.takeIf(String::isNotBlank)

/** 账号由调用方的正式启动流程载入，避免无界面启动重复推进账号代次。 */
internal suspend fun runPluginStorageRuntime(
    settings: Settings,
    repository: PluginRepository,
    runtime: PluginRuntimeManager,
    coordinator: PluginStorageCoordinator,
    foreground: Flow<Boolean>,
    onReady: () -> Unit = {},
): Unit = coroutineScope {
    val services = AppServices(settings)
    repository.onlineAuthorization = services.pluginOnlineAuthorization
    val sync = PluginStorageSyncService(coordinator, PluginStorageTransport(services.settingApiService), this,
        repository::verifyInstalledStorage, { id, error -> repository.storageFailed(id, error) },
        { id, message -> runtime.appendLog(id, "warn", message) })
    try {
        coordinator.selectAccount(pluginStorageAccount())
        sync.start()
        onReady()
        launch { repository.plugins.collect { sync.installed(it.keys) } }
        launch {
            val seen = mutableMapOf<String, Long>()
            repository.businessChanges.collect { changes ->
                changes.forEach { (id, change) ->
                    if (seen[id] != change.revision && change.kind == PluginBusinessChangeKind.Installed) sync.request(id)
                    seen[id] = change.revision
                }
            }
        }
        launch { foreground.collect(sync::foreground) }
        SessionManager.session.map { it?.userUuid to it?.accessToken }.distinctUntilChanged().collect { (account, _) ->
            try {
                coordinator.selectAccount(account) {
                    repository.plugins.value.keys.toList().forEach { runtime.stop(it) }
                }
                sync.sessionChanged()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                LogKit.w("Plugin account storage switch failed; see plugin management for details")
            }
        }
    } finally {
        withContext(NonCancellable) {
            try { sync.close() }
            catch (_: Exception) { LogKit.w("Plugin storage close failed; see plugin management for details") }
            finally {
                if (repository.onlineAuthorization === services.pluginOnlineAuthorization)
                    repository.onlineAuthorization = UnavailablePluginOnlineAuthorization
                services.close()
            }
        }
    }
}
