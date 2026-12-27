package com.folderspan.ui.screen.plugin

import com.folderspan.PlatformType
import com.folderspan.PluginWindowTarget
import com.folderspan.data.main.device.DeviceType
import com.folderspan.plugin.InstalledPlugin
import com.folderspan.plugin.PluginDevelopmentOpenPage
import com.folderspan.plugin.PluginTarget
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

    /** Closes only the requested installed/development plugin window. */
    fun close(target: PluginWindowTarget) {
        if (PlatformType == DeviceType.JS) fileWindow.closeIf { it == target }
        PlatformPluginWindowLauncher.close(target)
    }

    // Browser file identities belong to the opener's virtual store. Only the target is kept here.
    val fileWindow = PluginFileWindow()
    val blocked = MutableStateFlow<BlockedPage?>(null)

    fun openPage(plugin: InstalledPlugin, pageId: String, source: PluginTarget? = null): Boolean {
        val page = PluginWindowTarget(plugin.manifest.id, pageId)
        val opened = open(page)
        if (PlatformType == DeviceType.JS) {
            blocked.value = if (opened) null else BlockedPage(page, plugin, source)
        }
        return opened
    }

    fun openFilePage(target: PluginWindowTarget): Boolean =
        if (PlatformType == DeviceType.JS) fileWindow.open(target) else open(target)
}

internal fun closePluginWindow(pluginId: String, pageId: String, projectId: String? = null): Boolean {
    PluginWindowLaunchDispatcher.close(PluginWindowTarget(pluginId, pageId, projectId))
    return true
}

// This retry can only reopen a declared page. It cannot replay a command or carry a file grant.
internal class BlockedPage(
    val page: PluginWindowTarget,
    private val expected: InstalledPlugin,
    private val source: PluginTarget?,
) {
    fun canRetry(current: InstalledPlugin?): Boolean {
        if (current == null || !current.enabled || current.manifest.id != page.pluginId ||
            !current.sameAuthorizationAs(expected)) return false
        return if (source == null) current.manifest.contributes.visibleToolboxPages.any { it.id == page.pageId }
        else source.page == page.pageId && source in current.extensions.targets[source.point].orEmpty()
    }
}

internal class PluginFileWindow {
    class Session(val target: PluginWindowTarget)
    private val active = MutableStateFlow<Session?>(null)
    val session = active.asStateFlow()

    fun open(page: PluginWindowTarget): Boolean = active.compareAndSet(null, Session(page)) || active.value?.target == page

    fun close(session: Session) { active.compareAndSet(session, null) }
    fun closeIf(matches: (PluginWindowTarget) -> Boolean) {
        active.value?.takeIf { matches(it.target) }?.let(::close)
    }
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
