package app.filemanager.pro.domain.usecase

import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.core.common.isUnauthorized
import app.filemanager.pro.core.common.normalizedAccessTokenOrNull
import app.filemanager.pro.core.datastore.AuthSession
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.pro.core.datastore.parseAuthSession
import app.filemanager.pro.core.datastore.shouldRefreshAccessToken
import kotlinx.serialization.json.JsonElement
import kotlin.time.Clock

class AuthorizedUserRequestExecutor(
    private val refreshToken: suspend (String) -> JsonResult,
    private val currentEpochSeconds: () -> Long = { Clock.System.now().epochSeconds },
) {
    suspend fun execute(
        session: AuthSession?,
        actionLabel: String,
        onUnauthorized: () -> Unit,
        request: suspend (String) -> ApiResult<JsonElement>,
    ): ApiResult<JsonElement> {
        val currentSession = session ?: SessionManager.currentSession()
            ?: return ApiResult.Failure("请先登录后再继续。")

        val readySession = if (currentSession.shouldRefreshAccessToken(currentEpochSeconds())) {
            when (val refreshResult = refreshSession(currentSession, onUnauthorized)) {
                is ApiResult.Success -> refreshResult.data
                is ApiResult.Failure -> return refreshResult
            }
        } else {
            currentSession
        }

        val accessToken = readySession.accessToken.normalizedAccessTokenOrNull()
            ?: return ApiResult.Failure("请先登录后再继续。")

        val firstResult = request(accessToken)
        if (firstResult !is ApiResult.Failure || !firstResult.isUnauthorized()) {
            return firstResult
        }

        return retryWithRefreshedSession(
            currentSession = readySession,
            onUnauthorized = onUnauthorized,
            request = request,
        )
    }

    private suspend fun refreshSession(
        currentSession: AuthSession,
        onUnauthorized: () -> Unit,
    ): ApiResult<AuthSession> {
        val refreshCredential = currentSession.refreshToken.normalizedAccessTokenOrNull()
        if (refreshCredential == null) {
            SessionManager.clear()
            onUnauthorized()
            return ApiResult.Failure("当前登录已失效，请重新登录。")
        }

        return when (val refreshResult = refreshToken(refreshCredential)) {
            is ApiResult.Success -> {
                val refreshedSession = refreshedSessionFrom(
                    currentSession = currentSession,
                    refreshPayload = refreshResult.data,
                )

                if (refreshedSession == null) {
                    SessionManager.clear()
                    onUnauthorized()
                    ApiResult.Failure("登录信息已过期，请重新登录。")
                } else {
                    SessionManager.update(refreshedSession)
                    ApiResult.Success(refreshedSession)
                }
            }

            is ApiResult.Failure -> {
                SessionManager.clear()
                onUnauthorized()
                refreshResult
            }
        }
    }

    private suspend fun retryWithRefreshedSession(
        currentSession: AuthSession,
        onUnauthorized: () -> Unit,
        request: suspend (String) -> ApiResult<JsonElement>,
    ): ApiResult<JsonElement> {
        val refreshedSession = when (val refreshResult = refreshSession(currentSession, onUnauthorized)) {
            is ApiResult.Success -> refreshResult.data
            is ApiResult.Failure -> return refreshResult
        }

        val retryResult = request(refreshedSession.accessToken)
        if (retryResult is ApiResult.Failure && retryResult.isUnauthorized()) {
            SessionManager.clear()
            onUnauthorized()
        }
        return retryResult
    }

    private fun refreshedSessionFrom(
        currentSession: AuthSession,
        refreshPayload: JsonElement,
    ): AuthSession? {
        val parsedSession = parseAuthSession(
            payload = refreshPayload,
            nowEpochSeconds = currentEpochSeconds(),
        )
        return parsedSession?.copy(
            refreshToken = parsedSession.refreshToken ?: currentSession.refreshToken,
            expiresIn = parsedSession.expiresIn ?: currentSession.expiresIn,
            userUuid = parsedSession.userUuid ?: currentSession.userUuid,
            userEmail = parsedSession.userEmail ?: currentSession.userEmail,
            loginData = currentSession.loginData ?: parsedSession.loginData,
        )
    }
}
