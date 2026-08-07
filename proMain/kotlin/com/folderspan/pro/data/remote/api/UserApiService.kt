package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.core.network.cache.ApiCachePolicy
import com.folderspan.pro.core.network.cache.ApiResponseCacheStore
import com.folderspan.pro.core.network.cache.FileApiResponseCacheStore
import com.folderspan.pro.data.remote.dto.*
import io.ktor.client.*
import io.ktor.client.request.*
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * user-api wrapper for requests defined under http/user-api.
 */
class UserApiService(
    client: HttpClient,
    config: GatewayConfig = GatewayConfig(),
    cacheStore: ApiResponseCacheStore = FileApiResponseCacheStore(),
) : BaseApiService(client, config, cacheStore) {

    suspend fun ping(): ApiResult<Unit> = safeCall {
        val response = client.get(routes.user("/ping"))
        check(response.status.value in 200..299) {
            "Ping failed (${response.status.value})"
        }
    }

    suspend fun register(
        request: RegisterRequest,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/register")
        val body = cacheBody(RegisterRequest.serializer(), request)
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let { cacheKey(method = "POST", url = url, body = body) },
        ) {
            client.post(url) {
                setBody(request)
            }
        }
    }

    suspend fun login(
        request: LoginRequest,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/login")
        val body = cacheBody(LoginRequest.serializer(), request)
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let { cacheKey(method = "POST", url = url, body = body) },
        ) {
            client.post(url) {
                setBody(request)
            }
        }
    }

    suspend fun refreshToken(
        refreshToken: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/token/refresh")
        val request = RefreshTokenRequest(refreshToken)
        val body = cacheBody(RefreshTokenRequest.serializer(), request)
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "POST",
                    url = url,
                    body = body,
                    userScope = refreshToken,
                )
            },
        ) {
            client.post(url) {
                setBody(request)
            }
        }
    }

    suspend fun me(
        token: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/profile")
        return jsonCall(
            cachePolicy = cachePolicy,
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    userScope = token,
                )
            },
        ) {
            client.get(url) {
                auth(token)
            }
        }
    }

    suspend fun cachedMe(
        token: String,
        cachePolicy: ApiCachePolicy,
    ): JsonResult? {
        val url = routes.user("/profile")
        val payload = cachedJsonPayload(
            cachePolicy = cachePolicy,
            cacheKey = cacheKey(
                method = "GET",
                url = url,
                userScope = token,
            ),
        ) ?: return null
        return ApiResult.Success(payload)
    }

    suspend fun profile(
        uuid: String,
        token: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/profile/$uuid")
        return jsonCall(
            cachePolicy = cachePolicy,
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    userScope = token,
                )
            },
        ) {
            client.get(url) {
                auth(token)
            }
        }
    }

    suspend fun listDevices(
        token: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/devices")
        return jsonCall(
            cachePolicy = cachePolicy,
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "GET",
                    url = url,
                    userScope = token,
                )
            },
        ) {
            client.get(url) {
                auth(token)
            }
        }
    }

    suspend fun createAccountDeviceWebSocketTicket(
        token: String,
    ): ApiResult<AccountDeviceWebSocketTicket> {
        val result = jsonCall {
            client.post(routes.user("/devices/ws-tickets")) {
                auth(token)
            }
        }
        return when (result) {
            is ApiResult.Success -> runCatching {
                defaultJson.decodeFromJsonElement<AccountDeviceWebSocketTicketResponse>(result.data).data
            }.fold(
                onSuccess = { ticket -> ApiResult.Success(ticket) },
                onFailure = { error ->
                    ApiResult.Failure(
                        message = "Invalid account-device ticket response",
                        cause = error,
                    )
                },
            )

            is ApiResult.Failure -> result
        }
    }

    suspend fun deleteDevice(
        id: Long,
        token: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/devices/$id")
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "DELETE",
                    url = url,
                    userScope = token,
                )
            },
        ) {
            client.delete(url) {
                auth(token)
            }
        }
    }

    suspend fun updateProfile(
        request: UpdateProfileRequest,
        token: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/profile")
        val body = cacheBody(UpdateProfileRequest.serializer(), request)
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "PUT",
                    url = url,
                    body = body,
                    userScope = token,
                )
            },
        ) {
            client.put(url) {
                auth(token)
                setBody(request)
            }
        }
    }

    suspend fun forgotPassword(
        email: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/password/forgot")
        val request = ForgotPasswordRequest(email)
        val body = cacheBody(ForgotPasswordRequest.serializer(), request)
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let { cacheKey(method = "POST", url = url, body = body) },
        ) {
            client.post(url) {
                setBody(request)
            }
        }
    }

    suspend fun resetPassword(
        request: ResetPasswordRequest,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/password/reset")
        val body = cacheBody(ResetPasswordRequest.serializer(), request)
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let { cacheKey(method = "POST", url = url, body = body) },
        ) {
            client.post(url) {
                setBody(request)
            }
        }
    }

    suspend fun changePassword(
        request: ChangePasswordRequest,
        token: String,
        cachePolicy: ApiCachePolicy? = null,
    ): JsonResult {
        val url = routes.user("/password")
        val body = cacheBody(ChangePasswordRequest.serializer(), request)
        return jsonCall(
            cachePolicy = cachePolicy?.withoutFallback(),
            cacheKey = cachePolicy?.let {
                cacheKey(
                    method = "PUT",
                    url = url,
                    body = body,
                    userScope = token,
                )
            },
        ) {
            client.put(url) {
                auth(token)
                setBody(request)
            }
        }
    }

    private fun ApiCachePolicy.withoutFallback(): ApiCachePolicy =
        if (allowFallback) copy(allowFallback = false) else this
}
