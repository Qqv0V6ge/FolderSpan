package com.folderspan.ui.screen.network

import com.folderspan.data.main.network.Network
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import strings.AppStrings

// 测试使用独立的临时连接。离开表单时也要关闭客户端，且不能等提示消失才释放。
internal suspend fun testNetworkConnection(network: Network, inspect: suspend () -> Unit): String {
    try {
        val root = network.getRootPaths().firstOrNull()?.path ?: network.pathSeparator
        withContext(Dispatchers.Default) { network.getList(root).getOrThrow() }
        inspect()
        return AppStrings.ui_connection_successful
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        val reason = failure.message?.takeIf { it.isNotBlank() }
        return when {
            reason == null -> AppStrings.ui_connection_failed
            reason.contains("Fail to fetch", ignoreCase = true) ||
                reason.contains("Failed to fetch", ignoreCase = true) ->
                AppStrings.ui_connection_failed_browser_cannot_access_target_service_check_endpoint
            else -> AppStrings.ui_connection_failed_arg0.format(arg0 = reason)
        }
    } finally {
        withContext(NonCancellable) { network.close() }
    }
}
