package app.filemanager.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.filemanager.service.webrtc.WebRtcConnectionStatus
import app.filemanager.service.webrtc.appendWebRtcConfigValue
import app.filemanager.service.webrtc.generateRoomId
import app.filemanager.service.webrtc.parseWebRtcRoomEntries
import app.filemanager.service.webrtc.toRoomChineseLabel
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.settings.SettingsState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject

/**
 * 设置 -> WebRTC（二级页面）
 */
class WebRtcSettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val deviceState = koinInject<DeviceState>()

        val wssUrl by settingsState.webrtcWssUrl.collectAsState()
        val roomId by settingsState.webrtcRoomId.collectAsState()
        val stunUrl by settingsState.webrtcStunUrl.collectAsState()
        val turnUrl by settingsState.webrtcTurnUrl.collectAsState()
        val turnUsername by settingsState.webrtcTurnUsername.collectAsState()
        val turnPassword by settingsState.webrtcTurnPassword.collectAsState()

        val connectionStatus by deviceState.webRtcConnectionStatus.collectAsState()
        val peerSessionStates by deviceState.webRtcPeerSessionStates.collectAsState()
        val lastError by deviceState.webRtcLastError.collectAsState()

        val configuredRoomEntries = remember(wssUrl, roomId) {
            parseWebRtcRoomEntries(wssUrl = wssUrl, roomId = roomId)
        }
        val roomIdValid = configuredRoomEntries.allRoomIdsValid
        val connectedPeerCount = remember(peerSessionStates) {
            peerSessionStates.count { item -> item.status == WebRtcConnectionStatus.Connected }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("WebRTC") },
                    navigationIcon = {
                        IconButton({ navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    }
                )
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsSectionHeader("连接配置")
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "WebSocket 地址",
                        value = wssUrl,
                        onValueChange = settingsState::setWebRtcWssUrl,
                        isError = configuredRoomEntries.pairingError != null
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "Room ID",
                        value = roomId,
                        onValueChange = settingsState::setWebRtcRoomId,
                        isError = !roomIdValid
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                settingsState.setWebRtcRoomId(
                                    appendWebRtcConfigValue(roomId, generateRoomId())
                                )
                            }
                        ) {
                            Text("追加 Room ID")
                        }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "多个 Server 或 Room ID 请使用逗号或分号分隔；侧边抽屉中会分别选择 Host 与 Room，并按组合加入。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                configuredRoomEntries.pairingError?.let { pairingError ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = pairingError,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }

                if (!roomIdValid && roomId.isNotBlank()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = if (configuredRoomEntries.invalidRoomIds.size > 1) {
                                "存在 ${configuredRoomEntries.invalidRoomIds.size} 个无效 Room ID（需 base64url 256-bit）"
                            } else {
                                "Room ID 无效（需 base64url 256-bit）"
                            },
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsSectionHeader("ICE / TURN")
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "STUN URL",
                        value = stunUrl,
                        onValueChange = settingsState::setWebRtcStunUrl
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "TURN URL",
                        value = turnUrl,
                        onValueChange = settingsState::setWebRtcTurnUrl
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "TURN 用户名",
                        value = turnUsername,
                        onValueChange = settingsState::setWebRtcTurnUsername
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "TURN 密码",
                        value = turnPassword,
                        onValueChange = settingsState::setWebRtcTurnPassword,
                        isPassword = true
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsSectionHeader("当前状态")
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsStatusItem(
                        title = "房间状态",
                        value = connectionStatus.toRoomChineseLabel()
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsStatusItem(
                        title = "已配置 Host",
                        value = "${configuredRoomEntries.hostCount} 个"
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsStatusItem(
                        title = "已配置 Room",
                        value = "${configuredRoomEntries.roomCount} 个"
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsStatusItem(
                        title = "可选组合",
                        value = "${configuredRoomEntries.items.size} 个"
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsStatusItem(
                        title = "房间内设备数",
                        value = "${peerSessionStates.size} 台"
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsStatusItem(
                        title = "已连接 Peer",
                        value = "$connectedPeerCount 台"
                    )
                }

                if (!lastError.isNullOrBlank()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SettingsStatusItem(
                            title = "最近错误",
                            value = lastError ?: "",
                            isError = true
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "加入房间、连接设备和文件传输请在侧边抽屉的 WebRTC 面板中操作。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun SettingsTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    isError: Boolean = false,
    isPassword: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        isError = isError,
        singleLine = true,
        visualTransformation = if (isPassword) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun SettingsStatusItem(
    title: String,
    value: String,
    isError: Boolean = false
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Text(
                text = value,
                color = if (isError) {
                    MaterialTheme.colorScheme.error
                } else {
                    LocalContentColor.current
                }
            )
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    )
}
