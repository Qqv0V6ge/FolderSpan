package app.filemanager.service.file

import app.filemanager.service.webrtc.transfer.WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES

internal const val WEB_RTC_RPC_COPY_FRAME_HEADROOM_BYTES = 64 * 1024
internal const val WEB_RTC_RPC_COPY_PIPELINE_DEPTH = 1

internal fun resolveWebRtcRpcCopyChunkSize(): Int {
    return (WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES - WEB_RTC_RPC_COPY_FRAME_HEADROOM_BYTES)
        .coerceAtLeast(64 * 1024)
}

internal fun resolveWebRtcRpcCopyPipelineConfig(): DeviceTransportPipelineConfig {
    // Device RPC still runs on the ordered control channel, and requests are handled serially
    // on the receiver side. Keeping depth=1 avoids queueing oversized control traffic.
    return DeviceTransportPipelineConfig(
        chunkSize = resolveWebRtcRpcCopyChunkSize(),
        pipelineDepth = WEB_RTC_RPC_COPY_PIPELINE_DEPTH,
    )
}
