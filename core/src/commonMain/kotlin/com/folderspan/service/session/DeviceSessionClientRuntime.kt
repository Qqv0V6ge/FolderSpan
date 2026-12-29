package com.folderspan.service.session

import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.message.DeviceMessageClient
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageLiveEndpoint
import com.folderspan.service.message.DeviceMessageLiveEndpointRegistry
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.service.message.IncomingDeviceMessageCoordinator
import com.folderspan.service.message.newDeviceMessageId
import com.folderspan.service.operation.HttpTransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock

internal data class DeviceSessionClientAuthenticationContext(
    val peerDeviceId: String,
    val authenticate: suspend (DeviceSessionPeer) -> DeviceSessionConnectResponse,
)

internal data class DeviceSessionClientMessagingContext(
    val endpointRegistry: DeviceMessageLiveEndpointRegistry,
    val incomingCoordinator: IncomingDeviceMessageCoordinator,
    val route: DeviceTransportType = DeviceTransportType.Session,
)

internal class DeviceSessionClientRuntime internal constructor(
    val peer: DeviceSessionPeer,
    val sessionJob: Job,
    val connectResponse: DeviceSessionConnectResponse,
    val clients: DeviceSessionClients,
    val transferStatus: HttpTransferStatus,
    private val messageEndpoint: DeviceSessionClientMessageEndpoint?,
    private val transferFeedback: DeviceSessionTransferFeedback? = null,
) {
    val messageClient: DeviceMessageClient?
        get() = messageEndpoint?.client

    suspend fun close() {
        transferFeedback?.close()
        messageEndpoint?.close()
        peer.close()
    }
}

internal object DeviceSessionClientRuntimeLauncher {
    suspend fun start(
        channel: DeviceSessionByteChannel,
        scope: CoroutineScope,
        authentication: DeviceSessionClientAuthenticationContext,
        messaging: DeviceSessionClientMessagingContext? = null,
        sessionPlan: DeviceSessionWindowPlan = DeviceSessionWindowPlan.fromMemory(),
        allowScopedDirectory: Boolean = true,
    ): DeviceSessionClientRuntime {
        val transport = DeviceSessionTransport(
            channel = channel,
            sendPlan = sessionPlan,
            receivePlan = sessionPlan,
            isClient = true,
        )
        val peer = DeviceSessionPeer(transport, sessionPlan)
        var messageEndpoint: DeviceSessionClientMessageEndpoint? = null
        var transferFeedback: DeviceSessionTransferFeedback? = null
        peer.setCloseHandler { transferFeedback?.close(); messageEndpoint?.close() }
        val sessionJob = peer.start(scope)
        try {
            val response = authentication.authenticate(peer)
            val transferStatus = sessionPlan.toTransferStatus(
                remoteMaxFileStreams = response.maxFileStreams,
                remoteRecommendedChunkBytes = response.recommendedChunkBytes,
                sampledAtMillis = Clock.System.now().toEpochMilliseconds(),
            )
            if (response.supportsTransferFeedback && peer.connection.supportsFeedbackTiming && response.connection.token.isNotBlank()) {
                transferFeedback = DeviceSessionTransferFeedback(scope, transferStatus, peer.transferActivity(), peer::rpc)
            }
            val authenticated = authentication.peerDeviceId.isNotBlank() &&
                response.connection.connectType == DeviceConnectType.APPROVED && response.connection.token.isNotBlank()
            val clients = createDeviceSessionClients(
                peer = peer,
                transferStatus = transferStatus,
                archiveCapabilities = response.archiveCapabilities.normalized(),
                transferStatusProvider = transferFeedback?.let { it::current },
                scopedDirectoryAllowed = authenticated && allowScopedDirectory && !response.supportsScopedShareRead,
                scopedShareAllowed = authenticated && response.supportsScopedShareRead,
            )
            if (
                response.connection.connectType == DeviceConnectType.APPROVED &&
                messaging != null
            ) {
                messageEndpoint = DeviceSessionClientMessageEndpoint.install(
                    peer = peer,
                    peerDeviceId = authentication.peerDeviceId,
                    endpointRegistry = messaging.endpointRegistry,
                    incomingCoordinator = messaging.incomingCoordinator,
                    route = messaging.route,
                )
            }
            peer.setRequestHandler { request ->
                transferFeedback?.handle(request)
                    ?: clients.handleIncomingRequest(request)
                    ?: peer.attachments?.takeIf { request.method in attachmentMethods }?.handle(request, allowSubscribe = false)
                    ?: messageEndpoint?.handleIncomingRequest(request)
                    ?: DeviceSessionControlResponse(
                        requestId = request.requestId,
                        status = DEVICE_SESSION_RPC_NOT_FOUND,
                        errorMessage = request.method,
                    )
            }
            val endpoint = messageEndpoint
            if (endpoint != null && messaging?.endpointRegistry?.attachmentEvents != null &&
                response.supportsAttachments && response.connection.token.isNotBlank()) {
                val attachments = DeviceAttachmentSession(
                    endpoint.identity, messaging.endpointRegistry, peer.connection, scope, sessionPlan, peer::rpc,
                ) { endpoint.active }
                peer.attachments = attachments
                if (withTimeoutOrNull(5_000) {
                        try {
                            attachments.subscribe()
                            true
                        } catch (_: DeviceSessionRpcException) {
                            false
                        }
                    } != true
                ) peer.attachments = null
            }
            transferFeedback?.let { feedback ->
                if (withTimeoutOrNull(5_000) { feedback.subscribe() } != true) feedback.close()
            }
            return DeviceSessionClientRuntime(
                peer = peer,
                sessionJob = sessionJob,
                connectResponse = response,
                clients = clients,
                transferStatus = transferStatus,
                messageEndpoint = messageEndpoint,
                transferFeedback = transferFeedback,
            )
        } catch (error: Throwable) {
            transferFeedback?.close()
            messageEndpoint?.close()
            runCatching { peer.close() }
            throw error
        }
    }
}

