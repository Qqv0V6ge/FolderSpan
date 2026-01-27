package app.filemanager.ui.screen.network

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Network
import app.filemanager.data.main.NetworkEntry
import app.filemanager.data.main.ShareNetwork
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.network.form.NetworkShareForm
import app.filemanager.ui.screen.network.form.NetworkStandardForm
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.NetworkState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import androidx.compose.runtime.rememberCoroutineScope
import app.filemanager.utils.parseShareNetworkLink
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class NetworkEditScreen(
    private val entry: NetworkEntry,
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val networkState = koinInject<NetworkState>()
        val fileState = koinInject<FileState>()
        val scope = rememberCoroutineScope()
        val network = entry.network
        var name by remember { mutableStateOf(network.name) }
        var host by remember { mutableStateOf(network.host) }
        var username by remember { mutableStateOf(network.username) }
        var password by remember { mutableStateOf(network.password) }
        var pathSeparator by remember { mutableStateOf(network.pathSeparator) }

        val nameError = name.isBlank()
        val hostError = host.isBlank()
        val parsedShare = remember(host) { parseShareNetworkLink(host) }
        val shareError = host.isBlank() || parsedShare == null
        val resolvedBaseUrl = parsedShare?.baseUrl.orEmpty()
        val shareErrorMessage = when {
            host.isBlank() -> "链接地址不能为空"
            parsedShare == null -> "链接地址格式错误"
            else -> ""
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("编辑网络") },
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
                        val separator = pathSeparator.ifBlank { "/" }
                        val updated = when (network) {
                            is ShareNetwork -> {
                                if (nameError) return@ExtendedFloatingActionButton
                                val link = parsedShare ?: return@ExtendedFloatingActionButton
                                val resolvedPassword = password.trim().ifBlank { link.password.orEmpty() }
                                ShareNetwork(
                                    name = name.trim(),
                                    baseUrl = link.baseUrl,
                                    password = resolvedPassword,
                                    pathSeparator = separator,
                                    username = username.trim()
                                )
                            }

                            else -> {
                                if (nameError || hostError) return@ExtendedFloatingActionButton
                                Network(
                                    name = name.trim(),
                                    pathSeparator = separator,
                                    protocol = network.protocol,
                                    host = host.trim(),
                                    username = username.trim(),
                                    password = password
                                )
                            }
                        }
                        val isCurrent = fileState.deskType.value === entry.network
                        scope.launch {
                            networkState.updateEntry(entry, updated)
                            if (isCurrent) {
                                fileState.updateDesk(FileProtocol.Network, updated)
                            }
                        }
                        navigator.pop()
                    },
                    icon = { Icon(Icons.Default.Done, contentDescription = null) },
                    text = { Text("保存") }
                )
            }
        ) { padding ->
            when (network) {
                is ShareNetwork -> {
                    NetworkShareForm(
                        name = name,
                        onNameChange = { name = it },
                        nameError = nameError,
                        showNameHint = false,
                        address = host,
                        onAddressChange = { host = it },
                        addressError = shareError,
                        addressErrorMessage = shareErrorMessage,
                        resolvedBaseUrl = resolvedBaseUrl,
                        password = password,
                        onPasswordChange = { password = it },
                        passwordLabel = "访问密码",
                        parsedShare = parsedShare,
                        showSections = true,
                        itemSpacing = 16.dp,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }

                else -> {
                    NetworkStandardForm(
                        name = name,
                        onNameChange = { name = it },
                        nameError = nameError,
                        host = host,
                        onHostChange = { host = it },
                        hostError = hostError,
                        username = username,
                        onUsernameChange = { username = it },
                        password = password,
                        onPasswordChange = { password = it },
                        pathSeparator = pathSeparator,
                        onPathSeparatorChange = { pathSeparator = it },
                        showSections = true,
                        showPathSeparatorHint = true,
                        itemSpacing = 16.dp,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            }
        }
    }
}

@Composable
internal fun NetworkEditSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary
    )
}
