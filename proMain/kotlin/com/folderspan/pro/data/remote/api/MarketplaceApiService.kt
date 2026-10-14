package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.core.network.GatewayConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.client.statement.bodyAsChannel
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.data.repository.readMarketplaceBytes
import kotlinx.serialization.json.*
import io.github.skeptick.libres.LibresSettings

class MarketplaceApiService(client: HttpClient, config: GatewayConfig = GatewayConfig()) : BaseApiService(client, config) {
    suspend fun media(path: String): ApiResult<ByteArray> {
        if (!Regex("/api/v1/plugins/publications/[a-f0-9-]{36}/media/[a-f0-9-]{36}").matches(path)) {
            return ApiResult.Failure(strings.AppStrings.ui_operation_failed_please_try_again_later)
        }
        return responseCall({ client.get(config.baseUrl.trimEnd('/') + path) }) { response ->
            response.bodyAsChannel().readMarketplaceBytes(5L * 1024 * 1024) { _, _ -> }
        }
    }

    suspend fun read(path: String, token: String? = null): JsonResult = jsonCall {
        client.get(config.baseUrl.trimEnd('/') + path) {
            token?.let { auth(it) }
            header(HttpHeaders.AcceptLanguage, marketplaceLocale())
        }
    }
    suspend fun write(path: String, token: String?, body: JsonObject = buildJsonObject {}): JsonResult = jsonCall {
        client.post(config.baseUrl.trimEnd('/') + path) {
            token?.let { auth(it) }
            header(HttpHeaders.AcceptLanguage, marketplaceLocale())
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
    }
}
internal fun marketplaceLocale(): String = if (LibresSettings.languageCode == "zhHans") "zh-CN" else "en-US"
