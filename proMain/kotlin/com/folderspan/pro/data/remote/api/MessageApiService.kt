package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.dto.MessageEnvelopeDto
import com.folderspan.pro.data.remote.dto.MessageListDataDto
import com.folderspan.pro.domain.model.ANNOUNCEMENT_LIST_TYPE
import com.folderspan.pro.domain.model.AnnouncementQuery
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode

class MessageApiService(
    client: HttpClient,
    config: GatewayConfig = GatewayConfig(),
) : BaseApiService(client, config) {
    suspend fun listMessages(
        query: AnnouncementQuery,
    ): ApiResult<MessageEnvelopeDto<MessageListDataDto>> = safeCall {
        val page = query.page.coerceAtLeast(1)
        val pageSize = query.pageSize.coerceIn(1, 100)
        val response = client.get(routes.message()) {
            parameter("type", query.type.ifBlank { ANNOUNCEMENT_LIST_TYPE })
            parameter("platform", query.platform)
            parameter("page", page)
            parameter("pageSize", pageSize)
        }
        if (response.status == HttpStatusCode.NotFound) {
            return@safeCall MessageEnvelopeDto(
                data = MessageListDataDto(page = page, pageSize = pageSize),
            )
        }
        if (response.status.value !in 200..299) {
            throw ApiHttpStatusException(response.status.value, response.bodyAsText())
        }
        defaultJson.decodeFromString(response.bodyAsText())
    }
}