internal class DeviceSessionClientMessageEndpoint private constructor(
    val identity: DeviceMessageEndpointIdentity,
    val client: DeviceMessageClient,
    private val handler: DeviceSessionMessageHandler,
    private val endpointRegistry: DeviceMessageLiveEndpointRegistry,
    private val incomingCoordinator: IncomingDeviceMessageCoordinator,
) {
    private val closeMutex = Mutex()
    @Volatile
    var active = true
        private set

    suspend fun close() {
        closeMutex.withLock {
            if (!active) return
            active = false
            incomingCoordinator.discardEndpoint(identity)
            endpointRegistry.unregister(identity)
        }
    }

    suspend fun handleIncomingRequest(
        request: DeviceSessionControlRequest,
    ): DeviceSessionControlResponse = handler.handle(request)

    companion object {
        suspend fun install(
            peer: DeviceSessionPeer,
            peerDeviceId: String,
            endpointRegistry: DeviceMessageLiveEndpointRegistry,
            incomingCoordinator: IncomingDeviceMessageCoordinator,
            route: DeviceTransportType,
        ): DeviceSessionClientMessageEndpoint {
            val identity = DeviceMessageEndpointIdentity(
                peerDeviceId = peerDeviceId,
                transport = DeviceMessageTransport.Session,
                connectionId = newDeviceMessageId(),
                route = route,
            )
            val handler = DeviceSessionMessageHandler(
                endpointIdentity = identity,
                coordinator = incomingCoordinator,
            )
            peer.setStreamOpenHandler(handler)
            val client = SessionDeviceMessageClient(peer, identity)
            val endpoint = DeviceSessionClientMessageEndpoint(
                identity = identity,
                client = client,
                handler = handler,
                endpointRegistry = endpointRegistry,
                incomingCoordinator = incomingCoordinator,
            )
            endpointRegistry.register(
                DeviceMessageLiveEndpoint(
                    identity = identity,
                    client = client,
                    isAuthorized = { endpoint.active },
                ),
            )
            return endpoint
        }
    }
}
