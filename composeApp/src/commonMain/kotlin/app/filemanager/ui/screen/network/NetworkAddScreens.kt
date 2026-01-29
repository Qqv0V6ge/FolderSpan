package app.filemanager.ui.screen.network

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.Network
import app.filemanager.data.main.NetworkProtocol
import app.filemanager.data.main.network.NetowrkShare
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.network.form.NetworkShareForm
import app.filemanager.ui.screen.network.form.NetworkStandardForm
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.utils.parseShareNetworkLink
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import androidx.compose.runtime.rememberCoroutineScope
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu

class NetworkAddEntryScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val networkState = koinInject<NetworkState>()
        val scope = rememberCoroutineScope()

        var protocol by remember { mutableStateOf(NetworkAddProtocol.FTP) }
        val protocolOptions = remember { NetworkAddProtocol.entries.map { item -> item.label } }

        var networkName by remember { mutableStateOf("") }
        var networkHost by remember { mutableStateOf("") }
        var networkUsername by remember { mutableStateOf("") }
        var networkPassword by remember { mutableStateOf("") }
        var networkPathSeparator by remember { mutableStateOf("/") }

        var shareName by remember { mutableStateOf("") }
        var shareAddress by remember { mutableStateOf("") }
        var sharePassword by remember { mutableStateOf("") }

        var saveToDatabase by remember { mutableStateOf(true) }

        val nameError = networkName.isBlank()
        val hostError = networkHost.isBlank()

        val parsedShare = remember(shareAddress, protocol) {
            parseShareNetworkLink(shareAddress, protocol.port)
        }
        val shareError = shareAddress.isBlank() || parsedShare == null
        val resolvedBaseUrl = parsedShare?.baseUrl.orEmpty()
        val shareErrorMessage = when {
            shareAddress.isBlank() -> "链接地址不能为空"
            parsedShare == null -> "链接地址格式错误"
            else -> ""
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
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = {
                        when (protocol) {
                            NetworkAddProtocol.Share -> {
                                val link = parsedShare ?: return@ExtendedFloatingActionButton
                                val resolvedName = shareName.trim().ifBlank { link.hostLabel }
                                val resolvedPassword = sharePassword.trim().ifBlank { link.password.orEmpty() }
                                val shareNetwork = NetowrkShare(
                                    name = resolvedName,
                                    baseUrl = link.baseUrl,
                                    password = resolvedPassword
                                )
                                scope.launch {
                                    networkState.addNetwork(shareNetwork, saveToDatabase)
                                }
                                navigator.pop()
                            }

                            else -> {
                                if (nameError || hostError) return@ExtendedFloatingActionButton
                                val separator = networkPathSeparator.ifBlank { "/" }
                                val network = Network(
                                    name = networkName.trim(),
                                    pathSeparator = separator,
                                    protocol = protocol.protocol?.name.orEmpty(),
                                    host = networkHost.trim(),
                                    username = networkUsername.trim(),
                                    password = networkPassword
                                )
                                scope.launch {
                                    networkState.addNetwork(network, saveToDatabase)
                                }
                                navigator.pop()
                            }
                        }
                    },
                    icon = { Icon(Icons.Default.Done, contentDescription = null) },
                    text = { Text("保存") }
                )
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
                        modifier = Modifier.fillMaxWidth()
                    )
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

                    else -> {
                        NetworkStandardForm(
                            name = networkName,
                            onNameChange = { networkName = it },
                            nameError = nameError,
                            host = networkHost,
                            onHostChange = { networkHost = it },
                            hostError = hostError,
                            username = networkUsername,
                            onUsernameChange = { networkUsername = it },
                            password = networkPassword,
                            onPasswordChange = { networkPassword = it },
                            pathSeparator = networkPathSeparator,
                            onPathSeparatorChange = { networkPathSeparator = it },
                            showPathSeparatorHint = false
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

private enum class NetworkAddProtocol(val label: String, val protocol: NetworkProtocol?, val port: Int?) {
    FTP("FTP", NetworkProtocol.FTP, 21),
    SFTP("SFTP", NetworkProtocol.SFTP, 22),
    WebDav("WebDav", NetworkProtocol.WebDav, 80),
    Share("链接分享", null, 1204);

    companion object {
        fun fromLabel(label: String): NetworkAddProtocol {
            return entries.firstOrNull { item -> item.label == label } ?: FTP
        }
    }
}
