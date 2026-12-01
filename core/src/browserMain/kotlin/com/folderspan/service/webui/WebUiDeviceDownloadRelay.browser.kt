package com.folderspan.service.webui

import com.folderspan.service.http.client.normalizedTlsFingerprint
import com.folderspan.service.http.tls.normalizeTlsFingerprintSha256
import com.folderspan.service.session.BrowserDeviceChannel
import com.folderspan.service.session.DeviceSessionByteChannel
import com.folderspan.service.session.DeviceSessionClientManager
import com.folderspan.service.session.HostDeviceFileClient
import com.folderspan.service.webrtc.WebRtcDownloadRelayCarrier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

private const val RELAY_ENDPOINT = "$WEB_UI_PLATFORM_PATH/devices/download-relay"
private const val RELAY_CHUNK_BYTES = 16 * 1024

@Serializable
private data class DownloadRelayRequest(val fingerprint: String)

@Serializable
private data class DownloadRelayResource(val relayHandle: String)

internal class WebUiDeviceDownloadRelay private constructor(
    val handle: String,
    private val job: Job,
    private val device: DeviceSessionClientManager,
) {
    val isActive: Boolean get() = job.isActive && device.isActive

    suspend fun close() = job.cancelAndJoin()

    companion object {
        suspend fun open(
            client: WebUiDownloadClient,
            scope: CoroutineScope,
            carrier: WebRtcDownloadRelayCarrier,
        ): WebUiDeviceDownloadRelay {
            val connection = client.connection
            val channel = carrier.channel
            val trust = carrier.target.normalizedTlsFingerprint()
            var cleanupOwnedByPump = false
            try {
                client.requireCurrent()
                check(client.canSubmitSource && client.supportsDeviceRelay) { "Runtime device relay unavailable" }
                check(carrier.target.id.isNotBlank() && trust.length == 64 &&
                    trust.all { it in '0'..'9' || it in 'A'..'F' }) {
                    "Download relay requires a trusted device"
                }
                val request = WebUiPlatformClient.json.encodeToString(
                    DownloadRelayRequest.serializer(), DownloadRelayRequest(trust),
                ).encodeToByteArray()
                val opened = connection.request("POST", RELAY_ENDPOINT, request, "application/json")
                check(opened.status == 200) { "Runtime device relay unavailable" }
                val handle = WebUiPlatformClient.json.decodeFromString<DownloadRelayResource>(opened.body.decodeToString()).relayHandle
                check(validHandle(handle)) { "Invalid Runtime relay handle" }
                val route = "$RELAY_ENDPOINT?handle=" + encodeWebUiQuery(handle)
                val lifetime = SupervisorJob(scope.coroutineContext[Job])
                val relayScope = CoroutineScope(scope.coroutineContext + lifetime)
                val manager = DeviceSessionClientManager(registerInDeviceState = false, enableMessaging = false)
                    .onCancelConnect { lifetime.cancel() }
                val pumps = relayScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        runPumps(client, connection, channel, route)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // The target loses its Runtime binding and needs a fresh connection.
                    } finally {
                        runCatching { channel.close() }
                        withContext(NonCancellable) {
                            if (!connection.closed.isCompleted) {
                                withTimeoutOrNull(2_000) { runCatching { connection.request("DELETE", route, null, null) } }
                            }
                            withTimeoutOrNull(3_000) { manager.stop() }
                        }
                        lifetime.cancel()
                    }
                }
                cleanupOwnedByPump = true
                try {
                    val bound = withTimeout(30_000) {
                        client.requireCurrent()
                        val reply = connection.request("GET", "$route&operation=bind", null, null)
                        client.requireCurrent()
                        check(reply.status == 200) { "Runtime device relay did not bind" }
                        WebUiPlatformClient.json.decodeFromString<WebUiDeviceConnected>(reply.body.decodeToString())
                    }
                    check(validHandle(bound.handle) && normalizeTlsFingerprintSha256(bound.fingerprint) == trust) {
                        "Runtime relay device identity changed"
                    }
                    val approved = withTimeout(30_000) {
                        manager.connectThroughPinnedDownloadRelay(carrier.target, BrowserDeviceChannel(bound.handle))
                    }
                    client.requireCurrent()
                    check(approved && pumps.isActive &&
                        (manager.fileRouteClient as? HostDeviceFileClient)?.downloadHostHandle == bound.handle) {
                        "Device download authorization is unavailable"
                    }
                    return WebUiDeviceDownloadRelay(bound.handle, pumps, manager)
                } catch (error: Throwable) {
                    withContext(NonCancellable) { pumps.cancelAndJoin() }
                    throw error
                }
            } finally {
                if (!cleanupOwnedByPump) runCatching { channel.close() }
            }
        }

        private fun validHandle(handle: String): Boolean = handle.length in 1..128 && handle.none(Char::isISOControl)

        private suspend fun runPumps(
            client: WebUiDownloadClient,
            connection: WebUiManagementConnection,
            channel: DeviceSessionByteChannel,
            route: String,
        ): Unit = coroutineScope {
            launch {
                connection.closed.await()
                error("Runtime device relay session closed")
            }
            launch {
                while (true) {
                    client.requireCurrent()
                    val reply = connection.request("GET", "$route&operation=read", null, null)
                    client.requireCurrent()
                    when (reply.status) {
                        200 -> {
                            check(reply.body.size in 1..RELAY_CHUNK_BYTES) { "Invalid Runtime relay record" }
                            channel.writeAndFlush(reply.body, 0, reply.body.size)
                        }
                        204 -> {
                            check(reply.body.isEmpty()) { "Invalid Runtime relay response" }
                            delay(25)
                        }
                        else -> error("Runtime device relay disconnected")
                    }
                }
            }
            launch {
                val buffer = ByteArray(RELAY_CHUNK_BYTES)
                while (true) {
                    val count = channel.read(buffer, 0, buffer.size)
                    check(count in 1..buffer.size) { "Device relay data channel disconnected" }
                    client.requireCurrent()
                    val reply = connection.request(
                        "PUT", "$route&operation=write", buffer.copyOf(count), "application/octet-stream",
                    )
                    check(reply.status == 204 && reply.body.isEmpty()) { "Runtime device relay rejected a record" }
                }
            }
        }
    }
}
