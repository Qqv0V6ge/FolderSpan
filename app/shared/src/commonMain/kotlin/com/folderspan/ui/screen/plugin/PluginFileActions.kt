package com.folderspan.ui.screen.plugin

import com.folderspan.PluginWindowTarget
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
import strings.AppStrings

internal fun pluginFileMenuActions(
    plugins: Collection<InstalledPlugin>, available: Boolean, selected: List<FileSimpleInfo>,
    desk: DiskBase, path: String, manager: PluginRuntimeManager, scope: CoroutineScope,
    onFailure: suspend (String) -> Unit,
    capturePreviewOrigin: (popupFocused: Boolean) -> PluginVideoPreviewOrigin?,
    namespace: String = "",
    isActive: () -> Boolean = { true },
    language: String = "en",
    consent: PluginConsentController? = null,
    toolbar: Boolean = false,
    projectId: String? = null,
): List<FileMenuAction> {
    val endpoint = when (desk) {
        is Local -> FileProtocol.Local to ""
        is Device -> FileProtocol.Device to desk.id
        is Share -> FileProtocol.Share to desk.id
        is NetworkAccess -> FileProtocol.Network to desk.protocolId
        else -> return emptyList()
    }
    val directory = pluginFileReference(endpoint.first, endpoint.second, path)
    val inputs = selected.map { it.copy() }
    return PluginFileActionMatcher.match(plugins, inputs, available, toolbar).mapNotNull { matched ->
        val id = matched.manifest.id
        val installed = plugins.first { it.manifest.id == id }
        if (installed.hasBrowserCopies && matched.target?.let(installed::supportsBrowserCopy) != true) {
            return@mapNotNull null
        }
        val pluginIcon = matched.manifest.icon
        fun generation(state: PluginRunState?) = state?.takeIf { it.phase == "starting" || it.phase == "running" }?.generation
        FileMenuAction(
            id = "$namespace$id/${matched.action.id}",
            pluginId = "$namespace$id",
            pluginName = installed.i18n.name(matched.manifest, language),
            title = matched.target?.let {
                val label = installed.extensions.title(it, language)
                if (it.point == "file.openWith") "${AppStrings.ui_open_method} · $label" else label
            }
                ?: installed.i18n.actionTitle(matched.action, language),
            pluginIcon = { PluginPackageIcon(installed, pluginIcon) },
            icon = { PluginPackageIcon(installed, matched.action.icon?.takeUnless { it.isBlank() } ?: pluginIcon) },
        ) { popupFocused ->
            val clicked = manager.states.value[id]
            val needsGesture = installed.hasBrowserCopies || matched.target == null || matched.target?.selection != null
            val previewOrigin = if (needsGesture && clicked?.phase != "updating") capturePreviewOrigin(popupFocused) else null
            scope.launch {
                var blocked = false
                try {
                    check(isActive()) { "Development environment was closed" }
                    // Recheck current grants and action declaration after a menu has been left open.
                    val current = manager.states.value[id]
                    val stillCurrent = current?.phase != "updating" && generation(current) == generation(clicked)
                    manager.sendFileAction(id, matched.action.id, inputs, directory, previewOrigin.takeIf { stillCurrent },
                        installed, consent, toolbar) { page ->
                        val opened = isActive() && PluginWindowLaunchDispatcher.openFilePage(PluginWindowTarget(id, page, projectId))
                        blocked = !opened
                        opened
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) {
                    if (blocked) {
                        onFailure(AppStrings.plugin_command_page_blocked)
                        return@launch
                    }
                    if (failure is PluginApiException && failure.code == "cancelled") return@launch
                    if (matched.target?.selection == null || failure !is PluginApiException) {
                        onFailure(pluginHostFailureMessage(failure))
                    } else when (failure.code) {
                        "cancelled" -> Unit
                        "conflict" -> onFailure(AppStrings.plugin_selection_conflict)
                        "unsupported" -> onFailure(AppStrings.plugin_selection_unsupported)
                        "permission_denied" -> onFailure(AppStrings.plugin_selection_denied)
                        else -> onFailure(AppStrings.plugin_runtime_execution_failed)
                    }
                }
            }
        }
    }
}
