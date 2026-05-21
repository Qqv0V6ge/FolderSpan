package app.filemanager.ui.components.fileshare

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.filemanager.extensions.randomString
import app.filemanager.service.http.server.*
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.theme.Typography
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import com.seiko.imageloader.component.fetcher.ByteArrayFetcher
import com.seiko.imageloader.model.ImageRequest
import com.seiko.imageloader.rememberImagePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import qrcode.QRCode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileShareLinkCard(
    fileShareState: FileShareState,
    httpShareFileServer: HttpShareFileServer,
    onClickOpenQRCode: (Pair<String, ImageRequest>) -> Unit,
    onShowMessage: (String) -> Unit = {}
) {
    val allIPAddresses = getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP)
    var address by remember { mutableStateOf(allIPAddresses.first()) }

    var showAddress by remember { mutableStateOf(false) }

    var showSettings by remember { mutableStateOf(false) }
    var autoApprove by remember { mutableStateOf(false) }
    val password by fileShareState.connectPassword.collectAsState()
    val passwordAccessEnabled = password.isNotEmpty()
    val autoAuthorizeSameDevice by fileShareState.autoAuthorizeSameDevice.collectAsState()
    val allowUpload by fileShareState.allowUpload.collectAsState()

    val url = remember(address, password, passwordAccessEnabled) {
        "http://${address}:${SettingsUtils.easyFileShare.getPort()}/${if (passwordAccessEnabled) "?pwd=${password}" else ""}"
    }

    var isRunning by remember { mutableStateOf(httpShareFileServer.isRunning()) }

    // 添加一个状态来跟踪是否正在关闭中
    var isClosing by remember { mutableStateOf(false) }

    suspend fun startServerWithFeedback() {
        val port = SettingsUtils.easyFileShare.getPort()
        runCatching {
            httpShareFileServer.start(port)
        }.onFailure { throwable ->
            val message = throwable.toServerStartFailureMessage(port)
            LogKit.e("启动简易分享服务失败: $message", throwable)
            notifyServerStartFailure("简易分享服务", port, throwable)
            onShowMessage(message)
        }
    }

    // 自动启动服务（如果启用）
    LaunchedEffect(Unit) {
        // 应用保存的设置
        autoApprove = SettingsUtils.easyFileShare.getAutoApprove()
        fileShareState.updateAutoApprove(autoApprove)

        fileShareState.updateAutoAuthorizeSameDevice(SettingsUtils.easyFileShare.getAutoAuthorizeSameDevice())

        if (password.isEmpty()) {
            if (SettingsUtils.easyFileShare.getPasswordAccess()) {
                fileShareState.updateConnectPassword(6.randomString(includeSpecial = false))
            } else {
                fileShareState.updateConnectPassword("")
            }
        }

        if (SettingsUtils.easyFileShare.isAutoStartOnOpen() && !httpShareFileServer.isRunning()) {
            if (fileShareState.files.isEmpty()) {
                onShowMessage("请先添加要分享的文件")
            } else {
                launch(Dispatchers.Default) {
                    startServerWithFeedback()
                    isRunning = httpShareFileServer.isRunning()
                }
            }
        }
    }

    // 监听共享状态变化
    val sharedServerRunning by fileShareState.isHttpServerRunning.collectAsState()


    // 同步本地状态与共享状态
    LaunchedEffect(sharedServerRunning) {
        if (!isClosing) {
            isRunning = sharedServerRunning
        }
    }

    val qrCodeColor = colorScheme.primary.toArgb()
    val qrCodeBackground = colorScheme.background.toArgb()

    var imageRequest by remember { mutableStateOf<ImageRequest?>(null) }

    val scope = rememberCoroutineScope()

    LaunchedEffect(url) {
        imageRequest = ImageRequest(
            data = QRCode.ofSquares()
                .withColor(qrCodeColor)
                .withBackgroundColor(qrCodeBackground)
                .withSize(10)
                .build(url).renderToBytes()
        ) {
            components {
                add(ByteArrayFetcher.Factory())
            }
        }
    }

    Card(Modifier.padding(start = 16.dp, end = 16.dp)) {
        Column {
            Row {
                Box(
                    Modifier
                        .size(128.dp)
                        .clickable {
                            onClickOpenQRCode(Pair(url, imageRequest!!))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (imageRequest == null) {
                        CircularProgressIndicator()
                        return@Box
                    }
                    Image(rememberImagePainter(imageRequest!!), null, Modifier.size(128.dp))
                }
                Column(Modifier.weight(1f).padding(16.dp)) {
                    Text(
                        if (isRunning) "服务已启动" else "服务未启动",
                        style = Typography.titleLarge
                    )
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text(url)
                    }
                }
            }
            AnimatedVisibility(showAddress) {
                FlowRow(
                    Modifier
                        .fillMaxWidth()
                        .wrapContentHeight(Alignment.Top)
                        .padding(start = 8.dp, end = 8.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.Start
                ) {
                    for (ipAddress in allIPAddresses) {
                        FilterChip(
                            selected = address == ipAddress,
                            onClick = { address = ipAddress },
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .align(Alignment.CenterVertically),
                            label = { Text(ipAddress) },
                        )
                    }
                }
            }
            AnimatedVisibility(showSettings) {
                FlowRow(
                    Modifier
                        .fillMaxWidth()
                        .wrapContentHeight(Alignment.Top)
                        .padding(start = 8.dp, end = 8.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.Start
                ) {
                    FilterChip(
                        selected = autoApprove,
                        onClick = {
                            val newValue = !autoApprove
                            if (newValue && passwordAccessEnabled) {
                                // 如果要启用自动允许，先关闭密码访问
                                fileShareState.updateConnectPassword("")
                            }
                            if (newValue && autoAuthorizeSameDevice) {
                                fileShareState.updateAutoAuthorizeSameDevice(false)
                            }
                            autoApprove = newValue
                            fileShareState.updateAutoApprove(autoApprove)
                        },
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .align(Alignment.CenterVertically),
                        label = { Text("自动允许") },
                        leadingIcon = {
                            if (!autoApprove) return@FilterChip
                            Icon(
                                Icons.Default.Done,
                                contentDescription = null
                            )
                        }
                    )
                    FilterChip(
                        selected = autoAuthorizeSameDevice,
                        onClick = {
                            val newValue = !autoAuthorizeSameDevice
                            if (newValue && autoApprove) {
                                autoApprove = false
                                fileShareState.updateAutoApprove(autoApprove)
                            }
                            fileShareState.updateAutoAuthorizeSameDevice(newValue)
                        },
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .align(Alignment.CenterVertically),
                        label = { Text("同设备自动授权") },
                        leadingIcon = {
                            if (!autoAuthorizeSameDevice) return@FilterChip
                            Icon(
                                Icons.Default.Done,
                                contentDescription = null
                            )
                        }
                    )
                    FilterChip(
                        selected = passwordAccessEnabled,
                        onClick = {
                            val newValue = !passwordAccessEnabled
                            if (newValue && autoApprove) {
                                // 如果要启用密码访问，先关闭自动允许
                                autoApprove = false
                                fileShareState.updateAutoApprove(autoApprove)
                            }
                            if (newValue) {
                                fileShareState.updateConnectPassword(6.randomString(includeSpecial = false))
                            } else {
                                fileShareState.updateConnectPassword("")
                            }
                        },
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .align(Alignment.CenterVertically),
                        label = { Text("密码访问") },
                        leadingIcon = {
                            if (!passwordAccessEnabled) return@FilterChip
                            Icon(
                                Icons.Default.Done,
                                contentDescription = null
                            )
                        }
                    )
                    FilterChip(
                        selected = allowUpload,
                        onClick = {
                            fileShareState.updateAllowUpload(!allowUpload)
                        },
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .align(Alignment.CenterVertically),
                        label = { Text("允许上传") },
                        leadingIcon = {
                            if (!allowUpload) return@FilterChip
                            Icon(
                                Icons.Default.Done,
                                contentDescription = null
                            )
                        }
                    )
                }
            }
            Row(
                Modifier.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        if (!isRunning && fileShareState.files.isEmpty()) {
                            onShowMessage("请先添加要分享的文件")
                            return@OutlinedButton
                        }
                        scope.launch(Dispatchers.Default) {
                            if (isRunning) {
                                isClosing = true // 设置关闭中状态
                                httpShareFileServer.stop()
                                isClosing = false // 关闭完成
                                fileShareState.authorizedLinkShareDevices.clear()
                                fileShareState.clearPendingLinkShareDevices()
                                fileShareState.rejectedLinkShareDevices.clear()
                            } else {
                                startServerWithFeedback()
                            }
                            // 更新共享状态
                            isRunning = httpShareFileServer.isRunning()
                        }
                    },
                    // 当正在关闭时禁用按钮
                    enabled = !isClosing
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when {
                            isClosing -> Text("关闭中...")
                            isRunning -> Text("关闭")
                            else -> Text("启动")
                        }
                    }
                }

                Spacer(Modifier.width(8.dp))
                Button({}) {
                    Text("复制")
                }
                Spacer(Modifier.weight(1f))
                FilledIconToggleButton(checked = showAddress, onCheckedChange = { item ->
                    showAddress = item
                }) {
                    Icon(Icons.Default.MoreVert, null)
                }
                FilledIconToggleButton(checked = showSettings, onCheckedChange = { item ->
                    showSettings = item
                }) {
                    Icon(Icons.Default.Settings, null)
                }
            }
        }
    }
}
