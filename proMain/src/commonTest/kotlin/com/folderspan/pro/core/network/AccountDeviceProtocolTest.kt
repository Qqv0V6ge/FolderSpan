package com.folderspan.pro.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AccountDeviceProtocolTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun helloContainsRequiredEnvelopeAndDeclarationFields() {
        val encoded = encodeAccountDeviceHello(
            declaration = declaration(),
            messageId = "message-1",
            sentAt = 100L,
        )
        val root = json.parseToJsonElement(encoded).jsonObject

        assertEquals(1, root.getValue("version").jsonPrimitive.content.toInt())
        assertEquals("device.hello", root.getValue("type").jsonPrimitive.content)
        assertEquals("message-1", root.getValue("messageId").jsonPrimitive.content)
        assertEquals("device", root.getValue("payload").jsonObject.getValue("name").jsonPrimitive.content)
    }

    @Test
    fun unknownEnvelopeAndPayloadFieldsAreIgnored() {
        val decoded = decodeAccountDeviceServerMessage(
            """
            {
              "version": 1,
              "type": "session.ready",
              "messageId": "server-1",
              "sentAt": 100,
              "revision": 4,
              "futureEnvelope": true,
              "payload": {
                "sessionId": "session-1",
                "deviceKey": "device-a",
                "heartbeatIntervalMs": 20000,
                "heartbeatTimeoutMs": 60000,
                "devices": [],
                "futurePayload": "ignored"
              }
            }
            """.trimIndent(),
        )

        val ready = assertIs<AccountDeviceServerMessage.Ready>(decoded)
        assertEquals(4L, ready.envelope.revision)
        assertEquals("device-a", ready.payload.deviceKey)
    }

    @Test
    fun errorMessageUsesStableCodeAndRetryFlag() {
        val decoded = decodeAccountDeviceServerMessage(
            """
            {
              "version": 1,
              "type": "error",
              "messageId": "server-error",
              "sentAt": 100,
              "payload": {
                "code": "INVALID_DEVICE",
                "message": "设备信息不合法",
                "retryable": false,
                "details": {}
              }
            }
            """.trimIndent(),
        )

        val error = assertIs<AccountDeviceServerMessage.Error>(decoded)
        assertEquals("INVALID_DEVICE", error.payload.code)
        assertFalse(error.payload.retryable)
    }

    @Test
    fun protocolModelsDoNotContainAuthenticationSecrets() {
        val rendered = declaration().toString()

        assertFalse(rendered.contains("accessToken", ignoreCase = true))
        assertFalse(rendered.contains("signature", ignoreCase = true))
        assertFalse(rendered.contains("ticket", ignoreCase = true))
    }

    @Test
    fun websocketUrlEscapesTicketAndUsesWebsocketScheme() {
        val url = accountDeviceWebSocketUrl("ticket+/= value", "https://example.test")

        assertTrue(url.startsWith("wss://example.test/api/v1/user/devices/ws?ticket="))
        assertFalse(url.endsWith("ticket+/= value"))
    }

    private fun declaration() = AccountDeviceDeclarationPayload(
        name = "device",
        type = "JVM",
        pathSeparator = "/",
        appVersion = "1.0",
        capabilities = listOf("https", "webrtc"),
        httpsEndpoint = AccountDeviceHttpsEndpointPayload(
            host = "192.168.1.2",
            port = 12040,
            tlsFingerprintSha256 = "ab".repeat(32),
        ),
    )
}
