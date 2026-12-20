@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.folderspan.service.session

import com.folderspan.data.main.share.ShareSession
import com.folderspan.service.message.DeviceAttachment
import com.folderspan.service.message.DeviceAttachmentStatus
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageLiveEndpointRegistry
import com.folderspan.service.message.validateDeviceMessageId
import com.folderspan.service.network.isUnsafeNetworkPathSegment
import com.folderspan.utils.ProtoBufCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

internal const val ATTACHMENT_SUBSCRIBE = "SubscribeAttachments"
internal const val ATTACHMENT_OFFER = "OfferAttachments"
internal const val ATTACHMENT_REPORT = "AttachmentStatus"
internal const val ATTACHMENT_QUERY = "QueryAttachmentStatus"
internal const val ATTACHMENT_READ = "AttachmentRead"
internal val attachmentMethods = setOf(ATTACHMENT_SUBSCRIBE, ATTACHMENT_OFFER, ATTACHMENT_REPORT, ATTACHMENT_QUERY)

internal interface DeviceAttachmentEvents {
    suspend fun onOffer(identity: DeviceMessageEndpointIdentity, items: List<DeviceAttachment>, session: ShareSession)
    /** 只有已核对且接受的终态回执才能释放读取授权。 */
    suspend fun onReport(identity: DeviceMessageEndpointIdentity, item: DeviceAttachment): Boolean
    suspend fun onQuery(identity: DeviceMessageEndpointIdentity, batchId: String, itemId: String): DeviceAttachment?
}

@Serializable
internal data class AttachmentKey(@ProtoNumber(1) val batchId: String, @ProtoNumber(2) val itemId: String) {
    init {
        validateDeviceMessageId(batchId)
        validateDeviceMessageId(itemId)
    }
}

// Only display metadata goes over the wire. Paths, task keys and fingerprints remain local.
@Serializable
internal data class AttachmentDescriptor(
    @ProtoNumber(1) val key: AttachmentKey,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val size: Long,
) {
    init {
        require(size >= 0 && name.length <= 255 && !isUnsafeNetworkPathSegment(name))
        require(name.none { it == ':' || it.isISOControl() } && !name.endsWith('.') && !name.endsWith(' '))
    }

    fun item() = DeviceAttachment(key.batchId, key.itemId, name, size)
}

internal fun DeviceAttachment.descriptor() = AttachmentDescriptor(AttachmentKey(batchId, itemId), name, size)

@Serializable
internal data class AttachmentOffer(@ProtoNumber(1) val entries: List<AttachmentDescriptor>) {
    init {
        require(entries.size in 1..256)
        require(entries.all { it.key.batchId == entries.first().key.batchId })
        require(entries.distinctBy { it.key }.size == entries.size)
    }
}

@Serializable
private data class AttachmentReport(
    @ProtoNumber(1) val entry: AttachmentDescriptor,
    @ProtoNumber(2) val status: String,
    @ProtoNumber(3) val bytes: Long,
    @ProtoNumber(4) val sequence: Long,
) {
    constructor(item: DeviceAttachment) : this(
        item.descriptor(), item.status.name, item.bytesTransferred, item.sequence,
    )

    init {
        require(bytes in 0..entry.size && sequence >= 0)
    }

    fun item() = entry.item().copy(
        status = DeviceAttachmentStatus.valueOf(status),
        bytesTransferred = bytes,
        sequence = sequence,
    )
}

internal class DeviceAttachmentSession(
    private val identity: DeviceMessageEndpointIdentity,
    private val registry: DeviceMessageLiveEndpointRegistry,
    connection: DeviceSessionFrameConnection,
    scope: CoroutineScope,
    plan: DeviceSessionWindowPlan,
    private val rpc: suspend (String, ByteArray) -> DeviceSessionControlResponse,
    private val authorized: () -> Boolean,
) {
    internal val streams = DeviceAttachmentStreams(connection, scope, plan) { isActive }
    val isActive: Boolean get() = registry.attachmentSession(identity) === this && authorized()

    suspend fun subscribe() {
        call(ATTACHMENT_SUBSCRIBE, byteArrayOf())
        registry.enableAttachments(identity, this)
    }

    suspend fun offer(items: List<DeviceAttachment>) {
        check(isActive)
        val offer = AttachmentOffer(items.map { it.descriptor() })
        streams.grant(items)
        try {
            call(ATTACHMENT_OFFER, ProtoBufCodec.encode(offer))
        } catch (error: Throwable) {
            items.forEach { revoke(it.batchId, it.itemId) }
            throw error
        }
    }

    fun revoke(batchId: String, itemId: String) = streams.revoke(AttachmentKey(batchId, itemId))

    suspend fun report(item: DeviceAttachment) {
        call(ATTACHMENT_REPORT, ProtoBufCodec.encode(AttachmentReport(item)))
    }

    suspend fun query(batchId: String, itemId: String): DeviceAttachment? {
        val key = AttachmentKey(batchId, itemId)
        val result = call(ATTACHMENT_QUERY, ProtoBufCodec.encode(key))
        if (result.isEmpty()) return null
        val report = ProtoBufCodec.decode<AttachmentReport>(result)
        require(report.entry.key == key)
        return report.item()
    }

    private suspend fun call(method: String, payload: ByteArray): ByteArray {
        check(authorized() && (isActive || method == ATTACHMENT_SUBSCRIBE))
        val response = withTimeout(DEVICE_SESSION_MESSAGE_RPC_TIMEOUT_MILLIS) { rpc(method, payload) }
        if (!response.isSuccess) throw DeviceSessionRpcException(response.status, method)
        return response.payload
    }

    suspend fun handle(request: DeviceSessionControlRequest, allowSubscribe: Boolean): DeviceSessionControlResponse {
        fun reply(status: Int, body: ByteArray = byteArrayOf()) = DeviceSessionControlResponse(request.requestId, status, body)
        val events = registry.attachmentEvents ?: return reply(DEVICE_SESSION_RPC_FORBIDDEN)
        if (!authorized() || !registry.isLiveAndAuthorized(identity)) return reply(DEVICE_SESSION_RPC_FORBIDDEN)
        if (request.payload.size > 512 * 1024) return reply(DEVICE_SESSION_RPC_BAD_REQUEST)
        return try {
            if (request.method == ATTACHMENT_SUBSCRIBE && allowSubscribe && request.payload.isEmpty()) {
                registry.enableAttachments(identity, this)
                return reply(DEVICE_SESSION_RPC_OK)
            }
            if (!isActive) return reply(DEVICE_SESSION_RPC_FORBIDDEN)
            when (request.method) {
                ATTACHMENT_OFFER -> {
                    val offer = ProtoBufCodec.decode<AttachmentOffer>(request.payload)
                    val items = offer.entries.map { it.item() }
                    events.onOffer(identity, items, attachmentShareSession(this, items))
                }
                ATTACHMENT_REPORT -> {
                    val item = ProtoBufCodec.decode<AttachmentReport>(request.payload).item()
                    if (events.onReport(identity, item)) revoke(item.batchId, item.itemId)
                }
                ATTACHMENT_QUERY -> {
                    val key = ProtoBufCodec.decode<AttachmentKey>(request.payload)
                    val item = events.onQuery(identity, key.batchId, key.itemId)
                    if (item != null) return reply(DEVICE_SESSION_RPC_OK, ProtoBufCodec.encode(AttachmentReport(item)))
                }
                else -> return reply(DEVICE_SESSION_RPC_NOT_FOUND)
            }
            reply(DEVICE_SESSION_RPC_OK)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            reply(DEVICE_SESSION_RPC_FORBIDDEN)
        }
    }
}
