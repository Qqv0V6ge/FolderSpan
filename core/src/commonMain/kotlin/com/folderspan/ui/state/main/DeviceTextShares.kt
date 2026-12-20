@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.folderspan.ui.state.main

import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.getSocketDevice
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.client.*
import com.folderspan.service.message.*
import com.folderspan.service.session.DeviceIdentityTrust
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.executeAsOneOrNullAwait
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.time.Clock

internal const val TEXT_SHARE_OFFER = "/api/share/text/offer"
internal const val TEXT_SHARE_READ = "/api/share/text/read"
private const val APPROVAL_MILLIS = 60_000L

@Serializable
internal data class TextShareOffer(
    @ProtoNumber(1) val senderId: String,
    @ProtoNumber(2) val recipientId: String,
    @ProtoNumber(3) val ticket: String,
    @ProtoNumber(4) val size: Int,
)

@Serializable
internal data class SharedText(
    @ProtoNumber(1) val metadata: DeviceMessageMetadata,
    @ProtoNumber(2) val bytes: ByteArray,
)

class TextShareRequest internal constructor(val id: String, val name: String, val size: Int) {
    internal val decision = CompletableDeferred<Boolean>()
    fun respond(accept: Boolean) { decision.complete(accept) }
}

class DeviceTextShares internal constructor(
    private val devices: DeviceState,
    private val localId: () -> String = { getSocketDevice().id },
    private val isOpen: (String) -> Boolean,
) {
    private val requests = MutableStateFlow<List<TextShareRequest>>(emptyList())
    val pending = requests.asStateFlow()
    private val lock = Mutex()
    private val outgoing = mutableMapOf<TextShareOffer, SharedText>()

    suspend fun send(device: SocketDevice, body: String) {
        require(device.transportType == DeviceTransportType.Session && PlatformType != DeviceType.JS)
        check(SettingsUtils.isWelcomeAgreementAccepted() && !devices.isPermanentlyRejected(device.id))
        val peer = DeviceIdentityTrust.shared.resolve(device)
        devices.deviceMessageService.sendOnce(peer.id, body) { message ->
            val offer = TextShareOffer(localId(), peer.id, newDeviceMessageId(), message.bodyBytes.size)
            lock.withLock { outgoing[offer] = SharedText(message.metadata, message.bodyBytes) }
            val reply = runCatching {
                ProtoBufCodec.decode<DeviceMessageReceipt>(peer.exchange(TEXT_SHARE_OFFER, offer, 1024))
            }
            val claimed = withContext(NonCancellable) { lock.withLock { outgoing.remove(offer) == null } }
            reply.getOrElse { error ->
                if (claimed) {
                    throw DeviceMessageTransferException(DeviceMessageTransferError.TransportFailure, true, error)
                }
                throw error
            }.also { check(claimed) }
        }
    }

    internal suspend fun take(offer: TextShareOffer): SharedText? = lock.withLock { outgoing.remove(offer) }

    internal suspend fun receive(offer: TextShareOffer, remoteHost: String?, allowUnknown: () -> Boolean): DeviceMessageReceipt? {
        if (offer.size !in 1..DEVICE_MESSAGE_MAX_BODY_BYTES || offer.ticket.length != 32 ||
            offer.senderId.isBlank() || offer.senderId == offer.recipientId ||
            offer.recipientId != localId() || remoteHost.isNullOrBlank()
        ) return null
        // Only call back to the locally discovered peer, never to a URL supplied in a request.
        val peer = devices.snapshotSocketDevices(DeviceTransportType.Session).firstOrNull {
            it.id == offer.senderId && it.host == remoteHost
        } ?: return null
        if (!canReceive(peer.id, allowUnknown())) return null
        val request = TextShareRequest(peer.id, peer.name, offer.size)
        lock.withLock {
            if (requests.value.size >= 8 || requests.value.any { it.id == peer.id }) return null
            requests.value += request
        }
        val accepted = try {
            withTimeoutOrNull(APPROVAL_MILLIS) { request.decision.await() } == true
        } finally {
            withContext(NonCancellable) { lock.withLock { requests.value -= request } }
        }
        if (!accepted) return null
        val sender = DeviceIdentityTrust.shared.resolve(peer)
        if (!canReceive(peer.id, allowUnknown())) return null
        val bytes = sender.exchange(TEXT_SHARE_READ, offer, offer.size + 1024)
        val payload = ProtoBufCodec.decode<SharedText>(bytes)
        require(payload.bytes.size == offer.size)
        val now = Clock.System.now().toEpochMilliseconds()
        val message = validateDeviceMessageBody(payload.metadata, payload.bytes, now)
        val stored = devices.deviceMessageStore.persistIncoming(peer.id, message, now, isOpen(peer.id)).message
        devices.refreshDeviceMessageConversations()
        return DeviceMessageReceipt(stored.messageId, stored.receivedAtMillis ?: now)
    }

    private suspend fun canReceive(id: String, allowUnknown: Boolean): Boolean {
        if (!SettingsUtils.isWelcomeAgreementAccepted() || devices.isPermanentlyRejected(id)) return false
        val policy = devices.database.deviceReceiveShareQueries.selectById(id).executeAsOneOrNullAwait()
        return canReceiveAttachments(policy?.connectionType, allowUnknown)
    }
}

private suspend fun SocketDevice.exchange(path: String, offer: TextShareOffer, limit: Int): ByteArray {
    val fingerprint = normalizedTlsFingerprint()
    require(fingerprint.length == 64 && transportType == DeviceTransportType.Session && PlatformType != DeviceType.JS)
    val client = createPinnedNoProxyHttpClient(fingerprint) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000
            requestTimeoutMillis = if (path == TEXT_SHARE_OFFER) APPROVAL_MILLIS + 20_000 else 15_000
            socketTimeoutMillis = requestTimeoutMillis
        }
    }
    try {
        return client.preparePost(deviceShareApprovalBaseUrl() + path) {
            contentType(ContentType.Application.ProtoBuf)
            applyFileShareAccessKey()
            setBody(ProtoBufCodec.encode(offer))
        }.execute { response ->
            check(response.status.isSuccess())
            val length = requireNotNull(response.contentLength())
            require(length in 1L..limit.toLong())
            ByteArray(length.toInt()).also { response.bodyAsChannel().readFully(it) }
        }
    } finally {
        client.close()
    }
}
