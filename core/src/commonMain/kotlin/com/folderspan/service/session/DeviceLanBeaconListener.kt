package com.folderspan.service.session

import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

internal class DeviceLanBeaconListener(
    private val scope: CoroutineScope,
    private val onPacket: suspend (host: String, payload: ByteArray) -> Unit,
) {
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        LogKit.i("LAN beacon 监听启动: port=$DEVICE_LAN_BEACON_PORT")
        job = scope.launch {
            while (isActive) {
                try {
                    DeviceLanBeaconUdp.listen { host, payload ->
                        onPacket(host, payload)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    LogKit.d("lan beacon listen failed: ${error.message}")
                }
                if (isActive) delay(1.seconds)
            }
        }
    }

    fun stop() {
        LogKit.i("LAN beacon 监听停止")
        job?.cancel()
        job = null
    }
}
