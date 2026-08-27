package com.folderspan.service.session

import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

internal class DeviceSessionTransport(
    private val channel: DeviceSessionByteChannel,
    private val sendPlan: DeviceSessionWindowPlan,
    private val isClient: Boolean,
    onPing: (suspend (ByteArray) -> Unit)? = null,
) {
    private val outgoing = Channel<DeviceSessionFrame>(capacity = Channel.UNLIMITED)
    private val incoming = Channel<DeviceSessionFrame>(capacity = Channel.UNLIMITED)
    val sendCredit = DeviceSessionCredit(sendPlan)
    val connection = DeviceSessionConnection(
        outgoing = outgoing,
        incoming = incoming,
        sendCredit = sendCredit,
        isClient = isClient,
        onPing = onPing,
    )

    fun start(scope: CoroutineScope): Job {
        val role = if (isClient) "client" else "server"
        LogKit.i("设备会话传输启动: role=$role window=${sendPlan.sessionWindowBytes}")
        return scope.launch {
            val writer = launch {
                try {
                    for (frame in outgoing) {
                        DeviceSessionIo.writeFrame(channel, frame)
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
