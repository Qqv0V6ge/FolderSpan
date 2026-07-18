package com.folderspan.service.webrtc.controller.rpc

import com.folderspan.exception.DeviceCopyUnsupportedException
import com.folderspan.service.webrtc.models.DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DeviceCopyRpcUnsupportedTest {
    @Test
    fun unavailableCopyRpcIsMappedToExplicitUnsupportedError() {
        val result = mapDeviceCopyRpcUnsupportedResult(
            Result.failure(IllegalStateException(DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE))
        )

        assertTrue(result.exceptionOrNull() is DeviceCopyUnsupportedException)
    }

    @Test
    fun ordinaryRpcFailureIsPreserved() {
        val expected = IllegalStateException("设备已断开连接")
        val result = mapDeviceCopyRpcUnsupportedResult(Result.failure(expected))

        assertFalse(result.isSuccess)
        assertSame(expected, result.exceptionOrNull())
    }
}
