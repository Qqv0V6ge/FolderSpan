package app.filemanager.plugins

import app.filemanager.exception.AuthorityException
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceTokenFingerprint
import app.filemanager.utils.LogKit
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.application.hooks.*
import io.ktor.server.plugins.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/**
 * AuthRequired 插件（鉴权必需）
 *
 * 作用
 * - 要求进入路由的请求必须携带有效的认证令牌(token)。
 * - 若令牌缺失或无效：立即返回 401，并抛出 CancellationException 终止后续处理。
 *
 * 令牌来源
 * - 通过 `call.getAuthToken()` 获取，当前实现从请求头 `Authorization: Bearer <token>` 解析。
 *
 * 有效性校验
 * - 使用 `DeviceCertificateState.isTokenValid(token)` 判断该 token 是否已登记且有效。
 *
 * 使用方式
 * - 在需要强制鉴权的路由块内安装：`install(AuthRequired)`。
 */
val AuthRequired = createRouteScopedPlugin(name = "AuthRequired") {
    // 通过 Koin 获取设备证书/权限状态，用于校验 token 有效性
    val koin = object : KoinComponent {}
    val deviceCertificateState: DeviceCertificateState = koin.get()

    on(CallSetup) { call ->
        val token = call.getAuthToken()
        // 若 token 不存在，则返回 401 并强制终止后续处理
        if (token.isNullOrEmpty()) {
            LogKit.w("鉴权失败：缺少认证令牌")
            call.respondProtobufFailure(
                HttpStatusCode.Unauthorized,
                AuthorityException("缺少认证令牌")
            )
            throw CancellationException("缺少认证令牌，已终止请求")
        }

        // 使用 DeviceCertificateState 校验 token 是否有效（是否登记过）
        val deviceId = deviceCertificateState.getDeviceIdByToken(token)
        if (deviceId.isNullOrEmpty()) {
            LogKit.w("鉴权失败：未找到令牌所属设备")
            call.respondProtobufFailure(
                HttpStatusCode.Unauthorized,
                AuthorityException("无效的认证令牌")
            )
            throw CancellationException("无效的认证令牌，已终止请求")
        }

        val clientIp = call.request.origin.remoteHost
        val userAgent = call.request.headers["User-Agent"]

        val fingerprint = DeviceTokenFingerprint(
            deviceId = deviceId,
            clientIp = clientIp,
            userAgent = userAgent
        )

        if (!deviceCertificateState.isTokenValid(token, fingerprint)) {
            LogKit.w("鉴权失败：无效的认证令牌")
            call.respondProtobufFailure(
                HttpStatusCode.Unauthorized,
                AuthorityException("无效的认证令牌")
            )
            throw CancellationException("无效的认证令牌，已终止请求")
        }
    }
}

// 辅助函数：从 Authorization 头获取 token
fun ApplicationCall.getAuthToken(): String? {
    val authorization = request.headers[HttpHeaders.Authorization]?.trim() ?: return null
    if (!authorization.startsWith("Bearer ", ignoreCase = true)) return null
    return authorization.substringAfter(' ').trim().takeIf { item -> item.isNotEmpty() }
}
