package com.folderspan.pro.data.remote.api

import strings.AppStrings
import com.folderspan.pro.core.network.AccountLifecycleDenied
import com.folderspan.pro.domain.usecase.AccountIdentity

import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.RouteBuilder
import com.folderspan.pro.core.network.cache.ApiCacheKey
import com.folderspan.pro.core.network.cache.ApiCachePolicy
import com.folderspan.pro.core.network.cache.ApiResponseCacheStore
import com.folderspan.pro.core.network.cache.FileApiResponseCacheStore
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement.Companion.serializer

abstract class BaseApiService(
    protected val client: HttpClient,
    protected val config: GatewayConfig,
    private val cacheStore: ApiResponseCacheStore = FileApiResponseCacheStore(),
) {

    protected val routes = RouteBuilder(config)
    var lifecycleIdentity: (() -> AccountIdentity?)? = null
    var onLifecycleFailure: ((AccountIdentity, String) -> Unit)? = null

    protected suspend fun <T> safeCall(block: suspend () -> T): ApiResult<T> {
        val identity = lifecycleIdentity?.invoke()
        return try {
            ApiResult.Success(block())
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            ApiResult.Failure(
                message = resolveFailureMessage(t),
                cause = t,
                statusCode = t.responseStatusCode(),
                apiCode = (t as? ApiBusinessException)?.apiCode ?: (t as? ApiHttpStatusException)?.apiCode,
                messageKey = t.apiMessageKey(),
            ).also { failure -> identity?.let { handleLifecycleFailure(it, failure) } }
        }
    }

    protected suspend fun <T> responseCall(
        request: suspend () -> HttpResponse,
        transform: suspend (HttpResponse) -> T,
    ): ApiResult<T> = safeCall {
        val response = request()
        response.requireHttpSuccess()
        transform(response)
    }

    protected suspend fun jsonCall(
        cachePolicy: ApiCachePolicy? = null,
        cacheKey: ApiCacheKey? = null,
        block: suspend () -> HttpResponse,
    ): JsonResult {
        if (cachePolicy == null || cacheKey == null) {
            return safeCall { parseJsonResponse(block()) }
        }

        val identity = lifecycleIdentity?.invoke()
        return try {
            val payload = parseJsonResponse(block())
            if (identity != null && lifecycleIdentity?.invoke() != identity) return ApiResult.Failure(AppStrings.ui_please_log_before_continuing)
            runCatching { cacheStore.write(cacheKey, payload, cachePolicy) }
            ApiResult.Success(payload)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val cachedPayload = if (cachePolicy.allowFallback && t.allowsCacheFallback()) {
                runCatching { cacheStore.read(cacheKey, cachePolicy.namespace) }
                    .getOrNull()
                    ?.takeIf { it.isSuccessfulApiPayload() }
            } else {
                null
            }
            if (cachedPayload != null) {
                ApiResult.Success(cachedPayload)
            } else {
                ApiResult.Failure(
                    message = resolveFailureMessage(t),
                    cause = t,
                    statusCode = t.responseStatusCode(),
                    apiCode = (t as? ApiBusinessException)?.apiCode ?: (t as? ApiHttpStatusException)?.apiCode,
                    messageKey = t.apiMessageKey(),
                ).also { failure -> identity?.let { handleLifecycleFailure(it, failure) } }
            }
        }
    }

    private fun handleLifecycleFailure(identity: AccountIdentity, failure: ApiResult.Failure) {
        failure.messageKey?.takeIf { it == "user.account_deletion.restricted" || it == "user.account_deletion.expired" }
            ?.let { onLifecycleFailure?.invoke(identity, it) }
    }

    protected suspend fun cachedJsonPayload(
        cachePolicy: ApiCachePolicy,
        cacheKey: ApiCacheKey,
    ): JsonElement? =
        runCatching { cacheStore.read(cacheKey, cachePolicy.namespace) }
            .getOrNull()
            ?.takeIf { it.isSuccessfulApiPayload() }

    protected fun HttpRequestBuilder.auth(token: String) {
        val normalizedToken = normalizeAccessToken(token) ?: token.trim()
        header(HttpHeaders.Authorization, "Bearer $normalizedToken")
    }

    protected fun cacheKey(
        method: String,
        url: String,
        queryParameters: List<Pair<String, String>> = emptyList(),
        body: ByteArray? = null,
        userScope: String? = null,
    ): ApiCacheKey =
        ApiCacheKey.from(
            method = method,
            url = url,
            queryParameters = queryParameters,
            body = body,
            userScope = userScope,
        )

    protected fun <T> cacheBody(
        serializer: SerializationStrategy<T>,
        value: T,
        json: Json = com.folderspan.pro.core.network.defaultJson,
    ): ByteArray =
        json.encodeToString(serializer, value).encodeToByteArray()

    protected fun cacheBody(value: JsonElement): ByteArray =
        com.folderspan.pro.core.network.defaultJson
            .encodeToString(serializer(), value)
            .encodeToByteArray()
}

