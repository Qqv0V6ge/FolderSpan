package com.folderspan.service.webrtc.models

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.service.webrtc.transfer.WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

internal class BoundedDataChannelReceiveQueue(
    capacity: Int = NetworkSecurityDefaults.networkWork.maxQueueFrames,
    private val maxFrameBytes: Int = WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES,
) {
    private val queue = Channel<ByteArray>(capacity)
    val messages: Flow<ByteArray> = queue.receiveAsFlow()

    init {
        require(capacity > 0)
        require(maxFrameBytes > 0)
    }

    fun offer(bytes: ByteArray): Boolean {
        if (bytes.size > maxFrameBytes) return false
        return queue.trySend(bytes).isSuccess
    }

    fun close() {
        queue.close()
    }
}
