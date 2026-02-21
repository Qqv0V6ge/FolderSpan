package app.filemanager.ui.screen.network

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.PlatformType
import app.filemanager.data.main.network.NetworkShare
import app.filemanager.data.main.network.FtpDriveExtras
import app.filemanager.data.main.network.FtpPathEncoding
import app.filemanager.data.main.network.NetworkDriveExtras
import app.filemanager.data.main.network.S3DriveExtras
import app.filemanager.data.main.network.SftpDriveExtras
import app.filemanager.data.main.network.SmbDriveExtras
import app.filemanager.data.main.network.WebDavAuthType
import app.filemanager.data.main.network.WebDavDriveExtras
import app.filemanager.data.main.device.DeviceType
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.network.form.NetworkFtpForm
import app.filemanager.ui.screen.network.form.NetworkShareForm
import app.filemanager.ui.screen.network.form.NetworkS3Form
import app.filemanager.ui.screen.network.form.NetworkSftpForm
import app.filemanager.ui.screen.network.form.NetworkSmbForm
import app.filemanager.ui.screen.network.form.NetworkWebDavForm
import app.filemanager.ui.screen.network.form.WebDavHeaderEntry
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.utils.parseNetworkAddress
import app.filemanager.utils.parseShareNetworkLink
import app.filemanager.utils.parseWebDavBaseUrl
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import androidx.compose.runtime.rememberCoroutineScope
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkProtocol
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu

class NetworkAddEntryScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val networkState = koinInject<NetworkState>()
        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }

        val isWebPlatform = remember { PlatformType == DeviceType.JS }
        val isS3SupportedPlatform = remember {
            PlatformType == DeviceType.Android ||
                    PlatformType == DeviceType.JVM ||
                    PlatformType == DeviceType.IOS ||
                    PlatformType == DeviceType.JS
        }
        val initialProtocol = remember {
            if (isWebPlatform) NetworkAddProtocol.Share else NetworkAddProtocol.FTP
        }
        var protocol by remember { mutableStateOf(initialProtocol) }
        val protocolOptions = remember { NetworkAddProtocol.entries.map { item -> item.label } }

        var networkName by remember { mutableStateOf("") }
        var networkHost by remember { mutableStateOf("") }
        var networkUsername by remember { mutableStateOf("") }
        var networkPassword by remember { mutableStateOf("") }

        var ftpPassiveMode by remember { mutableStateOf(true) }
        var ftpFtpsEnabled by remember { mutableStateOf(false) }
        var ftpPathEncoding by remember { mutableStateOf(FtpPathEncoding.Auto) }

        var sftpPrivateKey by remember { mutableStateOf("") }
        var sftpKnownHosts by remember { mutableStateOf("") }

        var smbShareName by remember { mutableStateOf("") }
        var smbDomain by remember { mutableStateOf("") }

        var webDavAuthType by remember { mutableStateOf(WebDavAuthType.Basic) }
        var webDavToken by remember { mutableStateOf("") }
        var webDavTokenHeaderName by remember { mutableStateOf("Authorization") }
        var webDavTokenPrefix by remember { mutableStateOf("Bearer") }
        val webDavHeaders = remember { mutableStateListOf<WebDavHeaderEntry>() }

        var s3Bucket by remember { mutableStateOf("") }
        var s3Region by remember { mutableStateOf("") }
        var s3SessionToken by remember { mutableStateOf("") }
        var s3ForcePathStyle by remember { mutableStateOf(false) }

        var shareName by remember { mutableStateOf("") }
        var shareAddress by remember { mutableStateOf("") }
        var sharePassword by remember { mutableStateOf("") }

        var saveToDatabase by remember { mutableStateOf(true) }
        var isTesting by remember { mutableStateOf(false) }

        val nameError = networkName.isBlank()
        val hostEmpty = networkHost.isBlank()
        val smbShareError = smbShareName.isBlank()
        val parsedShare = remember(shareAddress, protocol) {
            parseShareNetworkLink(shareAddress, protocol.port)
        }
        val ftpParsedHost = remember(networkHost, protocol) {
            if (protocol == NetworkAddProtocol.FTP) parseNetworkAddress(networkHost, 21) else null
        }
        val sftpParsedHost = remember(networkHost, protocol) {
            if (protocol == NetworkAddProtocol.SFTP) parseNetworkAddress(networkHost, 22) else null
        }
        val smbParsedHost = remember(networkHost, protocol) {
            if (protocol == NetworkAddProtocol.SMB) parseNetworkAddress(networkHost, 445) else null
        }
        val webDavParsedHost = remember(networkHost, protocol) {
            if (protocol == NetworkAddProtocol.WebDav) parseWebDavBaseUrl(networkHost) else null
        }
        val s3ParsedEndpoint = remember(networkHost, protocol) {
            if (protocol == NetworkAddProtocol.S3 && networkHost.isNotBlank()) {
                parseWebDavBaseUrl(networkHost)
            } else {
                null
            }
        }
        val shareError = shareAddress.isBlank() || parsedShare == null
        val resolvedBaseUrl = parsedShare?.baseUrl.orEmpty()
        val shareErrorMessage = when {
            shareAddress.isBlank() -> "链接地址不能为空"
            parsedShare == null -> "链接地址格式错误"
            else -> ""
        }
        val ftpHostError = hostEmpty || ftpParsedHost == null
        val sftpHostError = hostEmpty || sftpParsedHost == null
        val smbHostError = hostEmpty || smbParsedHost == null
        val webDavHostError = hostEmpty || webDavParsedHost == null
        val s3HostError = hostEmpty || s3ParsedEndpoint == null
        val s3AccessKeyError = networkUsername.isBlank()
        val s3SecretKeyError = networkPassword.isBlank()
        val s3BucketError = s3Bucket.isBlank()
        val s3RegionError = s3Region.isBlank()
        val ftpHostErrorMessage = when {
            hostEmpty -> "链接地址不能为空"
            ftpParsedHost == null -> "链接地址格式错误"
            else -> ""
        }
        val sftpHostErrorMessage = when {
            hostEmpty -> "链接地址不能为空"
            sftpParsedHost == null -> "链接地址格式错误"
            else -> ""
        }
        val smbHostErrorMessage = when {
            hostEmpty -> "链接地址不能为空"
            smbParsedHost == null -> "链接地址格式错误"
            else -> ""
        }
        val webDavHostErrorMessage = when {
            hostEmpty -> "链接地址不能为空"
            webDavParsedHost == null -> "链接地址格式错误"
            else -> ""
        }
        val s3HostErrorMessage = when {
            hostEmpty -> "Endpoint 不能为空"
            s3ParsedEndpoint == null -> "链接地址格式错误"
            else -> ""
        }
        val protocolSupported = when (protocol) {
            NetworkAddProtocol.S3 -> isS3SupportedPlatform
            else -> !isWebPlatform || protocol.isWebSupported
        }
        val canSave = protocolSupported && when (protocol) {
            NetworkAddProtocol.Share -> !shareError && shareAddress.isNotBlank()
            NetworkAddProtocol.FTP -> !(nameError || ftpHostError)
            NetworkAddProtocol.SFTP -> !(nameError || sftpHostError)
            NetworkAddProtocol.SMB -> !(nameError || smbHostError || smbShareError)
            NetworkAddProtocol.WebDav -> !(nameError || webDavHostError)
            NetworkAddProtocol.S3 -> !(nameError || s3HostError || s3AccessKeyError || s3SecretKeyError || s3BucketError || s3RegionError)
        }
        val canTest = protocolSupported && when (protocol) {
            NetworkAddProtocol.Share -> !shareError
            NetworkAddProtocol.FTP -> !ftpHostError
            NetworkAddProtocol.SFTP -> !sftpHostError
            NetworkAddProtocol.SMB -> !(smbHostError || smbShareError)
            NetworkAddProtocol.WebDav -> !webDavHostError
            NetworkAddProtocol.S3 -> !(s3HostError || s3AccessKeyError || s3SecretKeyError || s3BucketError || s3RegionError)
        }
        val unsupportedHint = when {
            isWebPlatform -> "Web 平台暂不支持 FTP / SFTP / SMB"
            protocol == NetworkAddProtocol.S3 && !isS3SupportedPlatform -> "当前平台暂不支持 S3"
            else -> ""
        }
        val showUnsupportedHint = unsupportedHint.isNotBlank()
        val fabContainerColor = if (canSave) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
        val fabContentColor = if (canSave) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
        val testContainerColor = if (canTest) {
            MaterialTheme.colorScheme.secondary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
        val testContentColor = if (canTest) {
            MaterialTheme.colorScheme.onSecondary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }

        val handleSaveClick: () -> Unit = save@{
            if (!canSave) return@save
            when (protocol) {
                NetworkAddProtocol.Share -> {
                    val link = parsedShare ?: return@save
                    val resolvedName = shareName.trim().ifBlank { link.hostLabel }
                    val resolvedPassword = sharePassword.trim().ifBlank { link.password.orEmpty() }
                    val shareNetwork = NetworkShare(
                        name = resolvedName,
                        baseUrl = link.baseUrl,
                        password = resolvedPassword
                    )
                    scope.launch {
                        networkState.addNetwork(shareNetwork, saveToDatabase)
                        navigator.pop()
                    }
                }

                NetworkAddProtocol.FTP -> {
                    val parsedHost = ftpParsedHost ?: return@save
                    if (nameError || ftpHostError) return@save
                    val network = Network(
                        name = networkName.trim(),
                        pathSeparator = "/",
                        protocol = NetworkProtocol.FTP.name,
                        host = parsedHost.normalizedHost,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            ftp = FtpDriveExtras(
                                passiveMode = ftpPassiveMode,
                                ftpsEnabled = ftpFtpsEnabled,
                                pathEncoding = ftpPathEncoding
                            )
                        )
                    )
                    scope.launch {
                        networkState.addNetwork(network, saveToDatabase)
                        navigator.pop()
                    }
                }

                NetworkAddProtocol.SFTP -> {
                    val parsedHost = sftpParsedHost ?: return@save
                    if (nameError || sftpHostError) return@save
                    val network = Network(
                        name = networkName.trim(),
                        pathSeparator = "/",
                        protocol = NetworkProtocol.SFTP.name,
                        host = parsedHost.normalizedHost,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            sftp = SftpDriveExtras(
                                privateKey = sftpPrivateKey,
                                knownHosts = sftpKnownHosts
                            )
                        )
                    )
                    scope.launch {
                        networkState.addNetwork(network, saveToDatabase)
                        navigator.pop()
                    }
                }

                NetworkAddProtocol.SMB -> {
                    val parsedHost = smbParsedHost ?: return@save
                    if (nameError || smbHostError || smbShareError) return@save
                    val network = Network(
                        name = networkName.trim(),
                        pathSeparator = "\\",
                        protocol = NetworkProtocol.SMB.name,
                        host = parsedHost.normalizedHost,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            smb = SmbDriveExtras(
                                share = smbShareName.trim(),
                                domain = smbDomain.trim()
                            )
                        )
                    )
                    scope.launch {
                        networkState.addNetwork(network, saveToDatabase)
                        navigator.pop()
                    }
                }

                NetworkAddProtocol.WebDav -> {
                    if (nameError || webDavHostError) return@save
                    val resolvedHost = webDavParsedHost?.normalizedBaseUrl ?: networkHost.trim()
                    val network = Network(
                        name = networkName.trim(),
                        pathSeparator = "/",
                        protocol = NetworkProtocol.WebDav.name,
                        host = resolvedHost,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            webdav = WebDavDriveExtras(
                                authType = webDavAuthType,
                                token = webDavToken,
                                tokenHeaderName = webDavTokenHeaderName.trim().ifBlank { "Authorization" },
                                tokenPrefix = webDavTokenPrefix,
                                headers = webDavHeaders.toHeaderMap()
                            )
                        )
                    )
                    scope.launch {
                        networkState.addNetwork(network, saveToDatabase)
                        navigator.pop()
                    }
                }

                NetworkAddProtocol.S3 -> {
                    if (nameError || s3HostError || s3AccessKeyError || s3SecretKeyError || s3BucketError || s3RegionError) {
                        return@save
                    }
                    val parsedEndpoint = s3ParsedEndpoint ?: return@save
                    val resolvedEndpoint = parsedEndpoint.normalizedBaseUrl
                    val network = Network(
                        name = networkName.trim(),
                        pathSeparator = "/",
                        protocol = NetworkProtocol.S3.name,
                        host = resolvedEndpoint,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            s3 = S3DriveExtras(
                                bucket = s3Bucket.trim(),
                                region = s3Region.trim(),
                                endpoint = resolvedEndpoint,
                                sessionToken = s3SessionToken.trim(),
                                forcePathStyle = s3ForcePathStyle
                            )
                        )
                    )
                    scope.launch {
                        networkState.addNetwork(network, saveToDatabase)
                        navigator.pop()
                    }
                }
            }
        }

        val handleTestClick: () -> Unit = test@{
            if (!canTest || isTesting) return@test
            val testNetwork = when (protocol) {
                NetworkAddProtocol.Share -> {
                    val link = parsedShare ?: return@test
                    NetworkShare(
                        name = shareName.trim().ifBlank { "临时连接" },
                        baseUrl = link.baseUrl,
                        password = sharePassword.trim().ifBlank { link.password.orEmpty() }
                    )
                }
                NetworkAddProtocol.FTP -> {
                    val parsedHost = ftpParsedHost ?: return@test
                    Network(
                        name = networkName.trim().ifBlank { "临时连接" },
                        pathSeparator = "/",
                        protocol = NetworkProtocol.FTP.name,
                        host = parsedHost.normalizedHost,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            ftp = FtpDriveExtras(
                                passiveMode = ftpPassiveMode,
                                ftpsEnabled = ftpFtpsEnabled,
                                pathEncoding = ftpPathEncoding
                            )
                        )
                    )
                }
                NetworkAddProtocol.SFTP -> {
                    val parsedHost = sftpParsedHost ?: return@test
                    Network(
                        name = networkName.trim().ifBlank { "临时连接" },
                        pathSeparator = "/",
                        protocol = NetworkProtocol.SFTP.name,
                        host = parsedHost.normalizedHost,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            sftp = SftpDriveExtras(
                                privateKey = sftpPrivateKey,
                                knownHosts = sftpKnownHosts
                            )
                        )
                    )
                }
                NetworkAddProtocol.SMB -> {
                    val parsedHost = smbParsedHost ?: return@test
                    Network(
                        name = networkName.trim().ifBlank { "临时连接" },
                        pathSeparator = "\\",
                        protocol = NetworkProtocol.SMB.name,
                        host = parsedHost.normalizedHost,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            smb = SmbDriveExtras(
                                share = smbShareName.trim(),
                                domain = smbDomain.trim()
                            )
                        )
                    )
                }
                NetworkAddProtocol.WebDav -> {
                    val resolvedHost = webDavParsedHost?.normalizedBaseUrl ?: networkHost.trim()
                    Network(
                        name = networkName.trim().ifBlank { "临时连接" },
                        pathSeparator = "/",
                        protocol = NetworkProtocol.WebDav.name,
                        host = resolvedHost,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            webdav = WebDavDriveExtras(
                                authType = webDavAuthType,
                                token = webDavToken,
                                tokenHeaderName = webDavTokenHeaderName.trim().ifBlank { "Authorization" },
                                tokenPrefix = webDavTokenPrefix,
                                headers = webDavHeaders.toHeaderMap()
                            )
                        )
                    )
                }
                NetworkAddProtocol.S3 -> {
                    val parsedEndpoint = s3ParsedEndpoint ?: return@test
                    val resolvedEndpoint = parsedEndpoint.normalizedBaseUrl
                    Network(
                        name = networkName.trim().ifBlank { "临时连接" },
                        pathSeparator = "/",
                        protocol = NetworkProtocol.S3.name,
                        host = resolvedEndpoint,
                        username = networkUsername.trim(),
                        password = networkPassword,
                        extras = NetworkDriveExtras(
                            s3 = S3DriveExtras(
                                bucket = s3Bucket.trim(),
                                region = s3Region.trim(),
                                endpoint = resolvedEndpoint,
                                sessionToken = s3SessionToken.trim(),
                                forcePathStyle = s3ForcePathStyle
                            )
                        )
                    )
                }
            }
            scope.launch {
                isTesting = true
                try {
                    val rootPath = testNetwork.getRootPaths().firstOrNull()?.path
                        ?: testNetwork.pathSeparator
                    val result = withContext(Dispatchers.Default) {
                        testNetwork.getList(rootPath)
                    }
                    val message = if (result.isSuccess) {
                        "连接成功"
                    } else {
                        val reason = result.exceptionOrNull()?.message?.ifBlank { null }
                        reason?.let { "连接失败：$it" } ?: "连接失败"
                    }
                    snackbarHostState.showSnackbar(message)
                } catch (t: Throwable) {
                    val reason = t.message?.ifBlank { null }
                    val message = when {
                        reason?.contains("Fail to fetch", ignoreCase = true) == true ||
                                reason?.contains("Failed to fetch", ignoreCase = true) == true ->
                            "连接失败：浏览器无法访问目标服务（请检查 endpoint / CORS / HTTPS 证书）"
                        else -> reason?.let { "连接失败：$it" } ?: "连接失败"
                    }
                    snackbarHostState.showSnackbar(message)
                } finally {
                    testNetwork.disconnect()
                    isTesting = false
                }
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("新增网络") },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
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
                        containerColor = fabContainerColor,
                        contentColor = fabContentColor
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "保存")
                    }
                    ExtendedFloatingActionButton(
                        onClick = handleTestClick,
                        icon = {
                            if (isTesting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.padding(2.dp).size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Default.Link, contentDescription = null)
                            }
                        },
                        text = { Text(if (isTesting) "测试中…" else "测试连接") },
                        containerColor = testContainerColor,
                        contentColor = testContentColor
                    )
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
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EditableExposedDropdownMenu(
                        options = protocolOptions,
                        value = protocol.label,
                        readOnly = true,
                        onValueChange = { label -> protocol = NetworkAddProtocol.fromLabel(label) },
                        label = { Text("协议") },
                        optionEnabled = { label ->
                            val option = NetworkAddProtocol.fromLabel(label)
                            when (option) {
                                NetworkAddProtocol.S3 -> isS3SupportedPlatform
                                else -> !isWebPlatform || option.isWebSupported
                            }
                        },
                        optionContent = { label ->
                            val option = NetworkAddProtocol.fromLabel(label)
                            val supported = when (option) {
                                NetworkAddProtocol.S3 -> isS3SupportedPlatform
                                else -> !isWebPlatform || option.isWebSupported
                            }
                            if (!supported) {
                                Text("${option.label}（不支持）")
                            } else {
                                Text(option.label)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (showUnsupportedHint) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = unsupportedHint,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.tertiary
                        )
                    }
                }

                when (protocol) {
                    NetworkAddProtocol.Share -> {
                        NetworkShareForm(
                            name = shareName,
                            onNameChange = { shareName = it },
                            nameError = false,
                            showNameHint = true,
                            address = shareAddress,
                            onAddressChange = { shareAddress = it },
                            addressError = shareError,
                            addressErrorMessage = shareErrorMessage,
                            resolvedBaseUrl = resolvedBaseUrl,
                            password = sharePassword,
                            onPasswordChange = { sharePassword = it },
                            passwordLabel = "访问密码(可选)",
                            parsedShare = parsedShare
                        )
                    }

                    NetworkAddProtocol.FTP -> {
                        val resolvedAddress = ftpParsedHost?.displayAddress.orEmpty()
                        NetworkFtpForm(
                            name = networkName,
                            onNameChange = { networkName = it },
                            nameError = nameError,
                            host = networkHost,
                            onHostChange = { networkHost = it },
                            hostError = ftpHostError,
                            hostErrorMessage = ftpHostErrorMessage,
                            resolvedBaseUrl = resolvedAddress,
                            username = networkUsername,
                            onUsernameChange = { networkUsername = it },
                            password = networkPassword,
                            onPasswordChange = { networkPassword = it },
                            passiveMode = ftpPassiveMode,
                            onPassiveModeChange = { ftpPassiveMode = it },
                            ftpsEnabled = ftpFtpsEnabled,
                            onFtpsEnabledChange = { ftpFtpsEnabled = it },
                            pathEncoding = ftpPathEncoding,
                            onPathEncodingChange = { ftpPathEncoding = it }
                        )
                    }

                    NetworkAddProtocol.SFTP -> {
                        val resolvedAddress = sftpParsedHost?.displayAddress.orEmpty()
                        NetworkSftpForm(
                            name = networkName,
                            onNameChange = { networkName = it },
                            nameError = nameError,
                            host = networkHost,
                            onHostChange = { networkHost = it },
                            hostError = sftpHostError,
                            hostErrorMessage = sftpHostErrorMessage,
                            resolvedBaseUrl = resolvedAddress,
                            username = networkUsername,
                            onUsernameChange = { networkUsername = it },
                            password = networkPassword,
                            onPasswordChange = { networkPassword = it },
                            privateKey = sftpPrivateKey,
                            onPrivateKeyChange = { sftpPrivateKey = it },
                            knownHosts = sftpKnownHosts,
                            onKnownHostsChange = { sftpKnownHosts = it }
                        )
                    }

                    NetworkAddProtocol.SMB -> {
                        val resolvedAddress = smbParsedHost?.displayAddress.orEmpty()
                        NetworkSmbForm(
                            name = networkName,
                            onNameChange = { networkName = it },
                            nameError = nameError,
                            host = networkHost,
                            onHostChange = { networkHost = it },
                            hostError = smbHostError,
                            hostErrorMessage = smbHostErrorMessage,
                            resolvedBaseUrl = resolvedAddress,
                            username = networkUsername,
                            onUsernameChange = { networkUsername = it },
                            password = networkPassword,
                            onPasswordChange = { networkPassword = it },
                            shareName = smbShareName,
                            onShareNameChange = { smbShareName = it },
                            shareNameError = smbShareError,
                            domain = smbDomain,
                            onDomainChange = { smbDomain = it }
                        )
                    }

                    NetworkAddProtocol.WebDav -> {
                        NetworkWebDavForm(
                            name = networkName,
                            onNameChange = { networkName = it },
                            nameError = nameError,
                            host = networkHost,
                            onHostChange = { networkHost = it },
                            hostError = webDavHostError,
                            hostErrorMessage = webDavHostErrorMessage,
                            resolvedBaseUrl = webDavParsedHost?.displayAddress.orEmpty(),
                            authType = webDavAuthType,
                            onAuthTypeChange = { webDavAuthType = it },
                            username = networkUsername,
                            onUsernameChange = { networkUsername = it },
                            password = networkPassword,
                            onPasswordChange = { networkPassword = it },
                            token = webDavToken,
                            onTokenChange = { webDavToken = it },
                            tokenHeaderName = webDavTokenHeaderName,
                            onTokenHeaderNameChange = { webDavTokenHeaderName = it },
                            tokenPrefix = webDavTokenPrefix,
                            onTokenPrefixChange = { webDavTokenPrefix = it },
                            headers = webDavHeaders,
                            onHeaderKeyChange = { index, value ->
                                webDavHeaders[index] = webDavHeaders[index].copy(key = value)
                            },
                            onHeaderValueChange = { index, value ->
                                webDavHeaders[index] = webDavHeaders[index].copy(value = value)
                            },
                            onAddHeader = { webDavHeaders.add(WebDavHeaderEntry("", "")) },
                            onRemoveHeader = { index ->
                                if (index in webDavHeaders.indices) webDavHeaders.removeAt(index)
                            }
                        )
                    }

                    NetworkAddProtocol.S3 -> {
                        NetworkS3Form(
                            name = networkName,
                            onNameChange = { networkName = it },
                            nameError = nameError,
                            endpoint = networkHost,
                            onEndpointChange = { networkHost = it },
                            endpointError = s3HostError,
                            endpointErrorMessage = s3HostErrorMessage,
                            resolvedEndpoint = s3ParsedEndpoint?.displayAddress.orEmpty(),
                            accessKeyId = networkUsername,
                            onAccessKeyIdChange = { networkUsername = it },
                            accessKeyIdError = s3AccessKeyError,
                            secretAccessKey = networkPassword,
                            onSecretAccessKeyChange = { networkPassword = it },
                            secretAccessKeyError = s3SecretKeyError,
                            sessionToken = s3SessionToken,
                            onSessionTokenChange = { s3SessionToken = it },
                            bucket = s3Bucket,
                            onBucketChange = { s3Bucket = it },
                            bucketError = s3BucketError,
                            region = s3Region,
                            onRegionChange = { s3Region = it },
                            regionError = s3RegionError,
                            forcePathStyle = s3ForcePathStyle,
                            onForcePathStyleChange = { s3ForcePathStyle = it }
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text("保存到数据库") },
                        trailingContent = {
                            Switch(
                                checked = saveToDatabase,
                                onCheckedChange = { saveToDatabase = it }
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

private enum class NetworkAddProtocol(
    val label: String,
    val protocol: NetworkProtocol?,
    val port: Int?,
    val isWebSupported: Boolean,
) {
    FTP("FTP", NetworkProtocol.FTP, 21, false),
    SFTP("SFTP", NetworkProtocol.SFTP, 22, false),
    SMB("SMB", NetworkProtocol.SMB, 445, false),
    S3("S3", NetworkProtocol.S3, null, false),
    WebDav("WebDav", NetworkProtocol.WebDav, 80, true),
    Share("链接分享", null, 1204, true);

    companion object {
        fun fromLabel(label: String): NetworkAddProtocol {
            return entries.firstOrNull { item -> item.label == label } ?: FTP
        }
    }
}

private fun List<WebDavHeaderEntry>.toHeaderMap(): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    for (entry in this) {
        val key = entry.key.trim()
        if (key.isNotEmpty()) {
            result[key] = entry.value
        }
    }
    return result
}
