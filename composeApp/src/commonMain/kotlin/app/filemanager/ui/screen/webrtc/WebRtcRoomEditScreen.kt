package app.filemanager.ui.screen.webrtc

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.webrtc.WebRtcRoomInput
import app.filemanager.data.main.webrtc.WebRtcRoomProfile
import app.filemanager.service.webrtc.WebRtcRoomConnectionTestResult
import app.filemanager.service.webrtc.WebRtcRoomConnectionTester
import app.filemanager.service.webrtc.generateRoomId
import app.filemanager.service.webrtc.isValidRoomId
import app.filemanager.ui.components.fields.PasswordOutlinedTextField
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.WebRtcRoomState
import app.filemanager.utils.calculateGridColumnCount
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
        val connectionTester = remember { WebRtcRoomConnectionTester() }
        val snackbarHostState = remember { SnackbarHostState() }
        val roomKey = room?.id ?: -1L

        var name by rememberSaveable(roomKey) { mutableStateOf(room?.name ?: "") }
        var wssUrl by rememberSaveable(roomKey) { mutableStateOf(room?.wssUrl ?: "") }
        var roomId by rememberSaveable(roomKey) { mutableStateOf(room?.roomId ?: "") }
        var stunUrl by rememberSaveable(roomKey) { mutableStateOf(room?.stunUrl ?: "") }
        var turnUrl by rememberSaveable(roomKey) { mutableStateOf(room?.turnUrl ?: "") }
        var turnUsername by rememberSaveable(roomKey) { mutableStateOf(room?.turnUsername ?: "") }
        var turnPassword by rememberSaveable(roomKey) { mutableStateOf(room?.turnPassword ?: "") }
        var isIceTurnExpanded by rememberSaveable(roomKey) { mutableStateOf(false) }
        var isTestingWebSocket by remember { mutableStateOf(false) }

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
        val canTest = !wssUrlError

        val handleSaveClick: () -> Unit = save@{
            if (!canSave) return@save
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
        }

        val handleTestClick: () -> Unit = test@{
            if (!canTest || isTestingWebSocket) return@test
            val wssUrlToTest = normalizedInput.wssUrl
            scope.launch {
                isTestingWebSocket = true
                try {
                    val result = connectionTester.testWebSocketConnection(wssUrlToTest)
                    val message = when (result) {
                        WebRtcRoomConnectionTestResult.Success -> "连接成功"
                        is WebRtcRoomConnectionTestResult.Failure -> {
                            val reason = result.message.ifBlank { "连接失败" }
                            when {
                                reason.contains("Fail to fetch", ignoreCase = true) ||
                                    reason.contains("Failed to fetch", ignoreCase = true) -> {
                                    "连接失败：浏览器无法访问目标服务（请检查 endpoint / CORS / HTTPS 证书）"
                                }

                                reason == "连接失败" -> reason
                                else -> "连接失败：$reason"
                            }
                        }
                    }
                    snackbarHostState.showSnackbar(message)
                } finally {
                    isTestingWebSocket = false
                }
            }
        }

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
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(8.dp)
                ) {
                    FloatingActionButton(
                        onClick = handleSaveClick,
                        content = {
                            Icon(Icons.Default.Save, contentDescription = null)
                        }
                    )
                    if (isEdit) {
                        ExtendedFloatingActionButton(
                            onClick = handleTestClick,
                            icon = {
                                if (isTestingWebSocket) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.padding(2.dp).size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(Icons.Default.Link, contentDescription = null)
                                }
                            },
                            text = { Text(if (isTestingWebSocket) "测试中…" else "测试连接") }
                        )
                    } else {
                        ExtendedFloatingActionButton(
                            onClick = handleTestClick,
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary,
                            icon = {
                                if (isTestingWebSocket) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.padding(2.dp).size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(Icons.Default.Link, contentDescription = null)
                                }
                            },
                            text = { Text(if (isTestingWebSocket) "测试中…" else "测试连接") }
                        )
                    }
                }
            },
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
                    onTurnPasswordChange = { turnPassword = it },
                    isIceTurnExpanded = isIceTurnExpanded,
                    onToggleIceTurnExpanded = { isIceTurnExpanded = !isIceTurnExpanded }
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
    onTurnPasswordChange: (String) -> Unit,
    isIceTurnExpanded: Boolean,
    onToggleIceTurnExpanded: () -> Unit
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
            isError = wssUrlError,
            supportingText = {
                if (wssUrlError) {
                    Text("WebSocket 地址不能为空。", color = MaterialTheme.colorScheme.error)
                }
            }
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
            },
            trailingIcon = {
                TextButton(onClick = onGenerateRoomId) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null)
                    Text("生成", modifier = Modifier.padding(start = 4.dp))
                }
            }
        )
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
        Column(
            modifier = Modifier.fillMaxWidth()
        ) {
            WebRtcFormSectionHeader(
                text = "ICE / TURN",
                action = {
                    IconButton(onClick = onToggleIceTurnExpanded) {
                        Icon(
                            imageVector = if (isIceTurnExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (isIceTurnExpanded) "折叠 ICE / TURN" else "展开 ICE / TURN"
                        )
                    }
                }
            )
            AnimatedVisibility(
                visible = isIceTurnExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                WebRtcIceTurnFields(
                    stunUrl = stunUrl,
                    onStunUrlChange = onStunUrlChange,
                    turnUrl = turnUrl,
                    onTurnUrlChange = onTurnUrlChange,
                    turnUsername = turnUsername,
                    onTurnUsernameChange = onTurnUsernameChange,
                    turnPassword = turnPassword,
                    onTurnPasswordChange = onTurnPasswordChange
                )
            }
        }
    }
}

