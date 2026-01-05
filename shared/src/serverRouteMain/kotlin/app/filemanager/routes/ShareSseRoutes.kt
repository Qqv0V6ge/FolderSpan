package app.filemanager.routes

import androidx.compose.runtime.snapshotFlow
import app.filemanager.data.main.DeviceConnectType.*
import app.filemanager.db.FileManagerDatabase
import app.filemanager.service.data.SocketDevice
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.LogKit
import app.filemanager.utils.executeAsOneOrNullAwait
import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.sse.*
import kotlinx.html.Entities
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromHexString
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalSerializationApi::class, ExperimentalTime::class)
fun Application.configureShareSse(): KoinComponent {
    return object : KoinComponent {
        private val deviceState: DeviceState by inject<DeviceState>()
        private val database: FileManagerDatabase by inject<FileManagerDatabase>()

        init {
            routing {
                sse("/share/{device}") {
                    val deviceHex = call.parameters["device"] ?: ""
                    if (deviceHex.isEmpty()) {
                        LogKit.w("共享 SSE 连接失败：device 参数为空")
                        send(event = FileShareStatus.ERROR.toString(), data = "")
                        close()
                        return@sse
                    }

                    try {
                        val socketDevice = ProtoBuf.decodeFromHexString<SocketDevice>(deviceHex)
                        LogKit.i("收到共享 SSE 请求: id=${socketDevice.id}, name=${socketDevice.name}")

                        if (deviceState.shares.find { it.id == socketDevice.id } != null) {
                            LogKit.w("共享 SSE 重复连接，拒绝: id=${socketDevice.id}")
                            send(event = FileShareStatus.REJECTED.toString(), data = "请勿重复连接")
                            close()
                            return@sse
                        }

                        val deviceReceiveShare =
                            database.deviceReceiveShareQueries.selectById(socketDevice.id).executeAsOneOrNullAwait()
                        when (deviceReceiveShare?.connectionType ?: WAITING) {
                            AUTO_CONNECT -> {
                                LogKit.i("共享 SSE 自动通过，建立连接: id=${socketDevice.id}")
                                send(event = FileShareStatus.COMPLETED.toString(), data = "")
                                deviceState.connectShare(socketDevice)
                                close()
                                return@sse
                            }

                            PERMANENTLY_BANNED -> {
                                LogKit.w("共享 SSE 被永久拒绝: id=${socketDevice.id}")
                                send(event = FileShareStatus.ERROR.toString(), data = "拒绝访问")
                                close()
                                return@sse
                            }

                            else -> {}
                        }

                        deviceState.updateShareRequest(
                            deviceId = socketDevice.id,
                            connectionType = WAITING,
                            requestedAt = Clock.System.now().toEpochMilliseconds(),
                            deviceName = socketDevice.name
                        )
                        // 返回成功响应
                        LogKit.d("共享 SSE 等待用户确认: id=${socketDevice.id}")
                        send(event = FileShareStatus.WAITING.toString(), data = "等待对方同意")

                        snapshotFlow { deviceState.shareConnectionStates.toMap() }
                            .collect { shares ->
                                if (shares.containsKey(socketDevice.id)) {
                                    LogKit.d("共享 SSE 完成，状态: ${shares[socketDevice.id]}")
                                    send(
                                        event = (shares[socketDevice.id] ?: FileShareStatus.REJECTED).toString(),
                                        data = ""
                                    )
                                    deviceState.shareConnectionStates.remove(socketDevice.id)
                                    close()
                                }
                            }

                    } catch (e: Exception) {
                        // 捕获其他异常
                        LogKit.e("共享 SSE 异常: ${e.message}", e)
                        send(event = FileShareStatus.ERROR.toString(), data = e.message)
                        close()
                    }
                }
            }
        }
    }
}
