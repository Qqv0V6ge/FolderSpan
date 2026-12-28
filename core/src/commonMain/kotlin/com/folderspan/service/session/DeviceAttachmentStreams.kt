package com.folderspan.service.session

import com.folderspan.service.http.archive.FolderSpanArchiveTransferResult
import com.folderspan.service.message.DeviceAttachment
import com.folderspan.service.message.withLocalFile
import com.folderspan.utils.FileAccessPermission.Allowed
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.PrivateFileStorage
import com.folderspan.utils.isPathInsideRootLexically
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

/** This connection owns its grants. Remote input selects an item, never a local path. */
internal class DeviceAttachmentStreams(
    private val connection: DeviceSessionFrameConnection,
    private val scope: CoroutineScope,
    private val plan: DeviceSessionWindowPlan,
    private val authorized: () -> Boolean,
) {
    private val grants = MutableStateFlow<Map<AttachmentKey, DeviceAttachment>>(emptyMap())
    private val readers = MutableStateFlow<Map<Int, Channel<ByteArray>>>(emptyMap())
    private val writers = MutableStateFlow<Map<Int, Pair<AttachmentKey, Job>>>(emptyMap())
    private val slots = Semaphore(plan.maxFileStreams)
    val hostTransfersAvailable get() = connection.supportsHostTransfers

    suspend fun grant(items: List<DeviceAttachment>) {
        val snapshot = items.associateBy { it.descriptor().key }
        require(snapshot.size == items.size)
        snapshot.values.forEach { item ->
            val path = requireNotNull(item.localPath)
            val file = FileUtils.getFile(Allowed, path).getOrThrow()
            require(!file.isDirectory && !file.isSymbolicLink && !PathUtils.isSymbolicLink(Allowed, path))
            require(file.size == item.size && file.updatedDate == item.modifiedAtMillis)
            require(hostTransfersAvailable || !item.sha256.isNullOrEmpty())
        }
        grants.update { existing ->
            check(authorized() && snapshot.keys.none { it in existing })
            existing + snapshot
        }
    }

    fun revoke(key: AttachmentKey) {
        grants.update { it - key }
        writers.value.values.filter { it.first == key }.forEach { it.second.cancel() }
    }

    fun close() {
        grants.value = emptyMap()
        writers.value.values.forEach { it.second.cancel() }
        readers.value.values.forEach { it.cancel() }
    }

    fun serve(streamId: Int, open: DeviceSessionStreamOpen): Boolean {
        if (!authorized() || open.kind != ATTACHMENT_READ || open.path.isNotEmpty()) return false
        val key = runCatching { ProtoBufCodec.decode<AttachmentKey>(open.payload) }.getOrNull() ?: return false
        val item = grants.value[key] ?: return false
        if (open.startOffset !in 0..item.size || open.endOffset !in open.startOffset..item.size ||
            open.fileSize != item.size || streamId in writers.value || !slots.tryAcquire()) return false

        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val path = requireNotNull(item.localPath)
                try {
                    require(!PathUtils.isSymbolicLink(Allowed, path))
                    item.withLocalFile(path)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    revoke(key)
                    throw error
                }
                check(authorized() && grants.value[key] === item)
                if (hostTransfersAvailable && !isPathInsideRootLexically(PrivateFileStorage.getAppPath(), path, PrivateFileStorage.getPathSeparator())) {
                    connection.hostTransfer(DeviceSessionHostTransfer(
                        streamId, DeviceSessionHostTransferKind.SendFile, path, item.size, open.startOffset, open.endOffset,
                    ))
                } else {
                    FileUtils.readFileRangeChunks(Allowed, path, open.startOffset, open.endOffset, 256L * 1024).collect {
                        check(authorized() && grants.value[key] === item)
                        connection.sendData(streamId, it.getOrThrow().second)
                    }
                }
                check(authorized() && grants.value[key] === item)
                connection.sendTrailer(streamId)
            } catch (_: Exception) {
                withContext(NonCancellable) { runCatching { connection.sendRst(streamId) } }
            }
        }
        writers.update { it + (streamId to (key to job)) }
        job.invokeOnCompletion {
            writers.update { it - streamId }
            slots.release()
        }
        return job.start()
    }

    suspend fun consume(frame: DeviceSessionFrame): Boolean {
        if (frame.streamId == DEVICE_SESSION_CONTROL_STREAM_ID) return false
        if (frame.type == DeviceSessionFrameType.Rst) {
            writers.value[frame.streamId]?.let { it.second.cancel(); return true }
        }
        val sink = readers.value[frame.streamId] ?: return false
        when (frame.type) {
            DeviceSessionFrameType.Data -> {
                if (!authorized()) sink.cancel() else runCatching { sink.send(frame.payload) }
            }
            DeviceSessionFrameType.Trailer -> sink.close()
            DeviceSessionFrameType.Rst -> sink.close(DeviceSessionIoException("Attachment stream reset"))
            else -> return false
        }
        return true
    }

    suspend fun read(
        item: DeviceAttachment,
        start: Long,
        end: Long,
        transfer: DeviceSessionHostTransfer? = null,
        onProgress: suspend (Map<String, Long>) -> Unit = {},
        isPaused: suspend () -> Boolean = { false },
        onChunk: suspend (ByteArray) -> Unit,
    ): FolderSpanArchiveTransferResult? {
        check(authorized())
        require(start in 0..item.size && end in start..item.size)
        val open = DeviceSessionStreamOpen(
            kind = ATTACHMENT_READ, fileSize = item.size, startOffset = start, endOffset = end,
            payload = ProtoBufCodec.encode(item.descriptor().key),
        )
        val sink = Channel<ByteArray>(plan.streamFrameQueueCapacity())
        var allocated: Int? = null
        var result: FolderSpanArchiveTransferResult? = null
        try {
            val id = connection.openStream(DeviceSessionProtocol.encodeStreamOpen(open)) { streamId ->
                allocated = streamId
                readers.update { it + (streamId to sink) }
                check(authorized())
                if (transfer != null) {
                    result = connection.hostTransfer(transfer.copy(streamId = streamId), onProgress, isPaused = isPaused)
                }
            }
            var received = 0L
            for (chunk in sink) {
                check(authorized() && transfer == null && chunk.size <= end - start - received)
                onChunk(chunk)
                received += chunk.size
                connection.sendWindowUpdate(id, chunk.size)
            }
            check(authorized() && (if (transfer == null) received else result?.committedFileBytes) == end - start)
            return result
        } catch (error: Throwable) {
            allocated?.let { id -> withContext(NonCancellable) { runCatching { connection.sendRst(id) } } }
            throw error
        } finally {
            allocated?.let { id -> readers.update { it - id } }
            sink.cancel()
        }
    }
}
