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
    capturePreviewOrigin: (popupFocused: Boolean) -> PluginVideoPreviewOrigin?,
    namespace: String = "",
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
        val id = matched.manifest.id
        val installed = plugins.first { it.manifest.id == id }
        val pluginIcon = matched.manifest.icon
        fun generation(state: PluginRunState?) = state?.takeIf { it.phase == "starting" || it.phase == "running" }?.generation
        FileMenuAction(
            id = "$namespace$id/${matched.action.id}",
            pluginId = "$namespace$id",
            pluginName = installed.i18n.name(matched.manifest, language),
            title = installed.i18n.actionTitle(matched.action, language),
            pluginIcon = { PluginPackageIcon(installed, pluginIcon) },
            icon = { PluginPackageIcon(installed, matched.action.icon?.takeUnless { it.isBlank() } ?: pluginIcon) },
        ) { popupFocused ->
            val clicked = manager.states.value[id]
            val previewOrigin = if (clicked?.phase != "updating") capturePreviewOrigin(popupFocused) else null
            scope.launch {
                try {
                    check(isActive()) { "Development environment was closed" }
                    // Recheck current grants and action declaration after a menu has been left open.
                    val current = manager.states.value[id]
                    val stillCurrent = current?.phase != "updating" && generation(current) == generation(clicked)
                    manager.sendFileAction(id, matched.action.id, selected, directory, previewOrigin.takeIf { stillCurrent })
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { onFailure(pluginHostFailureMessage(failure)) }
            }
        }
    }
}
