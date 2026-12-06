package com.folderspan.ui.screen.plugin

import com.folderspan.PluginWindowTarget
import com.folderspan.plugin.PluginDevelopmentOpenPage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal expect object PlatformPluginWindowLauncher {
    fun open(target: PluginWindowTarget): Boolean
    fun close(target: PluginWindowTarget)
    fun closeProject(projectId: String)
}

internal object PluginWindowLaunchDispatcher {
    var openOverride: ((PluginWindowTarget) -> Boolean)? = null

    fun open(target: PluginWindowTarget): Boolean =
        openOverride?.invoke(target) ?: PlatformPluginWindowLauncher.open(target)
}

internal fun openPluginWindow(pluginId: String, pageId: String, projectId: String? = null): Boolean =
    PluginWindowLaunchDispatcher.open(PluginWindowTarget(pluginId, pageId, projectId))

// Kept in the shared layer, alongside the process's PluginDevelopmentManager singleton.
internal class PendingPluginDevelopmentPages {
    private val mutablePages = MutableStateFlow<Map<String, PluginDevelopmentOpenPage>>(emptyMap())
    val pages = mutablePages.asStateFlow()

    fun open(page: PluginDevelopmentOpenPage): Boolean {
        val opened = openPluginWindow(page.pluginId, page.pageId, page.projectId)
        mutablePages.update { if (opened) it - page.projectId else it + (page.projectId to page) }
        return opened
    }

    fun remove(projectId: String) = mutablePages.update { it - projectId }
}
