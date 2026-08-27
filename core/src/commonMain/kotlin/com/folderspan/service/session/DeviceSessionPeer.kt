package com.folderspan.service.session

import com.folderspan.exception.AuthorityException
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.data.toResult
import com.folderspan.utils.LogKit
import com.folderspan.utils.ProtoBufCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class DeviceSessionRpcException(
    val status: Int,
    message: String,
) : IllegalStateException(message)

internal class DeviceSessionPeer(
    private val transport: DeviceSessionTransport,
    private val receiveCredit: DeviceSessionCredit,
) {
    private val mutex = Mutex()
    private val pending = HashMap<Int, CompletableDeferred<DeviceSessionControlResponse>>()
    private val streamData = HashMap<Int, Channel<ByteArray>>()
    private val streamTrailers = HashMap<Int, CompletableDeferred<ByteArray>>()
    private val controlAssembler = DeviceSessionControlAssembler()
    private var nextRequestId = 1
    private var dispatcherJob: Job? = null

    val connection: DeviceSessionConnection
        get() = transport.connection

    fun start(scope: CoroutineScope): Job {
        LogKit.i("设备会话对端调度启动")
        val transportJob = transport.start(scope)
        dispatcherJob = scope.launch { dispatchIncoming() }
        return transportJob
    }

    suspend fun rpc(method: String, payload: ByteArray): DeviceSessionControlResponse {
        val requestId = mutex.withLock { nextRequestId++ }
        val waiter = CompletableDeferred<DeviceSessionControlResponse>()
        mutex.withLock { pending[requestId] = waiter }
        LogKit.d("设备会话 RPC 发送: id=$requestId method=$method payload=${payload.size}")
        connection.sendControl(
            DeviceSessionProtocol.encodeControlRequest(
                DeviceSessionControlRequest(requestId = requestId, method = method, payload = payload),
            )
        )
        val response = waiter.await()
        LogKit.d("设备会话 RPC 返回: id=$requestId method=$method status=${response.status} payload=${response.payload.size}")
        return response
    }

    suspend inline fun <reified Req, reified Res> rpcValue(method: String, request: Req): Res {
        val response = rpc(method, ProtoBufCodec.encode(request))
        if (!response.isSuccess) {
            throw DeviceSessionRpcException(response.status, response.errorMessage.ifBlank { method })
        }
        return ProtoBufCodec.decode(response.payload)
    }

    suspend inline fun <reified Req, reified Res> rpcResult(method: String, request: Req): Result<Res> {
        val response = rpc(method, ProtoBufCodec.encode(request))
        if (!response.isSuccess) {
            return Result.failure(rpcFailure(response))
        }
        return ProtoBufCodec.decode<SerializableResult>(response.payload).toResult()
    }

    suspend fun openWriteStream(
        path: String,
        fileSize: Long,
        startOffset: Long,
        data: Flow<ByteArray>,
    ) {
        val streamId = connection.openStream(
            DeviceSessionProtocol.encodeStreamOpen(
                DeviceSessionStreamOpen(
                    kind = DEVICE_SESSION_STREAM_WRITE,
                    path = path,
                    fileSize = fileSize,
                    startOffset = startOffset,
                    endOffset = fileSize,
                )
            )
        )
        LogKit.i("设备会话写流打开: stream=$streamId path=$path size=$fileSize offset=$startOffset")
        try {
            data.collect { chunk ->
                if (chunk.isNotEmpty()) {
                    connection.sendData(streamId, chunk)
                }
            }
            connection.sendTrailer(streamId)
            LogKit.i("设备会话写流完成: stream=$streamId path=$path")
        } catch (error: Throwable) {
            LogKit.w("设备会话写流失败: stream=$streamId path=$path message=${error.message}")
            runCatching { connection.sendRst(streamId) }
            throw error
        }
    }

    suspend fun openReadStream(
        path: String,
        startOffset: Long,
        endOffset: Long,
        onChunk: suspend (ByteArray) -> Unit,
    ) {
        val streamId = connection.openStream(
            DeviceSessionProtocol.encodeStreamOpen(
                DeviceSessionStreamOpen(
                    kind = DEVICE_SESSION_STREAM_READ,
                    path = path,
                    startOffset = startOffset,
                    endOffset = endOffset,
                    fileSize = (endOffset - startOffset).coerceAtLeast(0L),
                )
            )
        )
        val data = Channel<ByteArray>(capacity = Channel.UNLIMITED)
        val trailer = CompletableDeferred<ByteArray>()
        mutex.withLock {
            streamData[streamId] = data
            streamTrailers[streamId] = trailer
        }
        LogKit.i("设备会话读流打开: stream=$streamId path=$path start=$startOffset end=$endOffset")
        try {
            for (chunk in data) {
                onChunk(chunk)
                connection.sendWindowUpdate(streamId, chunk.size)
            }
            trailer.await()
            LogKit.i("设备会话读流完成: stream=$streamId path=$path")
        } catch (error: Throwable) {
            LogKit.w("设备会话读流失败: stream=$streamId path=$path message=${error.message}")
            runCatching { connection.sendRst(streamId) }
            throw error
        } finally {
            mutex.withLock {
                streamData.remove(streamId)
                streamTrailers.remove(streamId)
            }
        }
    }

    suspend fun ping(payload: ByteArray): ByteArray = connection.ping(payload)

    suspend fun close() {
        LogKit.i("设备会话对端关闭")
        val waiters = mutex.withLock {
            pending.values.toList().also { pending.clear() }
        }
        waiters.forEach { waiter ->
            waiter.completeExceptionally(DeviceSessionClosedException())
        }
        transport.close()
        dispatcherJob?.cancel()
    }

    private suspend fun dispatchIncoming() {
        for (frame in connection.incomingEvents) {
            when (frame.type) {
                DeviceSessionFrameType.Data -> {
                    if (frame.streamId == DEVICE_SESSION_CONTROL_STREAM_ID) {
                        val messages = try {
                            controlAssembler.push(frame.payload)
                        } catch (error: DeviceSessionIoException) {
                            LogKit.w("设备会话控制消息组装失败: ${error.message}")
                            emptyList()
                        }
                        messages.forEach { message -> handleControl(message) }
                    } else {
                        val channel = mutex.withLock { streamData[frame.streamId] }
                        if (channel != null) {
                            receiveCredit.grant(frame.streamId, frame.payload.size)
                            channel.send(frame.payload)
                        }
                    }
                }
                DeviceSessionFrameType.Trailer -> {
                    val channel = mutex.withLock { streamData.remove(frame.streamId) }
                    val trailer = mutex.withLock { streamTrailers.remove(frame.streamId) }
                    channel?.close()
                    trailer?.complete(frame.payload)
                }
                DeviceSessionFrameType.Rst, DeviceSessionFrameType.GoAway -> {
                    LogKit.w("设备会话收到关闭帧: type=${frame.type} stream=${frame.streamId}")
                    close()
                    return
                }
                else -> Unit
            }
        }
    }

    private suspend fun handleControl(payload: ByteArray) {
        when (val decoded = DeviceSessionProtocol.decodeControlMessage(payload)) {
            is DeviceSessionControlResponse -> {
                val waiter = mutex.withLock { pending.remove(decoded.requestId) }
                waiter?.complete(decoded)
            }
            else -> Unit
        }
    }

    private fun rpcFailure(response: DeviceSessionControlResponse): Throwable {
        return when (response.status) {
            DEVICE_SESSION_RPC_UNAUTHORIZED, DEVICE_SESSION_RPC_FORBIDDEN ->
                AuthorityException(response.errorMessage.ifBlank { "未授权" })
            else -> DeviceSessionRpcException(response.status, response.errorMessage)
        }
    }
}
