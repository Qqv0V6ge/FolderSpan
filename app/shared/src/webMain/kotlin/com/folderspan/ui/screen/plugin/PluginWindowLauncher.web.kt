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
        opened.entries.removeAll { runCatching { it.value.closed }.getOrDefault(true) }
        opened[key]?.let { tab ->
            if (runCatching { tab.name == name && tab.location.href == window.location.origin + webPluginWindowUrl(target) }
                    .getOrDefault(false)) {
                runCatching { tab.focus() }
                return true
            }
            opened.remove(key)
        }
        // Keep this call in the original click stack; awaiting a channel response loses activation.
        val tab = runCatching { window.open(webPluginWindowUrl(target), name) }.getOrNull()
        if (tab != null) {
            opened[key] = tab
            runCatching { tab.focus() }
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
