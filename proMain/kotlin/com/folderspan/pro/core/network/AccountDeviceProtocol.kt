package com.folderspan.pro.core.network

import com.folderspan.service.account.AccountDeviceHttpsEndpoint
import com.folderspan.service.account.AccountDevicePresence
import io.ktor.http.encodeURLQueryComponent
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

internal const val ACCOUNT_DEVICE_WEBSOCKET_SUBPROTOCOL = "folderspan.account-devices.v1"
internal const val ACCOUNT_DEVICE_WEBSOCKET_PATH = "/api/v1/user/devices/ws"

@Serializable
data class AccountDeviceHttpsEndpointPayload(
    val host: String,
    val port: Int,
    val tlsFingerprintSha256: String,
)

@Serializable
data class AccountDeviceDeclarationPayload(
    val name: String,
    val type: String,
    val pathSeparator: String,
    val appVersion: String,
    val capabilities: List<String>,
    val httpsEndpoint: AccountDeviceHttpsEndpointPayload? = null,
)

@Serializable
data class AccountDeviceOnlinePayload(
    val deviceKey: String,
    val name: String,
    val type: String,
    val pathSeparator: String,
    val appVersion: String,
    val capabilities: List<String>,
    val httpsEndpoint: AccountDeviceHttpsEndpointPayload? = null,
    val sessionId: String,
    val onlineAt: Long,
    val lastSeenAt: Long,
) {
    fun toPresence(): AccountDevicePresence = AccountDevicePresence(
        deviceKey = deviceKey,
        name = name,
        type = type,
        pathSeparator = pathSeparator,
        appVersion = appVersion,
        capabilities = capabilities.toSet(),
        httpsEndpoint = httpsEndpoint?.let { endpoint ->
            AccountDeviceHttpsEndpoint(
                host = endpoint.host,
                port = endpoint.port,
                tlsFingerprintSha256 = endpoint.tlsFingerprintSha256,
            )
        },
        sessionId = sessionId,
        onlineAt = onlineAt,
        lastSeenAt = lastSeenAt,
    )
}

