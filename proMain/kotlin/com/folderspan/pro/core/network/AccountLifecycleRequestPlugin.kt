package com.folderspan.pro.core.network

import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.domain.usecase.AccountDeletionController
import com.folderspan.pro.domain.usecase.currentAccountIdentity
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpHeaders
import strings.AppStrings

class AccountLifecycleRequestConfig {
    lateinit var controller: () -> AccountDeletionController
}

internal class AccountLifecycleDenied(val key: String) : IllegalStateException(AppStrings.ui_operation_failed_please_try_again_later)

val AccountLifecycleRequestPlugin = createClientPlugin("AccountLifecycleRequestPlugin", ::AccountLifecycleRequestConfig) {
    val controllerProvider = pluginConfig.controller
    onRequest { request, _ ->
        val token = requestSigningBearerToken(request.headers[HttpHeaders.Authorization]) ?: return@onRequest
        val controller = controllerProvider()
        val identity = currentAccountIdentity(controller.origin)
        if (identity == null || token != SessionManager.currentToken()) throw AccountLifecycleDenied(AccountDeletionController.Unknown)
        val path = request.url.build().encodedPath
        if (controller.access.state.value.identity == identity && controller.access.checkDeadline() && !path.startsWith("/api/v1/user/account-deletion")) {
            throw AccountLifecycleDenied(AccountDeletionController.Expired)
        }
        if (requiresAccountLifecycleWrite(request.method.value, path)) {
            if (controller.access.state.value.identity != identity || !controller.access.state.value.confirmed) controller.refresh()
            if (!controller.access.canWrite(identity)) throw AccountLifecycleDenied(
                if (controller.access.checkDeadline()) AccountDeletionController.Expired else "user.account_deletion.restricted")
        }
    }
}

/** Explicit business operations; security controls and historical reads stay available. */
fun requiresAccountLifecycleWrite(method: String, path: String): Boolean {
    if (path.startsWith("/api/v1/user/account-deletion")) return false
    if (path == "/api/v1/user/profile" || path.startsWith("/api/v1/user/profile/avatar")) return method != "GET"
    if (path.startsWith("/api/v1/settings/")) return method != "GET"
    if (path.startsWith("/api/v1/plugins/developer/")) {
        if (path.endsWith("/sessions/stop") || path.endsWith("/sessions/revoke-device") || path.endsWith("/room-release")) return false
        if (path.endsWith("/sessions/read") || path.endsWith("/sessions/devices") || path.endsWith("/sessions/builds/read")) return false
        return method != "GET"
    }
    if (path.startsWith("/api/v1/webrtc/")) return method != "GET" || path.endsWith("/ws")
    if (path.startsWith("/api/v1/agent/")) return true
    if (path.startsWith("/api/v1/orders") || path.startsWith("/api/v1/payments")) {
        return method == "POST" && !path.endsWith("/close") && !path.endsWith("/cancel")
    }
    if (path == "/api/v1/feedbacks") return method == "POST" || method == "PUT"
    if (path.startsWith("/api/v1/reports")) return method == "POST" && !path.endsWith("/withdraw") && !path.endsWith("/read")
    return path.endsWith("/reopen") || path.endsWith("/rating")
}
