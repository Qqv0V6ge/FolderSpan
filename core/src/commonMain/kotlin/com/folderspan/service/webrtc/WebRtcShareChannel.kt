package com.folderspan.service.webrtc

import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.share.Share
import com.folderspan.getSocketDevice
import com.folderspan.service.data.DeviceConnectAuthorizationMode
import com.folderspan.service.data.DeviceConnectRequest
import com.folderspan.service.data.DeviceSessionBootstrapAuthorization
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import com.folderspan.service.session.*
import com.folderspan.service.webrtc.models.WebRtcDataChannel
import com.folderspan.utils.ProtoBufCodec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** One ordered channel per offer. The normal device session keeps its own role and lifetime. */
internal class WebRtcShareChannel(
    channel: WebRtcDataChannel,
    parent: CoroutineScope,
    val localId: String?,
) {
    companion object {
        const val LABEL = "folderspan-share-v1"
    }

    private val lifetime = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(parent.coroutineContext + lifetime)
    private val wire = WebRtcDeviceSessionByteChannel(channel, scope, expectedLabel = LABEL)
    val decision = CompletableDeferred<Boolean>(lifetime)
    val result = CompletableDeferred<Share>(lifetime)

    init {
        scope.launch { channel.onClose.first(); close() }
    }

    fun close() {
        wire.close()
        lifetime.cancel()
    }

    suspend fun serve(
        remoteId: String,
        authorize: suspend () -> DeviceSessionBootstrapAuthorization,
        connected: () -> Unit,
    ): Boolean {
        val accepted = withTimeout(CONNECT_TIMEOUT * 1000L) { DeviceSessionIo.readExact(wire, 1).single() }
        if (accepted == 0.toByte()) return false
        require(accepted == 1.toByte())
        val server = checkNotNull(createWebRtcDeviceSessionServerLauncher(localId))
        val grant = authorize()
        val payload = ProtoBufCodec.encode(grant)
        require(payload.size in 1..4096)
        DeviceSessionIo.writeFully(wire, byteArrayOf((payload.size shr 8).toByte(), payload.size.toByte()) + payload)
        server.run(wire, remoteId, grant.connectionAttemptId, scope, { null }) { connected() }
        return true
    }

    suspend fun receive(device: SocketDevice) {
        val accepted = withTimeoutOrNull(CONNECT_TIMEOUT * 1000L) { decision.await() } == true
        DeviceSessionIo.writeFully(wire, byteArrayOf(if (accepted) 1 else 0))
        if (!accepted) return
        val runtime = withTimeout(30_000L) {
            val size = DeviceSessionIo.readExact(wire, 2)
            val length = ((size[0].toInt() and 255) shl 8) or (size[1].toInt() and 255)
            require(length in 1..4096)
            val grant = ProtoBufCodec.decode<DeviceSessionBootstrapAuthorization>(DeviceSessionIo.readExact(wire, length))
            DeviceSessionClientRuntimeLauncher.start(wire, scope, DeviceSessionClientAuthenticationContext(device.id) { peer ->
                val self = getSocketDevice()
                peer.rpcValue<DeviceConnectRequest, DeviceSessionConnectResponse>(
                    DEVICE_SESSION_RPC_CONNECT,
                    DeviceConnectRequest(
                        device = localId?.let { self.withCopy(id = it) } ?: self,
                        authorizationMode = DeviceConnectAuthorizationMode.STANDARD,
                        bootstrapAuthorization = grant,
                    ),
                )
            })
        }
        check(runtime.connectResponse.connection.connectType == DeviceConnectType.APPROVED)
        result.complete(device.toShare(ReadOnlyShareSessionAdapter(
            runtime.clients, runtime.clients, active = { runtime.sessionJob.isActive },
            disconnectSession = { close(); true },
        )))
        runtime.sessionJob.join()
    }
}