@Serializable
data class AccountDeviceServerEnvelope(
    val version: Int,
    val type: String,
    val messageId: String,
    val requestId: String? = null,
    val sentAt: Long,
    val revision: Long? = null,
    val payload: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class AccountDeviceReadyPayload(
    val sessionId: String,
    val deviceKey: String,
    val heartbeatIntervalMs: Long,
    val heartbeatTimeoutMs: Long,
    val devices: List<AccountDeviceOnlinePayload> = emptyList(),
)

@Serializable
data class AccountDeviceSnapshotPayload(
    val devices: List<AccountDeviceOnlinePayload> = emptyList(),
)

@Serializable
data class AccountDeviceChangedPayload(
    val device: AccountDeviceOnlinePayload,
)

@Serializable
data class AccountDeviceOfflinePayload(
    val deviceKey: String,
    val sessionId: String? = null,
    val reason: String? = null,
)

@Serializable
data class AccountDeviceRevokedPayload(
    val deviceKey: String,
    val reason: String? = null,
)

@Serializable
data class AccountDeviceErrorPayload(
    val code: String,
    val message: String = "",
    val retryable: Boolean = false,
    val details: JsonObject = JsonObject(emptyMap()),
)

sealed interface AccountDeviceServerMessage {
    val envelope: AccountDeviceServerEnvelope

    data class Ready(
        override val envelope: AccountDeviceServerEnvelope,
        val payload: AccountDeviceReadyPayload,
    ) : AccountDeviceServerMessage

    data class Snapshot(
        override val envelope: AccountDeviceServerEnvelope,
        val payload: AccountDeviceSnapshotPayload,
    ) : AccountDeviceServerMessage

    data class Online(
        override val envelope: AccountDeviceServerEnvelope,
        val payload: AccountDeviceChangedPayload,
    ) : AccountDeviceServerMessage

    data class Updated(
        override val envelope: AccountDeviceServerEnvelope,
        val payload: AccountDeviceChangedPayload,
    ) : AccountDeviceServerMessage

    data class Offline(
        override val envelope: AccountDeviceServerEnvelope,
        val payload: AccountDeviceOfflinePayload,
    ) : AccountDeviceServerMessage

    data class Revoked(
        override val envelope: AccountDeviceServerEnvelope,
        val payload: AccountDeviceRevokedPayload,
    ) : AccountDeviceServerMessage

    data class Error(
        override val envelope: AccountDeviceServerEnvelope,
        val payload: AccountDeviceErrorPayload,
    ) : AccountDeviceServerMessage

    data class Unknown(override val envelope: AccountDeviceServerEnvelope) : AccountDeviceServerMessage
}

fun decodeAccountDeviceServerMessage(text: String): AccountDeviceServerMessage {
    val envelope = defaultJson.decodeFromString<AccountDeviceServerEnvelope>(text)
    require(envelope.version == 1) { "Unsupported account-device protocol version" }
    return when (envelope.type) {
        "session.ready" -> AccountDeviceServerMessage.Ready(
            envelope,
            defaultJson.decodeFromJsonElement(envelope.payload),
        )

        "presence.snapshot" -> AccountDeviceServerMessage.Snapshot(
            envelope,
            defaultJson.decodeFromJsonElement(envelope.payload),
        )

        "device.online" -> AccountDeviceServerMessage.Online(
            envelope,
            defaultJson.decodeFromJsonElement(envelope.payload),
        )

        "device.updated" -> AccountDeviceServerMessage.Updated(
            envelope,
            defaultJson.decodeFromJsonElement(envelope.payload),
        )

        "device.offline" -> AccountDeviceServerMessage.Offline(
            envelope,
            defaultJson.decodeFromJsonElement(envelope.payload),
        )

        "device.revoked" -> AccountDeviceServerMessage.Revoked(
            envelope,
            defaultJson.decodeFromJsonElement(envelope.payload),
        )

        "error" -> AccountDeviceServerMessage.Error(
            envelope,
            defaultJson.decodeFromJsonElement(envelope.payload),
        )

        else -> AccountDeviceServerMessage.Unknown(envelope)
    }
}

fun encodeAccountDeviceHello(
    declaration: AccountDeviceDeclarationPayload,
    messageId: String,
    sentAt: Long,
): String = encodeAccountDeviceClientMessage(
    type = "device.hello",
    payload = defaultJson.encodeToJsonElement(declaration),
    messageId = messageId,
    sentAt = sentAt,
)

fun encodeAccountDeviceUpdate(
    declaration: AccountDeviceDeclarationPayload,
    messageId: String,
    sentAt: Long,
): String = encodeAccountDeviceClientMessage(
    type = "device.update",
    payload = defaultJson.encodeToJsonElement(declaration),
    messageId = messageId,
    sentAt = sentAt,
)

fun encodeAccountDevicePresenceSync(messageId: String, sentAt: Long): String =
    encodeAccountDeviceClientMessage(
        type = "presence.sync",
        payload = JsonObject(emptyMap()),
        messageId = messageId,
        sentAt = sentAt,
    )

private fun encodeAccountDeviceClientMessage(
    type: String,
    payload: JsonElement,
    messageId: String,
    sentAt: Long,
): String = defaultJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("version", 1)
        put("type", type)
        put("messageId", messageId)
        put("sentAt", sentAt)
        put("payload", payload)
    },
)

fun accountDeviceWebSocketUrl(
    ticket: String,
    gatewayBaseUrl: String = runtimeGatewayBaseUrl(),
): String {
    val trimmed = gatewayBaseUrl.trim().trimEnd('/')
    val websocketBase = when {
        trimmed.startsWith("https://", ignoreCase = true) -> "wss://" + trimmed.substringAfter("://")
        trimmed.startsWith("http://", ignoreCase = true) -> "ws://" + trimmed.substringAfter("://")
        else -> trimmed
    }
    return "$websocketBase$ACCOUNT_DEVICE_WEBSOCKET_PATH?ticket=${ticket.encodeURLQueryComponent()}"
}
