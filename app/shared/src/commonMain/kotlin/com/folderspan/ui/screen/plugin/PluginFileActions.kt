package com.folderspan.ui.screen.plugin

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.data.main.share.Share
import com.folderspan.plugin.*
import com.folderspan.ui.components.file.FileMenuAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal fun pluginFileMenuActions(
    plugins: Collection<InstalledPlugin>, available: Boolean, selected: List<FileSimpleInfo>,
    desk: DiskBase, path: String, manager: PluginRuntimeManager, scope: CoroutineScope,
    onFailure: suspend (String) -> Unit,
    namespace: String = "",
    repository: PluginRepository? = null,
    isActive: () -> Boolean = { true },
    language: String = "en",
): List<FileMenuAction> {
    val endpoint = when (desk) {
        is Local -> FileProtocol.Local to ""
        is Device -> FileProtocol.Device to desk.id
        is Share -> FileProtocol.Share to desk.id
        is NetworkAccess -> FileProtocol.Network to desk.protocolId
        else -> return emptyList()
    }
    val directory = pluginFileReference(endpoint.first, endpoint.second, path)
    return PluginFileActionMatcher.match(plugins, selected, available).map { matched ->
        val installed = plugins.first { it.manifest.id == matched.manifest.id }
        FileMenuAction("$namespace${matched.manifest.id}/${matched.action.id}",
            "${installed.i18n.actionTitle(matched.action, language)} · ${installed.i18n.name(matched.manifest, language)}",
            pluginFallbackIcon(), iconContent = { modifier ->
                PluginPackageIcon(installed, repository, matched.action.icon, modifier)
            }) {
            scope.launch {
                try {
                    check(isActive()) { "Development environment was closed" }
                    // Recheck current grants and action declaration after a menu has been left open.
                    manager.sendFileAction(matched.manifest.id, matched.action.id, selected, directory)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { onFailure(failure.message.orEmpty()) }
            }
        }
    }
}
