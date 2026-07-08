package app.filemanager.pro.domain.usecase

import app.filemanager.data.main.webrtc.WebRtcRoomInput
import app.filemanager.pro.domain.model.WebRtcConfig
import app.filemanager.ui.state.main.WebRtcRoomState
import app.filemanager.utils.LogKit
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

class WebRtcConfigLocalMirror : KoinComponent {
    suspend fun syncConfigs(configs: List<WebRtcConfig>) {
        runCatching {
            val roomState = optionalWebRtcRoomState() ?: return
            roomState.loadPersisted()
            configs
                .sortedWith(
                    compareByDescending<WebRtcConfig> { it.pinned }
                        .thenBy { it.sortOrder }
                        .thenBy { it.name },
                )
                .forEach { config ->
                    roomState.upsertConfig(config)
                }
        }.onFailure { error ->
            LogKit.w("同步 WebRTC 配置到本地房间失败: ${error.message}")
        }
    }

    suspend fun upsertConfig(config: WebRtcConfig) {
        runCatching {
            val roomState = optionalWebRtcRoomState() ?: return
            roomState.loadPersisted()
            roomState.upsertConfig(config)
        }.onFailure { error ->
            LogKit.w("更新本地 WebRTC 房间失败: ${error.message}")
        }
    }

    suspend fun deleteConfig(config: WebRtcConfig) {
        runCatching {
            val roomState = optionalWebRtcRoomState() ?: return
            roomState.loadPersisted()
            val localRoom = roomState.findMatchingRoom(config) ?: return
            roomState.deleteRoom(localRoom.id)
        }.onFailure { error ->
            LogKit.w("删除本地 WebRTC 房间失败: ${error.message}")
        }
    }

    private suspend fun WebRtcRoomState.upsertConfig(config: WebRtcConfig) {
        val input = config.toRoomInput()
        if (!input.canSave()) return

        val localRoom = findMatchingRoom(config)
        val localId = if (localRoom == null) {
            addRoom(input)
        } else {
            if (localRoom.toInput().normalized() != input.normalized()) {
                updateRoom(localRoom.id, input)
            }
            localRoom.id
        } ?: return

        val currentPinned = findRoomById(localId)?.pinned
        if (currentPinned != null && currentPinned != config.pinned) {
            setPinned(listOf(localId), config.pinned)
        }
    }

    private fun WebRtcRoomState.findMatchingRoom(config: WebRtcConfig) =
        rooms.firstOrNull { room ->
            room.wssUrl == config.wssUrl && room.roomId == config.roomId
        }

    private fun WebRtcConfig.toRoomInput(): WebRtcRoomInput =
        WebRtcRoomInput(
            name = name,
            wssUrl = wssUrl,
            roomId = roomId,
            stunUrl = stunUrl.orEmpty(),
            turnUrl = turnUrl.orEmpty(),
            turnUsername = turnUsername.orEmpty(),
            turnPassword = turnPassword.orEmpty(),
            source = source,
        ).normalized()

    private fun optionalWebRtcRoomState(): WebRtcRoomState? =
        runCatching { get<WebRtcRoomState>() }.getOrNull()
}
