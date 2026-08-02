package com.folderspan.ui.state.main

import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.SocketDevice
import com.folderspan.test.createInMemorySettings
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.serializer.SocketDeviceSerializer
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SocketDevicePresenceTest {
    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun probeAliveUsesProvidedClientWhenPinnedTlsIsNotRequired() {
        runBlocking {
            SettingsUtils.init(createInMemorySettings(SettingsUtils.KEY_CRYPTO_KEY to "test-presence-key"))
            var captured = null as HttpRequestData?
            val remoteDevice = SocketDevice(
                id = "presence-remote",
                name = "Remote",
                pathSeparator = "/",
                host = "203.0.113.10",
                port = 12040,
                httpsPort = 12040,
                type = DeviceType.JVM,
            )
            val engine = MockEngine { request ->
                captured = request
                respond(
                    content = ByteReadChannel(ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), remoteDevice)),
                    status = HttpStatusCode.OK,
                    headers = Headers.build {
                        append(HttpHeaders.ContentType, "application/protobuf")
                    },
                )
            }
            val client = HttpClient(engine)

            client.use { client ->
                val alive = remoteDevice.probeAlive(client)
                assertNotNull(captured, "probeAlive should use the provided HttpClient")
                assertTrue(alive)
            }
        }
    }
}
