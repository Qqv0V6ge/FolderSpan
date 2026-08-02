package com.folderspan.ui.components.fileshare

import strings.AppStrings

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
import com.folderspan.clipboard.writeClipboardText
import com.folderspan.extensions.randomString
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.service.http.server.HttpShareFileServer
import com.folderspan.service.http.server.buildLinkShareBaseUrl
import com.folderspan.service.http.server.notifyServerStartFailure
import com.folderspan.service.http.server.toServerStartFailureMessage
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.theme.Typography
import com.folderspan.utils.LogKit
import com.folderspan.utils.SettingsUtils
import com.seiko.imageloader.component.fetcher.ByteArrayFetcher
import com.seiko.imageloader.model.ImageRequest
import com.seiko.imageloader.rememberImagePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import qrcode.QRCode

@Composable
fun FileShareLinkCard(
    fileShareState: FileShareState,
    httpShareFileServer: HttpShareFileServer,
    ipAddresses: List<String>,
    onClickOpenQRCode: (Pair<String, ImageRequest>) -> Unit,
    onShowMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier.padding(start = 16.dp, end = 16.dp),
    runtimeSideEffectsEnabled: Boolean = true,
    serverControlsEnabled: Boolean = true,
    serverRunningOverride: Boolean? = null,
) {
    var address by remember { mutableStateOf(ipAddresses.firstOrNull() ?: "localhost") }

    LaunchedEffect(ipAddresses) {
        if (address !in ipAddresses) {
            address = ipAddresses.firstOrNull() ?: "localhost"
        }
    }

    var showAddress by remember { mutableStateOf(false) }

    var showSettings by remember { mutableStateOf(false) }
    var autoApprove by remember { mutableStateOf(false) }
    var showPasswordAccessClearDialog by remember { mutableStateOf(false) }
    val password by fileShareState.connectPassword.collectAsState()
    val passwordAccessEnabled = password.isNotEmpty()
    val allowUpload by fileShareState.allowUpload.collectAsState()

    val url = remember(address) {
        buildLinkShareBaseUrl(
            scheme = "https",
            host = address,
            port = SettingsUtils.easyFileShare.getPort(),
        ) + "/"
    }
    var qrUrl by remember { mutableStateOf(url) }

    var isRunning by remember(serverRunningOverride) {
        mutableStateOf(serverRunningOverride ?: httpShareFileServer.isRunning())
    }

    // 添加一个状态来跟踪是否正在关闭中
    var isClosing by remember { mutableStateOf(false) }

    fun startServerWithFeedback() {
        val port = SettingsUtils.easyFileShare.getPort()
        runCatching {
            httpShareFileServer.start(port)
        }.onFailure { throwable ->
            val message = throwable.toServerStartFailureMessage(port)
            LogKit.e(AppStrings.ui_failed_start_simple_sharing_service_arg0.format(arg0 = (message).toString()), throwable)
            notifyServerStartFailure(AppStrings.ui_simple_sharing_service, port, throwable)
            onShowMessage(message)
        }
    }

    // 自动启动服务（如果启用）
    LaunchedEffect(runtimeSideEffectsEnabled, serverRunningOverride) {
        if (!runtimeSideEffectsEnabled || serverRunningOverride != null) return@LaunchedEffect

        // 应用保存的设置
        val passwordAccessConfigured = SettingsUtils.easyFileShare.getPasswordAccess()
        autoApprove = SettingsUtils.easyFileShare.getAutoApprove() && !passwordAccessConfigured
        fileShareState.updateAutoApprove(autoApprove)
        if (passwordAccessConfigured && SettingsUtils.easyFileShare.getAutoApprove()) {
            LogKit.w("检测到密码访问与自动批准冲突，已按密码访问模式禁用运行时自动批准")
        }

        if (password.isEmpty()) {
            if (passwordAccessConfigured) {
                fileShareState.updateConnectPassword(
                    NetworkSecurityDefaults.LINK_SHARE_GENERATED_PASSWORD_LENGTH.randomString(
                        includeSpecial = false
                    )
                )
            } else {
                fileShareState.updateConnectPassword("")
            }
        }

        if (SettingsUtils.easyFileShare.isAutoStartOnOpen() && !httpShareFileServer.isRunning()) {
            if (fileShareState.files.isEmpty()) {
                onShowMessage(AppStrings.ui_please_add_files_you_want_share_first)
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
    LaunchedEffect(sharedServerRunning, runtimeSideEffectsEnabled, serverRunningOverride) {
        if (!runtimeSideEffectsEnabled || serverRunningOverride != null) return@LaunchedEffect
        isRunning = sharedServerRunning
    }

    val qrCodeColor = colorScheme.primary.toArgb()
    val qrCodeBackground = colorScheme.background.toArgb()

    var imageRequest by remember { mutableStateOf<ImageRequest?>(null) }

    val scope = rememberCoroutineScope()

    fun enablePasswordAccess(clearRuntimeAuthorizations: Boolean) {
        if (autoApprove) {
            autoApprove = false
            fileShareState.updateAutoApprove(false)
        }
        fileShareState.updateConnectPassword(
            value = NetworkSecurityDefaults.LINK_SHARE_GENERATED_PASSWORD_LENGTH.randomString(
                includeSpecial = false
            ),
            clearRuntimeAuthorizations = clearRuntimeAuthorizations
        )
    }

    LaunchedEffect(url, password, passwordAccessEnabled, fileShareState.files.toList()) {
        qrUrl = if (passwordAccessEnabled && runtimeSideEffectsEnabled) {
            val defaults = fileShareState.resolveLinkShareDefaults()
            val ticket = fileShareState.issueLinkShareTicket(
                allowHidden = defaults.allowHidden,
                allowUpload = defaults.allowUpload,
                files = defaults.files
            )
            "$url?ticket=${ticket.token}"
        } else {
            url
        }
    }

    LaunchedEffect(qrUrl, qrCodeColor, qrCodeBackground) {
        imageRequest = null
        val qrCodeBytes = withContext(Dispatchers.Default) {
            QRCode.ofSquares()
                .withColor(qrCodeColor)
                .withBackgroundColor(qrCodeBackground)
                .withSize(10)
                .build(qrUrl)
                .renderToBytes()
        }
        imageRequest = ImageRequest(
            data = qrCodeBytes,
        ) {
            components {
                add(ByteArrayFetcher.Factory())
            }
        }
    }

    Card(modifier) {
        Column {
            Row {
                Box(
                    Modifier
                        .size(128.dp)
                        .clickable {
                            imageRequest?.let { request -> onClickOpenQRCode(Pair(qrUrl, request)) }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (imageRequest == null) {
                        CircularProgressIndicator()
                    } else {
                        Image(rememberImagePainter(imageRequest!!), null, Modifier.size(128.dp))
                    }
                }
                Column(Modifier.weight(1f).padding(16.dp)) {
                    Text(
                        if (isRunning) AppStrings.ui_service_has_started else AppStrings.ui_service_not_started,
                        style = Typography.titleLarge
                    )
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Column {
                            Text(url)
                            if (passwordAccessEnabled) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    AppStrings.ui_access_password_arg0.format(arg0 = (password).toString()),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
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
                    for (ipAddress in ipAddresses) {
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
                            autoApprove = newValue
                            fileShareState.updateAutoApprove(autoApprove)
                        },
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .align(Alignment.CenterVertically),
                        label = { Text(AppStrings.ui_automatically_allow) },
                        leadingIcon = {
                            if (!autoApprove) return@FilterChip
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
                            if (newValue) {
                                if (fileShareState.hasLinkShareRuntimeAuthorizations()) {
                                    showPasswordAccessClearDialog = true
                                } else {
                                    enablePasswordAccess(clearRuntimeAuthorizations = true)
                                }
                            } else {
                                fileShareState.updateConnectPassword("")
                            }
                        },
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .align(Alignment.CenterVertically),
                        label = { Text(AppStrings.ui_password_access) },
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
                        label = { Text(AppStrings.ui_allow_upload) },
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
                        if (!serverControlsEnabled) return@OutlinedButton
                        if (!isRunning && fileShareState.files.isEmpty()) {
                            onShowMessage(AppStrings.ui_please_add_files_you_want_share_first)
                            return@OutlinedButton
                        }
                        scope.launch {
                            if (isRunning) {
                                isClosing = true
                                try {
                                    withContext(Dispatchers.Default) {
                                        httpShareFileServer.stop()
                                    }
                                    fileShareState.clearLinkShareRuntimeAuthorizations()
                                } finally {
                                    isRunning = httpShareFileServer.isRunning()
                                    isClosing = false
                                }
                            } else {
                                withContext(Dispatchers.Default) {
                                    startServerWithFeedback()
                                }
                                isRunning = httpShareFileServer.isRunning()
                            }
                        }
                    },
                    // 当正在关闭时禁用按钮
                    enabled = serverControlsEnabled && !isClosing
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when {
                            isClosing -> Text(AppStrings.ui_closed)
                            isRunning -> Text(AppStrings.ui_close)
                            else -> Text(AppStrings.ui_start)
                        }
                    }
                }

                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = serverControlsEnabled,
                    onClick = {
                        if (!serverControlsEnabled) return@Button
                        scope.launch {
                            val copied = writeClipboardText(
                                if (passwordAccessEnabled) {
                                    AppStrings.ui_link_arg0_access_password_arg1.format(arg0 = (url).toString(), arg1 = (password).toString())
                                } else {
                                    url
                                }
                            )
                            onShowMessage(if (copied) AppStrings.ui_copied else AppStrings.ui_copy_failed)
                        }
                    }
                ) {
                    Text(AppStrings.ui_copy)
                }
                Spacer(Modifier.weight(1f))
                FilledIconToggleButton(
                    checked = showAddress,
                    onCheckedChange = { item -> showAddress = item },
                    enabled = serverControlsEnabled
                ) {
                    Icon(Icons.Default.MoreVert, null)
                }
                FilledIconToggleButton(
                    checked = showSettings,
                    onCheckedChange = { item -> showSettings = item },
                    enabled = serverControlsEnabled
                ) {
                    Icon(Icons.Default.Settings, null)
                }
            }
        }
    }

    if (showPasswordAccessClearDialog) {
        AlertDialog(
            onDismissRequest = { showPasswordAccessClearDialog = false },
            title = { Text(AppStrings.ui_enable_password_access) },
            text = {
                Text(AppStrings.ui_after_enabling_password_you_can_clear_old_authorization_require)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        enablePasswordAccess(clearRuntimeAuthorizations = true)
                        showPasswordAccessClearDialog = false
                    }
                ) {
                    Text(AppStrings.ui_clean_enable)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        enablePasswordAccess(clearRuntimeAuthorizations = false)
                        showPasswordAccessClearDialog = false
                    }
                ) {
                    Text(AppStrings.ui_reserve_enable)
                }
            }
        )
    }
}
