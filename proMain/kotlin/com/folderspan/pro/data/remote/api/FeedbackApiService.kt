package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.data.remote.dto.FeedbackDeleteRequest
import com.folderspan.pro.data.remote.dto.FeedbackSubmitRequest
import com.folderspan.pro.data.remote.dto.FeedbackSupplementRequest
import com.folderspan.pro.data.remote.dto.FeedbackUpdateRequest
import com.folderspan.pro.data.remote.dto.FeedbackWithdrawRequest
import com.folderspan.pro.domain.model.FeedbackDownload
import com.folderspan.pro.domain.model.FeedbackListQuery
import com.folderspan.pro.domain.model.FeedbackUpload
import com.folderspan.pro.domain.model.MAX_FEEDBACK_ATTACHMENT_BYTES
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.decodeURLPart
import io.ktor.utils.io.readAvailable

class FeedbackApiService(
    client: HttpClient,
    config: GatewayConfig = GatewayConfig(),
) : BaseApiService(client, config) {

    suspend fun categories(): JsonResult = jsonCall {
        client.get(routes.feedback("/categories"))
    }

    suspend fun submit(request: FeedbackSubmitRequest, token: String? = null): JsonResult = jsonCall {
        client.post(routes.feedback()) {
            token?.takeIf(String::isNotBlank)?.let { auth(it) }
            setBody(request)
        }
    }

    suspend fun list(query: FeedbackListQuery, token: String): JsonResult = jsonCall {
        client.get(routes.feedback()) {
            auth(token)
            query.type?.takeIf(String::isNotBlank)?.let { parameter("type", it) }
            query.platform?.takeIf(String::isNotBlank)?.let { parameter("platform", it) }
            query.startTimeEpochSeconds?.let { parameter("startTime", it) }
            query.endTimeEpochSeconds?.let { parameter("endTime", it) }
            parameter("page", query.page.coerceAtLeast(1))
            parameter("pageSize", query.pageSize.coerceIn(1, 100))
        }
    }

    suspend fun update(request: FeedbackUpdateRequest, token: String): JsonResult = jsonCall {
        client.put(routes.feedback()) {
            auth(token)
            setBody(request)
        }
    }

    suspend fun delete(uuids: List<String>, token: String): JsonResult = jsonCall {
        client.delete(routes.feedback()) {
            auth(token)
            setBody(FeedbackDeleteRequest(uuids))
        }
    }

    suspend fun detail(uuid: String, token: String): JsonResult = jsonCall {
        client.get(routes.feedback("/${uuid.pathSegment()}")) { auth(token) }
    }

    suspend fun markRead(uuid: String, token: String): JsonResult = jsonCall {
        client.post(routes.feedback("/${uuid.pathSegment()}/read")) { auth(token) }
    }

    suspend fun supplement(uuid: String, content: String, token: String): JsonResult = jsonCall {
        client.post(routes.feedback("/${uuid.pathSegment()}/supplements")) {
            auth(token)
            setBody(FeedbackSupplementRequest(content))
        }
    }

    suspend fun withdraw(uuid: String, reason: String?, token: String): JsonResult = jsonCall {
        client.post(routes.feedback("/${uuid.pathSegment()}/withdraw")) {
            auth(token)
            setBody(FeedbackWithdrawRequest(reason))
        }
    }

    suspend fun upload(uuid: String, upload: FeedbackUpload, token: String): JsonResult = jsonCall {
        val contentType = runCatching { ContentType.parse(upload.contentType) }
            .getOrDefault(ContentType.Application.OctetStream)
        client.post(routes.feedback("/${uuid.pathSegment()}/attachments")) {
            auth(token)
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            key = "file",
                            value = upload.bytes,
                            headers = Headers.build {
                                append(HttpHeaders.ContentType, contentType.toString())
                                append(
                                    HttpHeaders.ContentDisposition,
                                    "filename=\"${sanitizeFeedbackFileName(upload.fileName) ?: "attachment"}\"",
                                )
                            },
                        )
                    },
                ),
            )
        }
    }

    suspend fun download(
        uuid: String,
        attachmentUuid: String,
        token: String,
    ): ApiResult<FeedbackDownload> = responseCall(
        request = {
            client.get(
                routes.feedback(
                    "/${uuid.pathSegment()}/attachments/${attachmentUuid.pathSegment()}",
                ),
            ) { auth(token) }
        },
        transform = { response ->
            FeedbackDownload(
                fileName = parseFeedbackContentDispositionFileName(
                    response.headers[HttpHeaders.ContentDisposition],
                ),
                contentType = response.headers[HttpHeaders.ContentType],
                bytes = response.bodyAsChannel().readAllBytesBounded(MAX_FEEDBACK_ATTACHMENT_BYTES),
            )
        },
    )
}

internal fun parseFeedbackContentDispositionFileName(value: String?): String? {
    if (value.isNullOrBlank()) return null
    val parameters = value.split(';').drop(1).map(String::trim)
    val encoded = parameters.firstOrNull { it.startsWith("filename*=", ignoreCase = true) }
        ?.substringAfter('=')
        ?.trim()
        ?.trim('"')
        ?.substringAfter("''", missingDelimiterValue = "")
        ?.takeIf(String::isNotBlank)
        ?.let { runCatching { it.decodeURLPart() }.getOrDefault(it) }
    val plain = parameters.firstOrNull { it.startsWith("filename=", ignoreCase = true) }
        ?.substringAfter('=')
        ?.trim()
        ?.trim('"')
    return sanitizeFeedbackFileName(encoded ?: plain)
}

internal fun sanitizeFeedbackFileName(value: String?): String? = value
    ?.replace('\\', '/')
    ?.substringAfterLast('/')
    ?.filterNot(Char::isISOControl)
    ?.trim()
    ?.takeIf { it.isNotEmpty() && it != "." && it != ".." }

private fun String.pathSegment(): String =
    trim().also { require(it.isNotEmpty()) { "Empty feedback identifier" } }
        .replace("/", "")
        .replace("\\", "")

private suspend fun io.ktor.utils.io.ByteReadChannel.readAllBytesBounded(limit: Long): ByteArray {
    val chunks = mutableListOf<ByteArray>()
    var total = 0
    val buffer = ByteArray(64 * 1024)
    while (!isClosedForRead) {
        val read = readAvailable(buffer, 0, buffer.size)
        if (read <= 0) break
        total += read
        require(total.toLong() <= limit) { "Attachment exceeds download limit" }
        chunks += buffer.copyOf(read)
    }
    return ByteArray(total).also { result ->
        var offset = 0
        chunks.forEach { chunk ->
            chunk.copyInto(result, offset)
            offset += chunk.size
        }
    }
}
