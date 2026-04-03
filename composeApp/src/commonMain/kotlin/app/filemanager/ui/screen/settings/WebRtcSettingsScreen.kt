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
import app.filemanager.service.webrtc.isValidRoomId
import app.filemanager.service.webrtc.generateRoomId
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

        val wssUrl by settingsState.webrtcTestWssUrl.collectAsState()
        val roomId by settingsState.webrtcTestRoomId.collectAsState()
        val stunUrl by settingsState.webrtcTestStunUrl.collectAsState()
        val turnUrl by settingsState.webrtcTestTurnUrl.collectAsState()
        val turnUsername by settingsState.webrtcTestTurnUsername.collectAsState()
        val turnPassword by settingsState.webrtcTestTurnPassword.collectAsState()

        val connectionStatus by deviceState.webRtcConnectionStatus.collectAsState()
        val peerSessionStates by deviceState.webRtcPeerSessionStates.collectAsState()
        val lastError by deviceState.webRtcLastError.collectAsState()

        val roomIdValid = remember(roomId) { roomId.isBlank() || isValidRoomId(roomId) }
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
                        onValueChange = settingsState::setWebRtcTestWssUrl
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "Room ID",
                        value = roomId,
                        onValueChange = settingsState::setWebRtcTestRoomId,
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
                            onClick = { settingsState.setWebRtcTestRoomId(generateRoomId()) }
                        ) {
                            Text("生成 Room ID")
                        }
                    }
                }

                if (!roomIdValid && roomId.isNotBlank()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = "Room ID 无效（需 base64url 256-bit）",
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
                        onValueChange = settingsState::setWebRtcTestStunUrl
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "TURN URL",
                        value = turnUrl,
                        onValueChange = settingsState::setWebRtcTestTurnUrl
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "TURN 用户名",
                        value = turnUsername,
                        onValueChange = settingsState::setWebRtcTestTurnUsername
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SettingsTextField(
                        label = "TURN 密码",
                        value = turnPassword,
                        onValueChange = settingsState::setWebRtcTestTurnPassword,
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