@Composable
private fun WebRtcIceTurnFields(
    stunUrl: String,
    onStunUrlChange: (String) -> Unit,
    turnUrl: String,
    onTurnUrlChange: (String) -> Unit,
    turnUsername: String,
    onTurnUsernameChange: (String) -> Unit,
    turnPassword: String,
    onTurnPasswordChange: (String) -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
    ) {
        val useSingleColumn = calculateGridColumnCount(maxWidth, maxHeight) <= 1

        if (useSingleColumn) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                WebRtcRoomTextField(
                    label = "STUN URL",
                    value = stunUrl,
                    onValueChange = onStunUrlChange
                )
                WebRtcRoomTextField(
                    label = "TURN URL",
                    value = turnUrl,
                    onValueChange = onTurnUrlChange
                )
                WebRtcRoomTextField(
                    label = "TURN 用户名",
                    value = turnUsername,
                    onValueChange = onTurnUsernameChange
                )
                WebRtcRoomTextField(
                    label = "TURN 密码",
                    value = turnPassword,
                    onValueChange = onTurnPasswordChange,
                    isPassword = true
                )
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    WebRtcRoomTextField(
                        label = "STUN URL",
                        value = stunUrl,
                        onValueChange = onStunUrlChange,
                        modifier = Modifier.weight(1f)
                    )
                    WebRtcRoomTextField(
                        label = "TURN URL",
                        value = turnUrl,
                        onValueChange = onTurnUrlChange,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    WebRtcRoomTextField(
                        label = "TURN 用户名",
                        value = turnUsername,
                        onValueChange = onTurnUsernameChange,
                        modifier = Modifier.weight(1f)
                    )
                    WebRtcRoomTextField(
                        label = "TURN 密码",
                        value = turnPassword,
                        onValueChange = onTurnPasswordChange,
                        isPassword = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun WebRtcFormSectionHeader(
    text: String,
    action: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        action?.invoke()
    }
}

@Composable
private fun WebRtcRoomTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    isError: Boolean = false,
    isPassword: Boolean = false,
    supportingText: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (isPassword) {
        PasswordOutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            singleLine = true,
            supportingText = supportingText,
            modifier = modifier.fillMaxWidth()
        )
    } else {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            isError = isError,
            singleLine = true,
            supportingText = supportingText,
            trailingIcon = trailingIcon,
            modifier = modifier.fillMaxWidth()
        )
    }
}
