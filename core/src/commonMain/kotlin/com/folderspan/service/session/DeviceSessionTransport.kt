package com.folderspan.service.session

import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

private const val DEVICE_SESSION_WRITE_BATCH_BYTES = 1024 * 1024

internal class DeviceSessionTransport(
    private val channel: DeviceSessionByteChannel,
    private val sendPlan: DeviceSessionWindowPlan,
    private val receivePlan: DeviceSessionWindowPlan = sendPlan,
    private val isClient: Boolean,
    onPing: (suspend (ByteArray) -> Unit)? = null,
) {
    private val outgoing = Channel<DeviceSessionFrame>(capacity = sendPlan.frameQueueCapacity())
    private val incoming = Channel<DeviceSessionFrame>(capacity = receivePlan.frameQueueCapacity())
    val sendCredit = DeviceSessionCredit(sendPlan)
    val connection = DeviceSessionConnection(
        outgoing = outgoing,
        incoming = incoming,
        sendCredit = sendCredit,
        isClient = isClient,
        incomingFrameCapacity = receivePlan.frameQueueCapacity(),
        onPing = onPing,
    )

    fun start(scope: CoroutineScope): Job {
        val role = if (isClient) "client" else "server"
        LogKit.i(
            "设备会话传输启动: role=$role sendWindow=${sendPlan.sessionWindowBytes} " +
                "receiveWindow=${receivePlan.sessionWindowBytes}",
        )
        return scope.launch {
            val writer = launch {
                try {
                    var pendingFrame: DeviceSessionFrame? = null
                    while (true) {
                        val received = if (pendingFrame == null) outgoing.receiveCatching() else null
                        received?.exceptionOrNull()?.let { throw it }
                        val first = pendingFrame ?: received?.getOrNull() ?: break
                        pendingFrame = null
                        val frames = ArrayList<DeviceSessionFrame>()
                        frames += first
                        var batchBytes = DEVICE_SESSION_HEADER_SIZE + first.payload.size
                        while (batchBytes < DEVICE_SESSION_WRITE_BATCH_BYTES) {
                            val next = outgoing.tryReceive().getOrNull() ?: break
                            val nextBytes = DEVICE_SESSION_HEADER_SIZE + next.payload.size
                            if (batchBytes + nextBytes > DEVICE_SESSION_WRITE_BATCH_BYTES) {
                                pendingFrame = next
                                break
                            }
                            frames += next
                            batchBytes += nextBytes
                        }
                        DeviceSessionIo.writeFrames(channel, frames)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    LogKit.w("设备会话写出结束: role=$role message=${error.message}")
                    connection.close()
                }
            }
            val reader = launch {
                try {
                    while (true) {
                        incoming.send(DeviceSessionIo.readFrame(channel))
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    LogKit.w("设备会话读入结束: role=$role message=${error.message}")
                    incoming.close()
                    connection.close()
                }
            }
            try {
                connection.run()
            } finally {
                LogKit.i("设备会话传输停止: role=$role")
                writer.cancel()
                reader.cancel()
                incoming.close()
                outgoing.close()
                channel.close()
            }
        }
    }

    suspend fun close() {
        val role = if (isClient) "client" else "server"
        LogKit.i("设备会话传输关闭: role=$role")
        runCatching { connection.goAway() }
        connection.close()
        channel.close()
    }
}
