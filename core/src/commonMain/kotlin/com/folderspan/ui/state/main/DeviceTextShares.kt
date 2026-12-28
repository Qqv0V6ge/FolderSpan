@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.folderspan.ui.state.main

import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.getSocketDevice
import com.folderspan.notification.NotificationFactoryConfig
import com.folderspan.notification.RequestNotificationDispatcher
import com.folderspan.notification.RequestNotificationFactory
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.client.*
import com.folderspan.service.message.*
import com.folderspan.service.session.DeviceIdentityTrust
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.SettingsUtils
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.notification.upsertDeviceReceiveShare
import com.folderspan.utils.awaitDatabaseReady
import com.folderspan.utils.executeAsOneOrNullAwait
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.time.Clock
import strings.AppStrings

internal const val TEXT_SHARE_OFFER = "/api/share/text/offer"
internal const val TEXT_SHARE_READ = "/api/share/text/read"
private const val APPROVAL_MILLIS = CONNECT_TIMEOUT * 1000L

@Serializable
internal data class TextShareOffer(
    @ProtoNumber(1) val senderId: String,
    @ProtoNumber(2) val recipientId: String,
    @ProtoNumber(3) val ticket: String,
    @ProtoNumber(4) val size: Int,
    @ProtoNumber(5) val preview: String = "",
)

@Serializable
internal data class SharedText(
    @ProtoNumber(1) val metadata: DeviceMessageMetadata,
    @ProtoNumber(2) val bytes: ByteArray,
)

private const val PREVIEW_LIMIT = 80

internal fun textSharePreview(body: String): String = buildString {
    for (character in body) {
        if (character.isWhitespace() || character.isISOControl()) {
            if (isEmpty() || last() == ' ') continue
            append(' ')
        } else {
            append(character)
        }
        if (length > PREVIEW_LIMIT) {
            setLength(if (this[PREVIEW_LIMIT - 1].isHighSurrogate()) PREVIEW_LIMIT - 1 else PREVIEW_LIMIT)
            append('…')
            break
        }
    }
}.trimEnd()

enum class TextShareStatus { Waiting, Ready, Saving, Received, Rejected, Expired, Failed }

enum class TextShareAction { Copy, View, Reject, AutoSave, AlwaysReject }

class TextShareCompletion(
    val requestId: String,
    val deviceId: String,
    val deviceName: String,
    val action: TextShareAction,
    val textToCopy: String? = null,
)

class TextShareRequest internal constructor(val id: String, val name: String) {
    // Notification identifiers must never contain the one-time read ticket.
    val requestId = "text-share:${newDeviceMessageId()}"
    internal val opened = CompletableDeferred<Boolean>()
    internal val decision = MutableStateFlow<TextShareAction?>(null)
    internal val content = MutableStateFlow<String?>(null)
    val body = content.asStateFlow()
    internal val phase = MutableStateFlow(TextShareStatus.Waiting)
    val status = phase.asStateFlow()

    fun open() { opened.complete(true) }

    fun respond(action: TextShareAction) {
        if (phase.value != TextShareStatus.Waiting && phase.value != TextShareStatus.Ready) return
        if (!decision.compareAndSet(null, action)) return
        opened.complete(action != TextShareAction.Reject && action != TextShareAction.AlwaysReject)
    }
}

