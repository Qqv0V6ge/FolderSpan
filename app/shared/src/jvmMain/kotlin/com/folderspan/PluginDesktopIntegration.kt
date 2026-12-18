package com.folderspan

import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.PluginAuthorizationException
import com.folderspan.plugin.PluginDevelopmentManager
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginRuntimeManager
import com.folderspan.plugin.PluginStorageCoordinator
import com.folderspan.plugin.createDesktopPluginSleepObserver
import com.folderspan.plugin.desktopPluginStorageAbsent
import com.folderspan.ui.screen.plugin.PlatformPluginWindowLauncher
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.Koin
import org.koin.core.qualifier.named

data class DesktopPluginWindowSession(val instanceId: Long, val target: PluginWindowTarget, val focusRequests: Long)

val desktopPluginWindows: StateFlow<List<DesktopPluginWindowSession>> = PlatformPluginWindowLauncher.controller.windows

fun closeDesktopPluginWindow(session: DesktopPluginWindowSession) = PlatformPluginWindowLauncher.controller.close(session)

fun closeAllDesktopPluginWindows() = PlatformPluginWindowLauncher.controller.closeAll()

fun recoverDesktopPluginWindowCrash(koin: Koin, session: DesktopPluginWindowSession) {
    closeDesktopPluginWindow(session)
    val scope = koin.getOrNull<CoroutineScope>(named("pluginScope")) ?: return
    val target = session.target
    scope.launch {
        runCatching {
            val projectId = target.projectId
            if (projectId != null) {
                koin.getOrNull<PluginDevelopmentManager>()
                    ?.environment(projectId)?.runtime?.stop(target.pluginId)
            } else {
                koin.getOrNull<PluginRuntimeManager>()?.stop(target.pluginId)
            }
        }
    }
}

fun observeDesktopPluginSleep(): AutoCloseable = createDesktopPluginSleepObserver()

suspend fun runDesktopPluginCommand(koin: Koin, id: String, output: (String) -> Unit, error: (String) -> Unit): Int = coroutineScope {
    fun missingPlugin(): Int {
        error("未找到已安装的插件。请先在应用中安装后再运行此命令。")
        return 2
    }
    // The CLI holds the profile lock. A lookup on a new profile must not provision a keychain item.
    if (desktopPluginStorageAbsent()) return@coroutineScope missingPlugin()

    val repository = koin.get<PluginRepository>()
    val runtime = koin.get<PluginRuntimeManager>()
    val coordinator = koin.get<PluginStorageCoordinator>()
    initializeProAuthSession(koin.get<Settings>())
    val ready = CompletableDeferred<Unit>()
    val storage = launch(start = CoroutineStart.UNDISPATCHED) {
        runPluginStorageRuntime(koin.get<Settings>(), repository, runtime, coordinator, flowOf(true)) { ready.complete(Unit) }
    }
    try {
        ready.await()
        runtime.initialize()
        if (id !in repository.plugins.value) {
            return@coroutineScope missingPlugin()
        }
        if (runtime.unavailableReason.value != null) {
            error("插件运行环境不可用，无法执行。请在插件管理中查看运行环境诊断后重试。")
            return@coroutineScope 1
        }
        runPluginCommandSession(runtime, id, output, error)
    } finally {
        withContext(NonCancellable) {
            try { runtime.close() }
            finally {
                try { storage.cancelAndJoin() }
                finally { koin.get<CoroutineScope>(named("pluginScope")).coroutineContext[Job]?.cancelAndJoin() }
            }
        }
    }
}

/** 状态只从当前账号投影读取；此入口仍由正式运行管理器验证每次执行。 */
suspend fun runPluginCommandSession(runtime: PluginRuntimeManager, id: String, output: (String) -> Unit, error: (String) -> Unit): Int {
    var last: String? = null
    fun publish() = runtime.currentState(id)?.also { state ->
        val record = buildJsonObject {
            put("pluginId", id)
            put("phase", state.phase)
            put("reasonCode", state.reasonCode?.let(::JsonPrimitive) ?: JsonNull)
            put("message", state.message?.let(::JsonPrimitive) ?: JsonNull)
        }.toString()
        if (record != last) { output(record); last = record }
    }
    try { runtime.revalidateAuthorization(id) }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: PluginAuthorizationException) {
        if (publish() != null) return 3
        error("插件已被移除，无法运行。请先在应用中确认安装状态。")
        return 2
    } catch (failed: PluginApiException) {
        error(when (failed.code) {
            "not_found" -> "未找到已安装的插件。请先在应用中安装后再运行此命令。"
            "permission_denied" -> "插件已停用或运行权限未获授权。请在插件管理中确认启用状态与权限后重试。"
            else -> "插件运行请求未能完成。请在插件管理中查看运行诊断后重试。"
        })
        return if (failed.code == "not_found") 2 else 1
    }
    val stopped = runtime.states.map { publish() }.filterNotNull().first { state ->
        state.phase in setOf("blocked", "crashed", "stopped")
    }
    return when {
        stopped.reasonCode != null -> 3
        stopped.phase == "stopped" -> 0
        else -> 1
    }
}
