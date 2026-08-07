package com.folderspan.pro.data.remote.account

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.network.ACCOUNT_DEVICE_WEBSOCKET_SUBPROTOCOL
import com.folderspan.pro.core.network.AccountDeviceDeclarationPayload
import com.folderspan.pro.core.network.AccountDeviceServerMessage
import com.folderspan.pro.core.network.accountDeviceWebSocketUrl
import com.folderspan.pro.core.network.decodeAccountDeviceServerMessage
import com.folderspan.pro.core.network.encodeAccountDeviceHello
import com.folderspan.pro.core.network.encodeAccountDevicePresenceSync
import com.folderspan.pro.data.remote.api.UserApiService
import com.folderspan.pro.domain.usecase.AccountDeviceChannel
import com.folderspan.pro.domain.usecase.AccountDeviceChannelFailure
import com.folderspan.pro.domain.usecase.AccountDeviceChannelFailureKind
import com.folderspan.pro.domain.usecase.AccountDeviceChannelListener
import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.client.request.url
import io.ktor.http.HttpHeaders
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import io.ktor.util.generateNonceBlocking
import kotlin.time.Clock

data class AccountDeviceWebSocketRequest(
    val url: String,
    val subprotocol: String,
)

fun interface AccountDeviceWebSocketExecutor {
    suspend fun run(
        request: AccountDeviceWebSocketRequest,
        helloMessage: String,
        onTextMessage: suspend (String) -> String?,
    )
}

class KtorAccountDeviceChannel(
    client: HttpClient,
    private val userApiService: UserApiService,
    private val gatewayBaseUrl: String? = null,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val messageIdProvider: () -> String = { generateNonceBlocking() },
    private val webSocketExecutor: AccountDeviceWebSocketExecutor = KtorAccountDeviceWebSocketExecutor(client),
) : AccountDeviceChannel {
    override suspend fun run(
        token: String,
        declaration: AccountDeviceDeclarationPayload,
        listener: AccountDeviceChannelListener,
    ) {
        val ticket = when (val result = userApiService.createAccountDeviceWebSocketTicket(token)) {
            is ApiResult.Success -> result.data
            is ApiResult.Failure -> throw AccountDeviceChannelFailure(
                kind = result.statusCode.toFailureKind(),
                safeMessage = "账号设备连接凭证获取失败",
                cause = result.cause,
            )
        }
        if (ticket.ticket.isBlank() || ticket.expiresAt <= nowMillis()) {
            throw AccountDeviceChannelFailure(
                kind = AccountDeviceChannelFailureKind.Transient,
                safeMessage = "账号设备连接凭证已失效",
            )
        }

        listener.onConnecting()
        try {
            webSocketExecutor.run(
                request = AccountDeviceWebSocketRequest(
                    url = accountDeviceWebSocketUrl(
                        ticket.ticket,
                        gatewayBaseUrl ?: com.folderspan.pro.core.network.runtimeGatewayBaseUrl(),
                    ),
                    subprotocol = ACCOUNT_DEVICE_WEBSOCKET_SUBPROTOCOL,
                ),
                helloMessage = encodeAccountDeviceHello(
                    declaration = declaration,
                    messageId = messageIdProvider(),
                    sentAt = nowMillis(),
                ),
            ) { rawMessage ->
                val message = try {
                    decodeAccountDeviceServerMessage(rawMessage)
                } catch (error: Throwable) {
                    throw AccountDeviceChannelFailure(
                        kind = AccountDeviceChannelFailureKind.ProtocolUnsupported,
                        safeMessage = "账号设备消息版本不受支持",
                        cause = error,
                    )
                }
                if (listener.onMessage(message)) {
                    encodeAccountDevicePresenceSync(
                        messageId = messageIdProvider(),
                        sentAt = nowMillis(),
                    )
                } else {
                    null
                }
            }
        } catch (error: AccountDeviceChannelFailure) {
            throw error
        } catch (error: ResponseException) {
            throw AccountDeviceChannelFailure(
                kind = error.response.status.value.toFailureKind(),
                safeMessage = "账号设备在线连接失败",
                cause = error,
            )
        }
    }
}

private class KtorAccountDeviceWebSocketExecutor(
    private val client: HttpClient,
) : AccountDeviceWebSocketExecutor {
    override suspend fun run(
        request: AccountDeviceWebSocketRequest,
        helloMessage: String,
        onTextMessage: suspend (String) -> String?,
    ) {
        client.webSocket(
            request = {
                url(request.url)
                header(HttpHeaders.SecWebSocketProtocol, request.subprotocol)
            },
        ) {
            send(Frame.Text(helloMessage))
            for (frame in incoming) {
                if (frame !is Frame.Text) continue
                onTextMessage(frame.readText())?.let { response ->
                    send(Frame.Text(response))
                }
            }
        }
    }
}

private fun Int?.toFailureKind(): AccountDeviceChannelFailureKind = when (this) {
    401 -> AccountDeviceChannelFailureKind.LoginRequired
    403 -> AccountDeviceChannelFailureKind.DeviceRevoked
    426 -> AccountDeviceChannelFailureKind.ProtocolUnsupported
    else -> AccountDeviceChannelFailureKind.Transient
}
