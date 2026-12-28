package com.folderspan.ui.state.main

import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.share.Share
import com.folderspan.data.main.share.ShareSession
import com.folderspan.service.message.*
import com.folderspan.service.message.DeviceAttachmentStatus.*
import com.folderspan.service.message.DeviceMessageDirection.Incoming
import com.folderspan.service.message.DeviceMessageDirection.Outgoing
import com.folderspan.service.session.DeviceAttachmentEvents
import com.folderspan.service.session.DeviceSessionRpcException
import com.folderspan.service.session.DEVICE_SESSION_RPC_FORBIDDEN
import com.folderspan.ui.state.file.ExternalFileResourceLeaseRegistry
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.file.conversationDownloadsDirectory
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.utils.FileAccessPermission.Allowed
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import com.folderspan.utils.executeAsOneOrNullAwait
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import strings.AppStrings
import kotlin.time.Clock

internal fun canReceiveAttachments(type: DeviceConnectType?, allowUnknown: Boolean): Boolean =
    type != DeviceConnectType.PERMANENTLY_BANNED && (type != null || allowUnknown)

internal fun DeviceAttachment.withReceipt(receipt: DeviceAttachment): DeviceAttachment? {
    if (batchId != receipt.batchId || itemId != receipt.itemId || name != receipt.name || size != receipt.size ||
        status in setOf(Saved, Rejected, Failed, Cancelled) || receipt.sequence <= sequence ||
        receipt.bytesTransferred !in bytesTransferred..size || (receipt.status == Saved && receipt.bytesTransferred != size)
    ) return null
    return copy(status = receipt.status, sequence = receipt.sequence, bytesTransferred = receipt.bytesTransferred)
}

