package app.filemanager.service.http.plugins

import app.filemanager.utils.LogKit
import io.ktor.client.plugins.api.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException

/**
 * CloseOnUnauthorized 插件（客户端）
 *
 * 作用
 * - 拦截 HTTP 客户端响应；当状态码为 401(Unauthorized) 时：
 *   1) 先执行 onUnauthorized 回调（例如关闭 HttpRouteClientManager）；
 *   2) 抛出 CancellationException 终止本次请求处理。
 */
class CloseOnUnauthorizedConfig {
    var onUnauthorized: (suspend () -> Unit)? = null
}

val CloseOnUnauthorized = createClientPlugin(
    name = "CloseOnUnauthorized",
    createConfiguration = ::CloseOnUnauthorizedConfig
) {
    val onUnauthorized = pluginConfig.onUnauthorized

    onResponse { response ->
        if (response.status == HttpStatusCode.Unauthorized) {
            LogKit.w("收到 401 响应，触发 onUnauthorized 并终止请求")
            onUnauthorized?.invoke()
            throw CancellationException("401 Unauthorized，已终止该请求")
        }
    }
}
