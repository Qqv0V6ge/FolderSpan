package com.folderspan.service.webui

import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import strings.AppStrings

/** Authentication and platform events only; all business state belongs to the caller. */
class WebUiRemoteClient(
    private val scope: CoroutineScope,
    private val reload: (WebUiRuntimeAddress) -> Unit = {},
) {
    private val json = WebUiPlatformClient.json
    private var monitoring: Job? = null
    private var connection: WebUiManagementConnection? = null
    private var generation = 0L

    private fun requireCurrent(attempt: Long, target: WebUiRuntimeAddress) {
        check(generation == attempt && WebUiAttachment.target === target) { AppStrings.ui_web_ui_login_target_changed }
    }

    private suspend fun retire(target: WebUiRuntimeAddress?, token: String, opened: WebUiManagementConnection? = null) =
        withContext(NonCancellable) {
            opened?.close()
            if (token.isNotBlank() && target != null) withTimeoutOrNull(2_000) { runCatching {
                WebUiBrowserHttp.exchange("POST", target.httpUrl(WEB_UI_LOGOUT_PATH), mapOf(
                    WEB_UI_SESSION_HEADER to token, WEB_UI_PROTOCOL_HEADER to WEB_UI_PROTOCOL_VERSION.toString()))
            } }
            Unit
        }

    suspend fun login(secret: String): Result<Unit> = platformResult {
        val target = checkNotNull(WebUiAttachment.target) { AppStrings.ui_web_ui_login_target_required }
        val attempt = ++generation
        clearSession()
        requireCurrent(attempt, target)
        val bootstrap = loginStep({ AppStrings.ui_web_ui_login_runtime_unreachable }) {
            WebUiBrowserHttp.exchange("GET", target.httpUrl(WEB_UI_BOOTSTRAP_PATH))
        }
        requireCurrent(attempt, target)
        check(bootstrap.status == 200) { AppStrings.ui_web_ui_login_runtime_unreachable }
        val capabilities = loginStep({ AppStrings.ui_web_ui_login_incomplete_response }) {
            json.parseToJsonElement(bootstrap.body.decodeToString()).jsonObject
        }
        check(capabilities["protocolVersion"]?.jsonPrimitive?.intOrNull == WEB_UI_PROTOCOL_VERSION &&
            capabilities["transport"]?.jsonPrimitive?.content == "websocket") { AppStrings.ui_web_ui_login_protocol_mismatch }
        val response = loginStep({ AppStrings.ui_web_ui_login_runtime_unreachable }) {
            WebUiBrowserHttp.exchange("POST", target.httpUrl(WEB_UI_LOGIN_PATH),
                body = json.encodeToString(WebUiLoginRequest(secret.trim(), WEB_UI_PROTOCOL_VERSION)).encodeToByteArray(), contentType = "application/json")
        }
        check(response.status == 200) { AppStrings.ui_web_ui_login_failed }
        val login = loginStep({ AppStrings.ui_web_ui_login_incomplete_response }) {
            json.decodeFromString<WebUiLoginResponse>(response.body.decodeToString())
        }
        check(login.sessionToken.isNotBlank()) { AppStrings.ui_web_ui_login_incomplete_response }
        var opened: WebUiManagementConnection? = null
        try {
            requireCurrent(attempt, target)
            val host = checkNotNull(login.host) { AppStrings.ui_web_ui_login_incomplete_response }
            val socketUrl = target.httpUrl(WEB_UI_SOCKET_PATH).let {
                if (it.startsWith("https:")) "wss:" + it.removePrefix("https:") else "ws:" + it.removePrefix("http:")
            }
            val active = loginStep({ AppStrings.ui_web_ui_login_connection_failed }) {
                WebUiManagementConnection.connect(socketUrl, login.sessionToken, scope, WebUiPlatformClient::enqueue)
            }
            opened = active
            requireCurrent(attempt, target)
            connection = active
            WebUiPlatformClient.connection = active
            WebUiAttachment.applyHostInfo(host)
            WebUiAttachment.sessionToken = login.sessionToken
            WebUiAttachment.stale = false
            WebUiAttachment.connected = true
            WebUiAttachment.hasSession = true
            monitoring = scope.launch {
                val failure = active.closed.await()
                if (generation == attempt && connection === active && WebUiAttachment.target === target) {
                    WebUiAttachment.stale = true
                    closeSessionAndReload(target, failure)
                }
            }
        } catch (error: Throwable) {
            retire(target, login.sessionToken, opened)
            throw error
        }
    }

    private inline fun <T> loginStep(message: () -> String, block: () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        throw IllegalStateException(message(), failure)
    }

    suspend fun checkConnection() {
        // The management connection owns the lease and detects a disconnected Runtime.
        val target = WebUiAttachment.target ?: return
        if (WebUiAttachment.hasSession && monitoring?.isActive != true) {
            closeSessionAndReload(target)
        }
    }

    suspend fun switchTarget(target: WebUiRuntimeAddress) = closeSessionAndReload(target)

    suspend fun disconnect() = logout()

    suspend fun logout() {
        ++generation
        clearSession()
    }

    private suspend fun closeSessionAndReload(
        destination: WebUiRuntimeAddress,
        failure: Throwable = IllegalStateException("Runtime session closed"),
    ) {
        val attempt = ++generation
        clearSession(failure)
        if (generation == attempt) reload(destination)
    }

    private suspend fun clearSession(failure: Throwable = IllegalStateException("Runtime session closed")) {
        val previousMonitoring = monitoring
        val previous = connection
        val token = WebUiAttachment.sessionToken
        val target = WebUiAttachment.target
        monitoring = null
        connection = null
        WebUiPlatformClient.connection = null
        WebUiAttachment.sessionToken = ""
        WebUiAttachment.hasSession = false
        WebUiAttachment.connected = false
        // Clear shared state before any suspension so old cleanup cannot erase a newer login.
        val current = currentCoroutineContext()[Job]
        withContext(NonCancellable) {
            WebUiPlatformClient.invalidate(failure)
            if (previousMonitoring !== current) previousMonitoring?.cancelAndJoin()
            retire(target, token, previous)
        }
    }
}