class DeviceTextShares internal constructor(
    private val devices: LocalDeviceState,
    private val localId: () -> String = { getSocketDevice().id },
    private val isOpen: (String) -> Boolean,
) {
    private val requests = MutableStateFlow<List<TextShareRequest>>(emptyList())
    val incoming = requests.asStateFlow()
    // The initiating notification row is disposed as soon as the request is removed.
    private val finished = Channel<TextShareCompletion>(Channel.UNLIMITED)
    val completions = finished.receiveAsFlow()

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
                ProtoBufCodec.decode<DeviceMessageReceipt>(peer.exchange(TEXT_SHARE_OFFER, offer.copy(preview = textSharePreview(message.body)), 1024))
            }
            val claimed = withContext(NonCancellable) { lock.withLock { outgoing.remove(offer) == null } }
            reply.getOrElse { error ->
                if (error is DeviceMessageTransferException && error.error == DeviceMessageTransferError.Unauthorized) throw error
                if (claimed) {
                    throw DeviceMessageTransferException(DeviceMessageTransferError.TransportFailure, true, error)
                }
                throw error
            }.also { check(claimed) }
        }
    }

    internal suspend fun take(offer: TextShareOffer): SharedText? = lock.withLock { outgoing.remove(offer.copy(preview = "")) }

    internal suspend fun receive(offer: TextShareOffer, remoteHost: String?, allowUnknown: () -> Boolean): DeviceMessageReceipt? {
        if (offer.size !in 1..DEVICE_MESSAGE_MAX_BODY_BYTES || offer.preview.length > PREVIEW_LIMIT + 1 ||
            offer.ticket.length != 32 ||
            offer.senderId.isBlank() || offer.senderId == offer.recipientId ||
            offer.recipientId != localId() || remoteHost.isNullOrBlank()
        ) return null
        // Only call back to the locally discovered peer, never to a URL supplied in a request.
        val peer = devices.snapshotSocketDevices(DeviceTransportType.Session).firstOrNull {
            it.id == offer.senderId && it.host == remoteHost
        } ?: return null
        val policy = receivePolicy(peer.id, allowUnknown()) ?: return null
        val name = peer.name.takeUnless { it.isBlank() || it == peer.id } ?: AppStrings.ui_unknown_device
        val notices = devices.notificationState
        val autoSave = policy == DeviceConnectType.AUTO_CONNECT
        val request = TextShareRequest(peer.id, name)
        lock.withLock {
            if (requests.value.size >= 8 || requests.value.any { it.id == peer.id }) return null
            requests.update { it + request }
        }
        var outcome = TextShareStatus.Failed
        var saved = false
        var textToCopy: String? = null
        try {
            val preview = textSharePreview(offer.preview).ifBlank { AppStrings.transfer_text_open_preview }
            if (autoSave) {
                request.open()
            } else {
                val notification = RequestNotificationFactory.buildCustomNotification(
                    kind = RequestNotificationFactory.KIND_TEXT_SHARE,
                    title = AppStrings.transfer_text_request,
                    message = AppStrings.transfer_text_preview.format(device = name, preview = preview),
                    category = AppStrings.ui_share,
                    requestId = request.requestId,
                    config = NotificationFactoryConfig(showInBanner = true),
                )
                RequestNotificationDispatcher.post(notices, notification)
            }
            val message = withTimeoutOrNull(APPROVAL_MILLIS) {
                if (!request.opened.await()) return@withTimeoutOrNull null
                if (receivePolicy(peer.id, allowUnknown()) == null) return@withTimeoutOrNull null
                val sender = DeviceIdentityTrust.shared.resolve(peer)
                if (receivePolicy(peer.id, allowUnknown()) == null) return@withTimeoutOrNull null
                val bytes = sender.exchange(TEXT_SHARE_READ, offer.copy(preview = ""), offer.size + 1024)
                val payload = ProtoBufCodec.decode<SharedText>(bytes)
                require(payload.bytes.size == offer.size)
                val text = validateDeviceMessageBody(payload.metadata, payload.bytes, Clock.System.now().toEpochMilliseconds())
                require(offer.preview.isEmpty() || textSharePreview(text.body) == offer.preview)
                if (!autoSave && request.decision.value == null) {
                    request.content.value = text.body
                    request.phase.value = TextShareStatus.Ready
                }
                if (!autoSave) request.decision.filterNotNull().first()
                text
            }
            val action = if (autoSave) TextShareAction.AutoSave else request.decision.value
            if (action == TextShareAction.Reject || action == TextShareAction.AlwaysReject) {
                if (action == TextShareAction.AlwaysReject) rememberPolicy(peer, DeviceConnectType.PERMANENTLY_BANNED)
                outcome = TextShareStatus.Rejected
                return null
            }
            if (message == null || action == null) {
                outcome = TextShareStatus.Expired
                return null
            }
            request.phase.value = TextShareStatus.Saving
            val latest = receivePolicy(peer.id, allowUnknown()) ?: return null
            if (autoSave && latest != DeviceConnectType.AUTO_CONNECT) return null
            if (!autoSave) {
                rememberPolicy(peer, if (action == TextShareAction.AutoSave) DeviceConnectType.AUTO_CONNECT else DeviceConnectType.WAITING)
            }
            val now = Clock.System.now().toEpochMilliseconds()
            val result = devices.deviceMessageStore.persistIncoming(peer.id, message, now, isOpen(peer.id))
            saved = !result.duplicate
            if (action == TextShareAction.Copy) textToCopy = result.message.body
            outcome = TextShareStatus.Received
            devices.refreshDeviceMessageConversations()
            return DeviceMessageReceipt(result.message.messageId, result.message.receivedAtMillis ?: now)
        } finally {
            request.content.value = null
            request.phase.value = outcome
            requests.update { it - request }
            if (!autoSave) {
                RequestNotificationDispatcher.remove(notices, request.requestId)
                val choice = request.decision.value
                if (choice != null && (outcome == TextShareStatus.Received || outcome == TextShareStatus.Rejected)) {
                    finished.trySend(TextShareCompletion(request.requestId, peer.id, name, choice, textToCopy))
                }
            } else if (saved) {
                RequestNotificationDispatcher.post(notices, RequestNotificationFactory.buildCustomNotification(
                    kind = "device_text_received",
                    title = AppStrings.transfer_text_received,
                    message = AppStrings.transfer_text_preview.format(
                        device = name, preview = offer.preview.ifBlank { AppStrings.transfer_text_saved },
                    ),
                    category = AppStrings.ui_share,
                    type = NotificationType.Success,
                    config = NotificationFactoryConfig(showInBanner = true),
                ))
            }
        }
    }

    private suspend fun receivePolicy(id: String, allowUnknown: Boolean): DeviceConnectType? {
        if (!SettingsUtils.isWelcomeAgreementAccepted() || devices.isPermanentlyRejected(id)) return null
        val type = devices.database.deviceReceiveShareQueries.selectById(id).executeAsOneOrNullAwait()?.connectionType
        if (!canReceiveAttachments(type, allowUnknown)) return null
        return type ?: DeviceConnectType.WAITING
    }

    private suspend fun rememberPolicy(peer: SocketDevice, type: DeviceConnectType) {
        val db = devices.database
        // Share management joins the device record, which may not exist yet for a newly discovered peer.
        if (db.deviceQueries.queryById(peer.id).executeAsOneOrNullAwait() == null) {
            db.deviceQueries.insert(peer.id, peer.name, peer.host, peer.httpsPort.toLong(), peer.type).awaitDatabaseReady()
        }
        val current = db.deviceReceiveShareQueries.selectById(peer.id).executeAsOneOrNullAwait()
        if (current != null && (type == DeviceConnectType.WAITING || current.connectionType == type)) return
        upsertDeviceReceiveShare(db, peer.id, type, current?.path ?: devices.resolveDeviceShareSavePath(peer.id, null))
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
            if (path == TEXT_SHARE_OFFER && response.status == HttpStatusCode.Forbidden) {
                throw DeviceMessageTransferException(DeviceMessageTransferError.Unauthorized)
            }
            check(response.status.isSuccess())
            val length = requireNotNull(response.contentLength())
            require(length in 1L..limit.toLong())
            ByteArray(length.toInt()).also { response.bodyAsChannel().readFully(it) }
        }
    } finally {
        client.close()
    }
}
