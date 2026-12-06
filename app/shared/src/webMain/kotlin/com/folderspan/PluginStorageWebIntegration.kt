package com.folderspan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.folderspan.plugin.PluginDevelopmentManager
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginStorageCoordinator
import com.folderspan.plugin.webPluginStorageChangeSource
import com.folderspan.ui.screen.plugin.PluginProcessRuntimeCoordinator
import com.folderspan.ui.screen.plugin.PluginProcessRuntimeState
import com.folderspan.ui.screen.plugin.WebPluginDevelopmentCoordinator
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import org.koin.compose.koinInject
import org.koin.mp.KoinPlatformTools

internal const val webPluginsAvailable = true
private var developmentCoordinator: WebPluginDevelopmentCoordinator? = null

internal fun configureWebPluginDevelopment(scope: CoroutineScope, target: PluginWindowTarget?) {
    if (developmentCoordinator != null) return
    val manager = KoinPlatformTools.defaultContext().get().get<PluginDevelopmentManager>()
    val coordinator = WebPluginDevelopmentCoordinator(scope, target != null, target?.projectId) { project, command ->
        when (command) {
            "reload" -> manager.reload(project)
            "restart" -> manager.reload(project, true)
            "reset" -> { manager.resetData(project); true }
            "revoke" -> { manager.revoke(project); true }
            else -> error("Unknown development command")
        }
    }
    manager.configureConnectionCoordination(coordinator::runConnection, coordinator::forward)
    developmentCoordinator = coordinator
}

internal fun closeWebPluginDevelopment() {
    developmentCoordinator?.close()
    developmentCoordinator = null
}

@Composable
internal fun WebPluginStorageEffect() {
    val coordinator = koinInject<PluginProcessRuntimeCoordinator>()
    val state by coordinator.state.collectAsState()
    if (state != PluginProcessRuntimeState.Ready) return

    val repository = koinInject<PluginRepository>()
    val development = koinInject<PluginDevelopmentManager>()
    val storage = koinInject<PluginStorageCoordinator>()
    LaunchedEffect(repository, development, storage) {
        val source = webPluginStorageChangeSource()
        val changes = Channel<Unit>(Channel.CONFLATED)
        val channel = WebPluginChannel("folderspan-plugin-storage-v1") {
            if (it.startsWith("committed:") && it != "committed:$source") changes.trySend(Unit)
        }
        try {
            // Catch commits made between process initialization and listener registration.
            changes.trySend(Unit)
            for (change in changes) {
                refreshWebPluginStorage { repository.reloadFromStorage() }
                refreshWebPluginStorage { development.reloadRegistryFromStorage() }
                // The authenticated index intentionally does not expose a plugin ID.
                refreshWebPluginStorage { storage.invalidateCache() }
            }
        } finally {
            channel.close()
            changes.close()
        }
    }
}

private suspend fun refreshWebPluginStorage(refresh: suspend () -> Unit) {
    try {
        refresh()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        LogKit.w("Web plugin storage refresh failed; see plugin management for details")
    }
}