private suspend fun parseJsonResponse(response: HttpResponse): JsonElement {
    response.requireHttpSuccess()
    val payload = response.body<JsonElement>()
    val messageKey = (payload as? JsonObject)
        ?.get("messageKey")?.let { it as? JsonPrimitive }?.content
    val code = payload.apiCode()
    if (code != null && code != 0) {
        throw ApiBusinessException(
            apiCode = code,
            messageKey = messageKey,
            message = payload.apiMessage() ?: AppStrings.ui_operation_failed_please_try_again_later,
        )
    }
    return payload
}

private suspend fun resolveFailureMessage(throwable: Throwable): String =
    when (throwable) {
        is AccountLifecycleDenied -> when (throwable.key) {
            "user.account_deletion.restricted" -> AppStrings.ui_account_deletion_restricted
            "user.account_deletion.expired" -> AppStrings.ui_account_deletion_expired
            else -> AppStrings.ui_account_deletion_unavailable
        }
        is ApiBusinessException -> throwable.message ?: AppStrings.ui_operation_failed_please_try_again_later
        is ApiHttpStatusException -> throwable.message ?: AppStrings.ui_operation_failed_please_try_again_later
        is ResponseException -> {
            parseApiMessage(throwable.response.bodyAsText())
                ?: throwable.message
                ?: AppStrings.ui_operation_failed_please_try_again_later
        }

        is IOException -> AppStrings.ui_network_connection_failed_please_check_network_try_again
        else -> throwable.message ?: AppStrings.ui_operation_failed_please_try_again_later
    }

internal class ApiBusinessException(
    val apiCode: Int,
    val messageKey: String? = null,
    message: String,
) : IllegalStateException(message)

internal class ApiHttpStatusException(
    val statusCode: Int,
    message: String,
    val messageKey: String? = null,
    val apiCode: Int? = null,
) : IllegalStateException(message)

private suspend fun HttpResponse.requireHttpSuccess() {
    if (status.value in 200..299) return
    val raw = bodyAsText()
    val payload = runCatching { Json.parseToJsonElement(raw) }.getOrNull()
    val key = ((payload as? JsonObject)?.get("messageKey") as? JsonPrimitive)?.content
    throw ApiHttpStatusException(status.value, payload?.apiMessage() ?: AppStrings.ui_operation_failed_please_try_again_later, key, payload?.apiCode())
}

private fun Throwable.allowsCacheFallback(): Boolean {
    if (this is ApiBusinessException || this is AccountLifecycleDenied) return false
    val status = when (this) {
        is ApiHttpStatusException -> HttpStatusCode.fromValue(statusCode)
        is ResponseException -> response.status
        else -> null
    }
    return status == null || status.value >= 500
}

private fun Throwable.responseStatusCode(): Int? =
    when (this) {
        is ApiHttpStatusException -> statusCode
        is ResponseException -> response.status.value
        else -> null
    }

private fun JsonElement.isSuccessfulApiPayload(): Boolean {
    val code = apiCode()
    return code == null || code == 0
}

private suspend fun Throwable.apiMessageKey(): String? = when (this) {
    is AccountLifecycleDenied -> key
    is ApiBusinessException -> messageKey
    is ApiHttpStatusException -> messageKey
    is ResponseException -> runCatching {
        val payload = kotlinx.serialization.json.Json.parseToJsonElement(response.bodyAsText())
        ((payload as? JsonObject)?.get("messageKey") as? JsonPrimitive)?.content
    }.getOrNull()
    else -> null
}
