package app.filemanager.signaling

import app.filemanager.module
import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Paths
import java.security.SecureRandom
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SignalingWebSocketTest {
    @Test
    fun joinAndPeerSync() = testApplication {
        application {
            module(testConfig())
        }
        val client = createClient {
            install(WebSockets)
        }

        runBlocking {
            val roomId = randomRoomId()
            val deviceA = testDevice("a")
            val deviceB = testDevice("b")

            val readyA = CompletableDeferred<Unit>()
            val peerJoinedA = CompletableDeferred<JsonObject>()
            val joinedB = CompletableDeferred<JsonObject>()

            val jobA = launch {
                client.webSocket("/ws") {
                    send(Frame.Text(buildJoin(roomId, deviceA)))
                    val joinedText = (incoming.receive() as Frame.Text).readText()
                    val joinedObj = parseJson(joinedText)
                    assertEquals("joined", joinedObj["type"]?.jsonPrimitive?.content)
                    assertTrue(joinedObj["peers"]?.jsonArray?.isEmpty() == true)
                    readyA.complete(Unit)

                    val peerText = (incoming.receive() as Frame.Text).readText()
                    peerJoinedA.complete(parseJson(peerText))

                    send(Frame.Text(buildLeave(roomId)))
                }
            }

            readyA.await()

            val jobB = launch {
                client.webSocket("/ws") {
                    send(Frame.Text(buildJoin(roomId, deviceB)))
                    val joinedText = (incoming.receive() as Frame.Text).readText()
                    joinedB.complete(parseJson(joinedText))
                    send(Frame.Text(buildLeave(roomId)))
                }
            }

            val peerJoinedObj = withTimeout(3_000) { peerJoinedA.await() }
            val joinedBObj = withTimeout(3_000) { joinedB.await() }

            assertEquals("peer-joined", peerJoinedObj["type"]?.jsonPrimitive?.content)
            assertEquals(deviceB.id, peerJoinedObj["from"]?.jsonObject?.get("id")?.jsonPrimitive?.content)

            val peersB = joinedBObj["peers"]?.jsonArray ?: error("Missing peers")
            assertEquals(1, peersB.size)
            assertEquals(deviceA.id, peersB[0].jsonObject["id"]?.jsonPrimitive?.content)

            jobB.join()
            jobA.join()
        }
    }

    @Test
    fun connectRequestRouting() = testApplication {
        application {
            module(testConfig())
        }
        val client = createClient {
            install(WebSockets)
        }

        runBlocking {
            val roomId = randomRoomId()
            val deviceA = testDevice("a")
            val deviceB = testDevice("b")

            val readyA = CompletableDeferred<Unit>()
            val readyB = CompletableDeferred<Unit>()
            val connectRequestOnB = CompletableDeferred<JsonObject>()

            val jobA = launch {
                client.webSocket("/ws") {
                    send(Frame.Text(buildJoin(roomId, deviceA)))
                    incoming.receive()
                    readyA.complete(Unit)
                    readyB.await()
                    send(Frame.Text(buildDirectedMessage("connect-request", roomId, deviceA, deviceB)))
                    send(Frame.Text(buildLeave(roomId)))
                }
            }

            readyA.await()

            val jobB = launch {
                client.webSocket("/ws") {
                    send(Frame.Text(buildJoin(roomId, deviceB)))
                    incoming.receive()
                    readyB.complete(Unit)
                    val requestText = (incoming.receive() as Frame.Text).readText()
                    connectRequestOnB.complete(parseJson(requestText))
                    send(Frame.Text(buildLeave(roomId)))
                }
            }

            val requestObj = withTimeout(3_000) { connectRequestOnB.await() }
            assertEquals("connect-request", requestObj["type"]?.jsonPrimitive?.content)
            assertEquals(deviceA.id, requestObj["from"]?.jsonObject?.get("id")?.jsonPrimitive?.content)
            assertEquals(deviceB.id, requestObj["to"]?.jsonObject?.get("id")?.jsonPrimitive?.content)

            jobB.join()
            jobA.join()
        }
    }
}

private fun testConfig(): SignalingConfig {
    return SignalingConfig(
        host = "127.0.0.1",
        port = 0,
        tls = TlsConfig(
            keystorePath = Paths.get("keystore.p12"),
            keystorePassword = "test",
            privateKeyPassword = null
        ),
        limits = LimitsConfig(
            roomMaxMembers = 8,
            roomIdleTimeoutMs = 30_000,
            messageMaxBytes = 65_536,
            rateLimitPerSecond = 100
        ),
        heartbeat = HeartbeatConfig(
            pingIntervalMs = 10_000,
            timeoutMs = 20_000
        )
    )
}

private fun buildJoin(roomId: String, device: SocketDevice): String {
    val payload = buildJsonObject {
        put("type", "join")
        put("roomId", roomId)
        put("from", buildDevice(device))
        put("ts", System.currentTimeMillis())
    }
    return SignalingJson.json.encodeToString(JsonObject.serializer(), payload)
}

private fun buildLeave(roomId: String): String {
    val payload = buildJsonObject {
        put("type", "leave")
        put("roomId", roomId)
        put("ts", System.currentTimeMillis())
    }
    return SignalingJson.json.encodeToString(JsonObject.serializer(), payload)
}

private fun buildDirectedMessage(
    type: String,
    roomId: String,
    from: SocketDevice,
    to: SocketDevice
): String {
    val payload = buildJsonObject {
        put("type", type)
        put("roomId", roomId)
        put("from", buildDevice(from))
        put("to", buildDevice(to))
        put("ts", System.currentTimeMillis())
    }
    return SignalingJson.json.encodeToString(JsonObject.serializer(), payload)
}

private fun buildDevice(device: SocketDevice): JsonObject {
    return buildJsonObject {
        put("id", device.id)
        put("name", device.name)
        put("type", device.type.toString())
        put("connectType", device.connectType.toString())
    }
}

private fun parseJson(text: String): JsonObject {
    return SignalingJson.json.parseToJsonElement(text).jsonObject
}

private fun randomRoomId(): String {
    val bytes = ByteArray(32)
    SecureRandom().nextBytes(bytes)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

private fun testDevice(id: String): SocketDevice {
    return SocketDevice(
        id = id,
        name = "device-$id",
        pathSeparator = "/",
        host = "127.0.0.1",
        port = 0,
        type = DeviceType.JVM,
        connectType = ConnectType.New
    )
}
