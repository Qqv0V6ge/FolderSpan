package com.folderspan.service.http.server.raw

import com.folderspan.service.http.client.createPinnedNoProxyHttpClient
import com.folderspan.service.http.server.defaultDeviceShareApprovalPort
import com.folderspan.service.http.tls.DeviceTlsIdentity
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceShareApprovalListenerJvmTest {
    @Test
    fun approvalHttpUsesDedicatedTlsPortWhileSessionPortRejectsHttp() = runBlocking {
        val sessionPort = allocateSessionPortPair()
        val approvalPort = defaultDeviceShareApprovalPort(sessionPort)
        val server = RawTlsHttpServer()
        val client = createPinnedNoProxyHttpClient(DeviceTlsIdentity.loadOrCreate().fingerprintSha256) {
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 2_000
                connectTimeoutMillis = 2_000
                socketTimeoutMillis = 2_000
            }
        }
        try {
            server.start(sessionPort)

            val approvalResponse = client.post("https://127.0.0.1:$approvalPort/not-heartbeat")
            assertEquals(HttpStatusCode.NotFound, approvalResponse.status)
            approvalResponse.body<ByteArray>()
            val sessionHttpResult = runCatching {
                client.post("https://127.0.0.1:$sessionPort/not-heartbeat")
            }
            assertTrue(sessionHttpResult.isFailure)
        } finally {
            client.close()
            server.stop()
        }
    }

    private fun allocateSessionPortPair(): Int {
        repeat(32) {
            val sessionPort = ServerSocket(0).use { socket -> socket.localPort }
            val approvalPort = defaultDeviceShareApprovalPort(sessionPort)
            val approvalAvailable = runCatching {
                ServerSocket(approvalPort).use { Unit }
            }.isSuccess
            if (approvalAvailable) return sessionPort
        }
        error("Unable to allocate device Session and approval test ports")
    }
}
