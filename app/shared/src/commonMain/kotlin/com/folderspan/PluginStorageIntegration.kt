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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.accountManagementOnly
import com.folderspan.pro.domain.model.ACCOUNT_TERMS_VERSION
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal fun pluginStorageAccount(): String? = SessionManager.currentSession()?.userUuid?.takeIf(String::isNotBlank)

// 只控制键值网络同步。本地账号空间、插件许可和设备备份各自独立。
internal object PluginKeySyncConsent {
    private const val Key = "privacy.pluginKV.owner"
    val revision = MutableStateFlow(0L)

    fun session(settings: Settings, current: AuthSession? = SessionManager.currentOnlineSession()): AuthSession? =
        authorizedSession(current, settings.getStringOrNull(Key))

    internal fun authorizedSession(current: AuthSession?, choice: String?): AuthSession? {
        val owner = current?.userUuid?.takeIf(String::isNotBlank) ?: return null
        if (current.accountManagementOnly || current.accessToken.isBlank()) return null
        return current.takeIf { choice == "$ACCOUNT_TERMS_VERSION:$owner" }
    }

    fun choose(settings: Settings, owner: String, enabled: Boolean) {
        if (owner.isBlank() || owner != SessionManager.currentOnlineSession()?.userUuid) return
        if (enabled) settings.putString(Key, "$ACCOUNT_TERMS_VERSION:$owner") else settings.remove(Key)
        revision.update { it + 1 }
    }
}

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
    val sync = PluginStorageSyncService(coordinator, PluginStorageTransport(services.settingApiService) { PluginKeySyncConsent.session(settings) }, this,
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
        launch {
            combine(foreground, SessionManager.session, PluginKeySyncConsent.revision) { active, session, _ ->
                active && PluginKeySyncConsent.session(settings, session) != null
            }.distinctUntilChanged().collect { enabled ->
                sync.foreground(enabled)
                if (enabled) sync.sessionChanged()
            }
        }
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
