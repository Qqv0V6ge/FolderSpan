package app.filemanager.ui.screen.webrtc

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.webrtc.*
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.service.webrtc.WebRtcRoomConnectionTestResult
import app.filemanager.service.webrtc.WebRtcRoomConnectionTester
import app.filemanager.service.webrtc.signaling.generateRoomId
import app.filemanager.service.webrtc.signaling.isValidRoomId
import app.filemanager.ui.components.fields.PasswordOutlinedTextField
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import app.filemanager.ui.state.main.WebRtcRoomState
import app.filemanager.utils.calculateGridColumnCount
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class WebRtcRoomEditScreen(
    private val room: WebRtcRoomProfile? = null
) : AppScreenRoute {
    private val isEdit: Boolean = room != null

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val roomState = koinInject<WebRtcRoomState>()
        val scope = rememberCoroutineScope()
        val connectionTester = remember { WebRtcRoomConnectionTester() }
        val snackbarHostState = remember { SnackbarHostState() }
        val roomKey = room?.id ?: -1L
        val session by SessionManager.session.collectAsState()
        val canUseOfficialGateway = session != null
        val initialSource = room?.source ?: WebRtcRoomSource.Other

        var name by rememberSaveable(roomKey) { mutableStateOf(room?.name ?: "") }
        var otherWssUrl by rememberSaveable(roomKey) {
            mutableStateOf(if (initialSource == WebRtcRoomSource.Other) room?.wssUrl ?: "" else "")
        }
        var otherRoomId by rememberSaveable(roomKey) {
            mutableStateOf(if (initialSource == WebRtcRoomSource.Other) room?.roomId ?: "" else "")
        }
        var officialRoomId by rememberSaveable(roomKey) {
            mutableStateOf(if (initialSource == WebRtcRoomSource.Official) room?.roomId ?: "" else "")
        }
        var sourceName by rememberSaveable(roomKey) { mutableStateOf(initialSource.name) }
        var stunUrl by rememberSaveable(roomKey) { mutableStateOf(room?.stunUrl ?: "") }
        var turnUrl by rememberSaveable(roomKey) { mutableStateOf(room?.turnUrl ?: "") }
        var turnUsername by rememberSaveable(roomKey) { mutableStateOf(room?.turnUsername ?: "") }
        var turnPassword by rememberSaveable(roomKey) { mutableStateOf(room?.turnPassword ?: "") }
        var isIceTurnExpanded by rememberSaveable(roomKey) { mutableStateOf(false) }
        var isTestingWebSocket by remember { mutableStateOf(false) }
        val requestedSource = remember(sourceName) { sourceName.toWebRtcRoomSource() }
        val source = remember(requestedSource, canUseOfficialGateway) {
            resolveWebRtcRoomSource(
                source = requestedSource,
                canUseOfficialGateway = canUseOfficialGateway
            )
        }
        val sourceOptions = remember(canUseOfficialGateway) {
            webRtcRoomSourceOptions(canUseOfficialGateway = canUseOfficialGateway)
        }
        val officialWssUrl = if (canUseOfficialGateway) WebRtcOfficialGateway.websocketUrl() else ""

        LaunchedEffect(source, sourceName) {
            if (source.name != sourceName) {
                sourceName = source.name
            }
            if (source == WebRtcRoomSource.Official && officialRoomId.isBlank()) {
                officialRoomId = generateRoomId()
            }
        }

        val connectionFields = webRtcRoomDisplayedConnectionFields(
            source = source,
            otherWssUrl = otherWssUrl,
            otherRoomId = otherRoomId,
            officialWssUrl = officialWssUrl,
            officialRoomId = officialRoomId
        )
        val normalizedInput = remember(
            name,
            connectionFields,
            stunUrl,
            turnUrl,
            turnUsername,
            turnPassword,
            source
        ) {
            WebRtcRoomInput(
                name = name,
                wssUrl = connectionFields.wssUrl,
                roomId = connectionFields.roomId,
                stunUrl = stunUrl,
                turnUrl = turnUrl,
                turnUsername = turnUsername,
                turnPassword = turnPassword,
                source = source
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
            scope.launch {
                isTestingWebSocket = true
                try {
                    val config = normalizedInput.toWebRtcConfigResult().getOrElse { error ->
                        snackbarHostState.showSnackbar(error.message ?: "WebRTC 连接参数不可用")
                        return@launch
                    }
                    val message = when (
                        val result = connectionTester.testWebSocketConnection(
                            wssUrl = config.wssUrl,
                            headers = config.headers,
                        )
                    ) {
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
                    source = source,
                    sourceOptions = sourceOptions,
                    onSourceChange = { selectedSource ->
                        sourceName = selectedSource.name
                    },
                    wssUrl = connectionFields.wssUrl,
                    onWssUrlChange = { value ->
                        if (source == WebRtcRoomSource.Other) {
                            otherWssUrl = value
                        }
                    },
                    wssUrlError = wssUrlError,
                    roomId = connectionFields.roomId,
                    onRoomIdChange = { value ->
                        if (source == WebRtcRoomSource.Official) {
                            officialRoomId = value
                        } else {
                            otherRoomId = value
                        }
                    },
                    roomIdBlank = roomIdBlank,
                    roomIdError = roomIdError,
                    onGenerateRoomId = {
                        if (source == WebRtcRoomSource.Official) {
                            officialRoomId = generateRoomId()
                        } else {
                            otherRoomId = generateRoomId()
                        }
                    },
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
    source: WebRtcRoomSource,
    sourceOptions: List<WebRtcRoomSource>,
    onSourceChange: (WebRtcRoomSource) -> Unit,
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
    if (sourceOptions.size > 1) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            WebRtcRoomSourceSelector(
                source = source,
                sourceOptions = sourceOptions,
                onSourceChange = onSourceChange
            )
        }
    }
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
    if (webRtcRoomShowsConnectionFields(source)) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WebRtcRoomSourceSelector(
    source: WebRtcRoomSource,
    sourceOptions: List<WebRtcRoomSource>,
    onSourceChange: (WebRtcRoomSource) -> Unit
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        sourceOptions.forEachIndexed { index, item ->
            SegmentedButton(
                selected = source == item,
                onClick = { onSourceChange(item) },
                shape = SegmentedButtonDefaults.itemShape(
                    index = index,
                    count = sourceOptions.size
                )
            ) {
                Text(item.label)
            }
        }
    }
}

private fun String.toWebRtcRoomSource(): WebRtcRoomSource =
    runCatching { WebRtcRoomSource.valueOf(this) }.getOrDefault(WebRtcRoomSource.Other)

internal data class WebRtcRoomDisplayedConnectionFields(
    val wssUrl: String,
    val roomId: String
)

internal fun webRtcRoomSourceOptions(canUseOfficialGateway: Boolean): List<WebRtcRoomSource> {
    if (!canUseOfficialGateway) return listOf(WebRtcRoomSource.Other)
    return WebRtcRoomSource.entries.toList()
}

internal fun resolveWebRtcRoomSource(
    source: WebRtcRoomSource,
    canUseOfficialGateway: Boolean
): WebRtcRoomSource {
    return if (source == WebRtcRoomSource.Official && !canUseOfficialGateway) {
        WebRtcRoomSource.Other
    } else {
        source
    }
}

internal fun webRtcRoomShowsConnectionFields(source: WebRtcRoomSource): Boolean =
    source != WebRtcRoomSource.Official

internal fun webRtcRoomDisplayedConnectionFields(
    source: WebRtcRoomSource,
    otherWssUrl: String,
    otherRoomId: String,
    officialWssUrl: String,
    officialRoomId: String
): WebRtcRoomDisplayedConnectionFields =
    if (source == WebRtcRoomSource.Official) {
        WebRtcRoomDisplayedConnectionFields(
            wssUrl = officialWssUrl,
            roomId = officialRoomId
        )
    } else {
        WebRtcRoomDisplayedConnectionFields(
            wssUrl = otherWssUrl,
            roomId = otherRoomId
        )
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
