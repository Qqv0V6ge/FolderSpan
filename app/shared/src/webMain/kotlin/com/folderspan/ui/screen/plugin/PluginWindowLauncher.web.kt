package com.folderspan.ui.screen.plugin

import com.folderspan.PluginWindowTarget
import com.folderspan.WebPluginTabs
import com.folderspan.webPluginWindowUrl
import kotlinx.browser.window
import org.w3c.dom.Window

internal actual object PlatformPluginWindowLauncher {
    private val opened = mutableMapOf<String, Window>()

    actual fun open(target: PluginWindowTarget): Boolean {
        val key = target.containerKey
        val name = "folderspan-plugin:$key"
        opened.entries.removeAll { it.value.closed }
        // Keep this call in the original click stack; awaiting a channel response loses activation.
        val tab = window.open(webPluginWindowUrl(target), name)
        if (tab != null) {
            opened[key] = tab
            tab.focus()
            return true
        }
        opened[key]?.takeIf { runCatching { it.name == name }.getOrDefault(false) }?.let {
            it.focus()
            return true
        }
        return WebPluginTabs.focusExisting(key)
    }

    actual fun close(target: PluginWindowTarget) {
        WebPluginTabs.send("closeWindow", "key" to target.containerKey)
    }

    actual fun closeProject(projectId: String) {
        WebPluginTabs.send("closeProject", "projectId" to projectId)
    }
}
