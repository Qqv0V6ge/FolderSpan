package com.folderspan.ui.screen.plugin

import com.folderspan.DesktopPluginWindowSession
import com.folderspan.PluginWindowTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class DesktopPluginWindowController {
    private val sessions = MutableStateFlow<List<DesktopPluginWindowSession>>(emptyList())
    val windows = sessions.asStateFlow()
    private var nextInstanceId = 0L

    @Synchronized
    fun open(target: PluginWindowTarget): Boolean {
        val current = sessions.value
        val existing = current.firstOrNull { it.target.containerKey == target.containerKey }
        sessions.value = if (existing == null) {
            current + DesktopPluginWindowSession(++nextInstanceId, target, focusRequests = 0L)
        } else {
            current.map { if (it === existing) it.copy(focusRequests = it.focusRequests + 1) else it }
        }
        return true
    }

    @Synchronized
    fun close(target: PluginWindowTarget) {
        sessions.value = sessions.value.filterNot { it.target.containerKey == target.containerKey }
    }

    @Synchronized
    fun close(session: DesktopPluginWindowSession) {
        sessions.value = sessions.value.filterNot { it.instanceId == session.instanceId }
    }

    @Synchronized
    fun closeProject(projectId: String) {
        sessions.value = sessions.value.filterNot { it.target.projectId == projectId }
    }

    @Synchronized
    fun closeAll() {
        sessions.value = emptyList()
    }
}

internal actual object PlatformPluginWindowLauncher {
    val controller = DesktopPluginWindowController()

    actual fun open(target: PluginWindowTarget): Boolean = controller.open(target)
    actual fun close(target: PluginWindowTarget) = controller.close(target)
    actual fun closeProject(projectId: String) = controller.closeProject(projectId)
}