class ConversationTransfers internal constructor(
    private val devices: LocalDeviceState,
    private val isOpen: (String) -> Boolean,
) : KoinComponent {
    private val files by inject<FileState>()
    private val settings by inject<SettingsState>()
    private val store get() = devices.deviceMessageStore
    private val registry = devices.deviceMessageEndpointRegistry
    private val scope = devices.mainScope
    private data class Batch(val peer: String, val id: String)
    private class Offer(val endpoint: DeviceMessageEndpointIdentity, val share: Share, val remaining: MutableSet<String>)
    private class Source(val endpoint: DeviceMessageEndpointIdentity, items: List<DeviceAttachment>, val leases: Set<String>) {
        val remaining = items.associateBy { it.itemId }.toMutableMap()
        fun release() = leases.forEach(ExternalFileResourceLeaseRegistry::releaseProducer)
    }
    private val offers = mutableMapOf<Batch, Offer>()
    private val sources = mutableMapOf<Batch, Source>()
    private val saves = mutableSetOf<Pair<Batch, String>>()
    private val reservations = mutableSetOf<FileSimpleInfo>()
    private val destinationLock = Mutex()
    private val _available = MutableStateFlow<Set<DeviceMessageEndpointIdentity>>(emptySet())
    val available = _available.asStateFlow()

    init {
        registry.attachmentEvents = object : DeviceAttachmentEvents {
            override suspend fun onOffer(
                identity: DeviceMessageEndpointIdentity,
                items: List<DeviceAttachment>,
                session: ShareSession,
            ) = withContext(Dispatchers.Main) { receive(identity, items, session) }

            override suspend fun onReport(identity: DeviceMessageEndpointIdentity, item: DeviceAttachment) =
                withContext(Dispatchers.Main) { applyReceipt(identity, item) }

            override suspend fun onQuery(identity: DeviceMessageEndpointIdentity, batchId: String, itemId: String) =
                store.findAttachment(identity.peerDeviceId, Incoming, batchId, itemId)?.attachment
        }
        scope.launch {
            try {
                registry.attachmentSessions.collect { sessions ->
                    val added = sessions.keys - _available.value
                    _available.value = sessions.keys.toSet()
                    sources.keys.toList().forEach { key ->
                        if (sources[key]?.endpoint !in sessions) sources.remove(key)?.release()
                    }
                    offers.keys.toList().forEach { key ->
                        if (offers[key]?.endpoint !in sessions) offers.remove(key)?.share?.let { devices.shares.remove(it) }
                    }
                    added.forEach { endpoint -> launch { reconcile(endpoint) } }
                }
            } finally {
                sources.values.forEach { it.release() }
                sources.clear()
                offers.clear()
            }
        }
    }

    private suspend fun reconcile(endpoint: DeviceMessageEndpointIdentity) {
        val session = registry.attachmentSession(endpoint) ?: return
        val peer = endpoint.peerDeviceId
        // 已确认的条目会移出待核对列表，逐页处理时只跳过仍未确认的条目。
        var offset = 0L
        while (session.isActive) {
            val page = store.reconcileAttachments(peer, offset = offset)
            for (entry in page) {
                if (!session.isActive) return
                val item = checkNotNull(entry.attachment)
                if (!sources.containsKey(Batch(peer, item.batchId))) {
                    val receipt = runCatching { session.query(item.batchId, item.itemId) }.getOrNull()
                    currentCoroutineContext().ensureActive()
                    if (receipt != null && applyReceipt(endpoint, receipt)) continue
                }
                offset++
            }
            if (page.size < 50) return
        }
    }

    suspend fun send(
        endpoint: DeviceMessageEndpointIdentity,
        selected: List<FileSimpleInfo>,
        leaseIds: Set<String> = emptySet(),
        forwarded: DeviceAttachment? = null,
    ) = withContext(Dispatchers.Main) {
        val session = checkNotNull(registry.attachmentSession(endpoint))
        val peer = endpoint.peerDeviceId
        val key = Batch(peer, newDeviceMessageId())
        require(selected.size in 1..256 && (forwarded == null || selected.size == 1))
        val items = selected.map { file ->
            require(file.protocol == FileProtocol.Local && !file.isDirectory && !file.isSymbolicLink)
            if (forwarded != null) require(file.path == forwarded.localPath && file.size == forwarded.size)
            DeviceAttachment(
                key.id, newDeviceMessageId(), file.name, file.size,
                modifiedAtMillis = forwarded?.modifiedAtMillis ?: file.updatedDate,
                sha256 = forwarded?.sha256,
            ).withLocalFile(file.path)
        }
        check(registry.isLiveAndAuthorized(endpoint))
        store.insertAttachments(peer, Outgoing, items, Clock.System.now().toEpochMilliseconds(), isRead = true)
        try {
            sources[key] = Source(endpoint, items, leaseIds)
            session.offer(items)
        } catch (failure: Throwable) {
            sources.remove(key)
            withContext(NonCancellable) {
                for (item in items) {
                    session.revoke(key.id, item.itemId)
                    val status = if (failure is DeviceSessionRpcException && failure.status == DEVICE_SESSION_RPC_FORBIDDEN) {
                        Rejected
                    } else Unconfirmed
                    store.updateAttachment(peer, Outgoing, item.copy(status = status, sequence = 1))
                }
            }
            throw failure
        } finally {
            withContext(NonCancellable) { devices.refreshDeviceMessageConversations() }
        }
    }

    suspend fun localFile(item: DeviceAttachment): FileSimpleInfo {
        val path = requireNotNull(item.localPath)
        item.withLocalFile(path)
        return FileUtils.getFile(Allowed, path).getOrThrow()
    }

    private suspend fun applyReceipt(identity: DeviceMessageEndpointIdentity, item: DeviceAttachment): Boolean {
        val key = Batch(identity.peerDeviceId, item.batchId)
        val source = sources[key]
        if (source != null && source.endpoint != identity) return false
        val current = store.findAttachment(key.peer, Outgoing, key.id, item.itemId)?.attachment
        val updated = (current ?: source?.remaining?.get(item.itemId))?.withReceipt(item) ?: return false
        if (current != null && !store.updateAttachment(key.peer, Outgoing, updated)) return false
        val terminal = item.status in setOf(Saved, Rejected, Failed, Cancelled)
        if (source != null) {
            if (terminal) source.remaining.remove(item.itemId) else source.remaining[item.itemId] = updated
            if (source.remaining.isEmpty()) sources.remove(key)?.release()
        }
        if (current != null) devices.refreshDeviceMessageConversations()
        return terminal
    }

    private suspend fun receive(identity: DeviceMessageEndpointIdentity, items: List<DeviceAttachment>, session: ShareSession) {
        val peer = identity.peerDeviceId
        val type = devices.database.deviceReceiveShareQueries.selectById(peer).executeAsOneOrNullAwait()?.connectionType
        check(canReceiveAttachments(type, settings.easyFileShareAllowDeviceShare.value))
        val key = Batch(peer, items.first().batchId)
        val socket = devices.socketDevices.firstOrNull { it.id == peer }
        val share = Share("attachment-$peer-${key.id}", socket?.name ?: peer, "/", session, type = socket?.type ?: DeviceType.JVM)
        val offer = Offer(identity, share, items.mapTo(mutableSetOf()) { it.itemId })
        check(key !in offers)
        store.insertAttachments(peer, Incoming, items, Clock.System.now().toEpochMilliseconds(), isRead = isOpen(peer))
        check(registry.attachmentSession(identity) != null)
        offers[key] = offer
        devices.refreshDeviceMessageConversations()
        if (type == DeviceConnectType.AUTO_CONNECT) {
            for (item in items) save(peer, item)
        }
    }

    // Only non-terminal items remain in a live batch. Use the same session test as the conversation cards.
    internal fun activeBatches(peer: String): Set<String> = buildSet {
        val endpoints = available.value
        offers.forEach { (batch, offer) ->
            if (batch.peer == peer && offer.endpoint in endpoints && offer.share.session?.isActive == true) {
                add("$Incoming:" + batch.id)
            }
        }
        sources.forEach { (batch, source) ->
            if (batch.peer == peer && source.endpoint in endpoints) add("$Outgoing:" + batch.id)
        }
    }

    fun displayStatus(
        peer: String,
        item: DeviceAttachment,
        outgoing: Boolean,
        endpoints: Set<DeviceMessageEndpointIdentity>,
    ): DeviceAttachmentStatus {
        if (item.status !in setOf(Waiting, Viewed, Saving, Paused)) return item.status
        val key = Batch(peer, item.batchId)
        val endpoint = if (outgoing) {
            sources[key]?.takeIf { item.itemId in it.remaining }?.endpoint
        } else {
            offers[key]?.takeIf { item.itemId in it.remaining && it.share.session?.isActive == true }?.endpoint
        }
        // 重连只可补查回执，旧连接的读取授权不会随设备上线恢复。
        return if (endpoint != null && endpoint in endpoints) item.status else Unconfirmed
    }

    suspend fun view(peer: String, item: DeviceAttachment) {
        val offer = checkNotNull(offers[Batch(peer, item.batchId)])
        val source = offeredFile(offer, item)
        check(update(peer, offer, item.copy(status = Viewed, sequence = item.sequence + 1)))
        devices.openShareDesk(offer.share, listOf(source))
    }

    suspend fun reject(peer: String, item: DeviceAttachment) {
        val offer = checkNotNull(offers[Batch(peer, item.batchId)])
        check(update(peer, offer, item.copy(status = Rejected, sequence = item.sequence + 1)))
    }

    private suspend fun offeredFile(offer: Offer, item: DeviceAttachment): FileSimpleInfo {
        check(offer.share.session?.isActive == true && item.itemId in offer.remaining)
        return offer.share.getRootList().getOrThrow().single {
            it.path == "/${item.itemId}" && it.name == item.name && it.size == item.size && !it.isDirectory
        }
    }

    private suspend fun update(peer: String, offer: Offer, item: DeviceAttachment): Boolean {
        val changed = store.updateAttachment(peer, Incoming, item)
        if (changed) devices.refreshDeviceMessageConversations()
        if (item.status in setOf(Saved, Rejected, Failed, Cancelled)) {
            offer.remaining.remove(item.itemId)
            if (offer.remaining.isEmpty()) {
                offers.remove(Batch(peer, item.batchId))
                devices.shares.remove(offer.share)
            }
        }
        // 对端可以在重连后查询已持久化的结果，丢失回执不能改变本地任务的终态。
        if (changed || item.status in setOf(Saved, Failed, Cancelled)) {
            try {
                registry.attachmentSession(offer.endpoint)?.report(item)
            } catch (error: CancellationException) {
                currentCoroutineContext().ensureActive()
            } catch (_: Exception) {
                // 保留已核实的本地结果。
            }
        }
        return changed
    }

    private val appDownloads by lazy { conversationDownloadsDirectory() }

    fun isAppDownload(item: DeviceAttachment): Boolean =
        appDownloads?.let { folder -> item.localPath?.substringBeforeLast('/') == folder } == true

    fun save(peer: String, item: DeviceAttachment) {
        val key = Batch(peer, item.batchId)
        val offer = offers[key] ?: return
        val transfer = key to item.itemId
        if (!saves.add(transfer)) return
        scope.launch {
            var receipt = item
            var reserved: FileSimpleInfo? = null
            try {
                val current = store.findAttachment(peer, Incoming, key.id, item.itemId)?.attachment
                if (current != item || item.status !in setOf(Waiting, Viewed)) return@launch
                val source = offeredFile(offer, item)
                val folderPath = devices.resolveDeviceShareSavePath(peer, null) {
                    appDownloads ?: PathUtils.getHomePath()
                }
                val operation = destinationLock.withLock {
                    val folder = FileUtils.getFile(Allowed, folderPath).getOrThrow()
                    val children = PathUtils.getFileAndFolder(Allowed, folderPath).getOrThrow()
                    val planned = planConversationSave(source, folder, children + reservations, PathUtils.getPathSeparator())
                    checkConversationDestination(folderPath, planned.dest.path)
                    reservations.add(planned.dest)
                    reserved = planned.dest
                    planned
                }
                if (offer.share !in devices.shares) devices.shares.add(offer.share)
                coroutineScope {
                    var taskKey: Long? = null
                    var progress: Job? = null
                    val started = CompletableDeferred<Unit>()
                    try {
                        files.pasteTaskExecutor.enqueuePasteOperations(
                            fileOperations = listOf(operation),
                            taskType = TaskType.Copy,
                            fallbackMessage = AppStrings.ui_copy_failed,
                            execute = files::executeCopyTask,
                            awaitCompletion = true,
                            prepareTask = { task, _, _ -> taskKey = task.key },
                            onTasksSubmitted = {
                                val id = checkNotNull(taskKey)
                                receipt = receipt.copy(status = Saving, taskKey = id, sequence = receipt.sequence + 1)
                                update(peer, offer, receipt)
                                progress = launch {
                                    while (isActive) {
                                        delay(500)
                                        // 尚未开始就取消的队列项不会执行复制回调。
                                        if (!started.isCompleted && files.taskState.isTaskCancelled(id)) {
                                            this@coroutineScope.cancel()
                                            break
                                        }
                                        val task = files.taskState.getTask(id) ?: break
                                        val bytes = task.values[TASK_RUNTIME_METRIC_COMPLETED_VALUE_KEY]
                                            ?.toLongOrNull()?.coerceIn(receipt.bytesTransferred, item.size) ?: receipt.bytesTransferred
                                        val status = if (task.status == StatusEnum.PAUSE) Paused else Saving
                                        if (receipt.status == status && receipt.bytesTransferred == bytes) continue
                                        receipt = receipt.copy(status = status, bytesTransferred = bytes, sequence = receipt.sequence + 1)
                                        update(peer, offer, receipt)
                                    }
                                }
                            },
                            beforeOperation = { _, _, dest ->
                                started.complete(Unit)
                                checkConversationDestination(folderPath, dest.path)
                            },
                        )
                    } finally {
                        progress?.cancelAndJoin()
                    }
                }
                val saved = receipt.withLocalFile(operation.dest.path)
                receipt = saved.copy(status = Saved, bytesTransferred = item.size, sequence = receipt.sequence + 1)
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                val cancelled = receipt.taskKey?.let(files.taskState::isTaskCanceledByUser) == true
                receipt = receipt.copy(
                    status = if (cancelled || failure is CancellationException) Cancelled else Failed,
                    sequence = receipt.sequence + 1,
                )
            } finally {
                reserved?.let { reservations.remove(it) }
                saves.remove(transfer)
            }
            update(peer, offer, receipt)
        }
    }
}
