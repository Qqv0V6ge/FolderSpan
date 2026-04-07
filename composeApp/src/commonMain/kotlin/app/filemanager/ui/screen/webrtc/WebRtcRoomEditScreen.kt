package app.filemanager.ui.screen.webrtc

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.webrtc.WebRtcRoomInput
import app.filemanager.data.main.webrtc.WebRtcRoomProfile
import app.filemanager.service.webrtc.generateRoomId
import app.filemanager.service.webrtc.isValidRoomId
import app.filemanager.ui.components.fields.PasswordOutlinedTextField
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.WebRtcRoomState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class WebRtcRoomEditScreen(
    private val room: WebRtcRoomProfile? = null
) : Screen {
    private val isEdit: Boolean = room != null

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val roomState = koinInject<WebRtcRoomState>()
        val scope = rememberCoroutineScope()

        var name by remember { mutableStateOf(room?.name ?: "") }
        var wssUrl by remember { mutableStateOf(room?.wssUrl ?: "") }
        var roomId by remember { mutableStateOf(room?.roomId ?: "") }
        var stunUrl by remember { mutableStateOf(room?.stunUrl ?: "") }
        var turnUrl by remember { mutableStateOf(room?.turnUrl ?: "") }
        var turnUsername by remember { mutableStateOf(room?.turnUsername ?: "") }
        var turnPassword by remember { mutableStateOf(room?.turnPassword ?: "") }

        val normalizedInput = remember(name, wssUrl, roomId, stunUrl, turnUrl, turnUsername, turnPassword) {
            WebRtcRoomInput(
                name = name,
                wssUrl = wssUrl,
                roomId = roomId,
                stunUrl = stunUrl,
                turnUrl = turnUrl,
                turnUsername = turnUsername,
                turnPassword = turnPassword
            ).normalized()
        }

        val nameError = normalizedInput.name.isBlank()
        val wssUrlError = normalizedInput.wssUrl.isBlank()
        val roomIdBlank = normalizedInput.roomId.isBlank()
        val roomIdError = !roomIdBlank && !isValidRoomId(normalizedInput.roomId)
        val canSave = normalizedInput.canSave()

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (isEdit) "编辑房间" else "新增房间") },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    }
                )
            },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = {
                        if (!canSave) return@FloatingActionButton
                        scope.launch {
                            val saved = if (room == null) {
                                roomState.addRoom(normalizedInput) != null
                            } else {
                                roomState.updateRoom(room.id, normalizedInput)
                            }
                            if (saved) {
                                navigator.pop()
                            }
                        }
                    },
                    modifier = Modifier.padding(8.dp)
                ) {
                    Icon(Icons.Default.Save, contentDescription = "保存")
                }
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalSpacing = 16.dp,
                horizontalSpacing = 16.dp,
                floatingActionButtonPadding = GridListFabPadding
            ) {
                WebRtcRoomForm(
                    name = name,
                    onNameChange = { name = it },
                    nameError = nameError,
                    wssUrl = wssUrl,
                    onWssUrlChange = { wssUrl = it },
                    wssUrlError = wssUrlError,
                    roomId = roomId,
                    onRoomIdChange = { roomId = it },
                    roomIdBlank = roomIdBlank,
                    roomIdError = roomIdError,
                    onGenerateRoomId = { roomId = generateRoomId() },
                    stunUrl = stunUrl,
                    onStunUrlChange = { stunUrl = it },
                    turnUrl = turnUrl,
                    onTurnUrlChange = { turnUrl = it },
                    turnUsername = turnUsername,
                    onTurnUsernameChange = { turnUsername = it },
                    turnPassword = turnPassword,
                    onTurnPasswordChange = { turnPassword = it }
                )
            }
        }
    }
}

private fun LazyGridScope.WebRtcRoomForm(
    name: String,
    onNameChange: (String) -> Unit,
    nameError: Boolean,
    wssUrl: String,
    onWssUrlChange: (String) -> Unit,
    wssUrlError: Boolean,
    roomId: String,
    onRoomIdChange: (String) -> Unit,
    roomIdBlank: Boolean,
    roomIdError: Boolean,
    onGenerateRoomId: () -> Unit,
    stunUrl: String,
    onStunUrlChange: (String) -> Unit,
    turnUrl: String,
    onTurnUrlChange: (String) -> Unit,
    turnUsername: String,
    onTurnUsernameChange: (String) -> Unit,
    turnPassword: String,
    onTurnPasswordChange: (String) -> Unit
) {
    item(span = { GridItemSpan(maxLineSpan) }) {
        WebRtcFormSectionHeader("房间信息")
    }
    item {
        WebRtcRoomTextField(
            label = "房间名称",
            value = name,
            onValueChange = onNameChange,
            isError = nameError
        )
    }
    item {
        WebRtcRoomTextField(
            label = "WebSocket 地址",
            value = wssUrl,
            onValueChange = onWssUrlChange,
            isError = wssUrlError
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        WebRtcRoomTextField(
            label = "Room ID",
            value = roomId,
            onValueChange = onRoomIdChange,
            isError = roomIdBlank || roomIdError,
            supportingText = {
                when {
                    roomIdBlank -> Text("Room ID 不能为空。", color = MaterialTheme.colorScheme.error)
                    roomIdError -> Text(
                        "Room ID 无效，需为 base64url 256-bit 值。",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onGenerateRoomId) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null)
                Text("生成 Room ID", modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        WebRtcFormSectionHeader("ICE / TURN")
    }
    item {
        WebRtcRoomTextField(
            label = "STUN URL",
            value = stunUrl,
            onValueChange = onStunUrlChange
        )
    }
    item {
        WebRtcRoomTextField(
            label = "TURN URL",
            value = turnUrl,
            onValueChange = onTurnUrlChange
        )
    }
    item {
        WebRtcRoomTextField(
            label = "TURN 用户名",
            value = turnUsername,
            onValueChange = onTurnUsernameChange
        )
    }
    item {
        WebRtcRoomTextField(
            label = "TURN 密码",
            value = turnPassword,
            onValueChange = onTurnPasswordChange,
            isPassword = true
        )
    }
}

@Composable
private fun WebRtcFormSectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun WebRtcRoomTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    isError: Boolean = false,
    isPassword: Boolean = false,
    supportingText: @Composable (() -> Unit)? = null
) {
    if (isPassword) {
        PasswordOutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            singleLine = true,
            supportingText = supportingText,
            modifier = Modifier.fillMaxWidth()
        )
    } else {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            isError = isError,
            singleLine = true,
            supportingText = supportingText,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
