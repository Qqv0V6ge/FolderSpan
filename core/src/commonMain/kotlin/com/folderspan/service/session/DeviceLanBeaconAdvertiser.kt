package com.folderspan.service.session

import com.folderspan.getSocketDevice
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

internal class DeviceLanBeaconAdvertiser(
    private val scope: CoroutineScope,
) {
    private var job: Job? = null

    fun start(sessionPort: Int) {
        if (job?.isActive == true) return
        LogKit.i("LAN beacon 广播启动: port=$DEVICE_LAN_BEACON_PORT sessionPort=$sessionPort")
        job = scope.launch {
            while (isActive) {
                runCatching {
                    val device = getSocketDevice()
                    val beacon = DeviceLanBeacons.create(device, sessionPort = sessionPort) ?: return@runCatching
                    DeviceLanBeaconUdp.broadcast(DeviceLanBeacons.encode(beacon))
                    LogKit.d("LAN beacon 已发送: id=${device.id} name=${device.name} sessionPort=$sessionPort")
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    LogKit.d("lan beacon broadcast failed: ${error.message}")
                }
                delay(2.seconds)
            }
        }
    }

    fun stop() {
        LogKit.i("LAN beacon 广播停止")
        job?.cancel()
        job = null
    }
}
