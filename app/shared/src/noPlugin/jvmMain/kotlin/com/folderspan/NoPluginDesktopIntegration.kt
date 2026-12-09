package com.folderspan

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.Koin

data class DesktopPluginWindowSession(val instanceId: Long, val target: PluginWindowTarget, val focusRequests: Long)

val desktopPluginWindows: StateFlow<List<DesktopPluginWindowSession>> = MutableStateFlow(emptyList())

fun closeDesktopPluginWindow(@Suppress("UNUSED_PARAMETER") session: DesktopPluginWindowSession) = Unit

fun closeAllDesktopPluginWindows() = Unit

fun recoverDesktopPluginWindowCrash(
    @Suppress("UNUSED_PARAMETER") koin: Koin,
    @Suppress("UNUSED_PARAMETER") session: DesktopPluginWindowSession,
) = Unit

fun observeDesktopPluginSleep(): AutoCloseable = AutoCloseable {}

suspend fun runDesktopPluginCommand(koin: Koin, id: String, output: (String) -> Unit, error: (String) -> Unit): Int {
    error("当前应用未包含插件运行模块，无法运行插件。请使用包含插件功能的应用。")
    return 1
}
