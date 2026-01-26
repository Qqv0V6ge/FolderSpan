package app.filemanager.ui.screen.network

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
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
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.NetworkState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import androidx.compose.runtime.rememberCoroutineScope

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
        val protocolLabel = formatProtocolLabel(network)
        val hostLabel = if (network is ShareNetwork) "链接地址" else "主机"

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
                        if (nameError || hostError) return@ExtendedFloatingActionButton
                        val separator = pathSeparator.ifBlank { "/" }
                        val updated = if (network is ShareNetwork) {
                            ShareNetwork(
                                name = name.trim(),
                                baseUrl = host.trim(),
                                password = password
                            )
                        } else {
                            Network(
                                name = name.trim(),
                                pathSeparator = separator,
                                protocol = network.protocol,
                                host = host.trim(),
                                username = username.trim(),
                                password = password
                            )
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                ListItem(
                    headlineContent = { Text("协议") },
                    supportingContent = { Text(protocolLabel) },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    isError = nameError,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(hostLabel) },
                    isError = hostError,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名") },
                    singleLine = true,
                    enabled = network !is ShareNetwork,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pathSeparator,
                    onValueChange = { pathSeparator = it },
                    label = { Text("路径分隔符") },
                    singleLine = true,
                    enabled = network !is ShareNetwork,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun formatProtocolLabel(network: Network): String {
    return if (network is ShareNetwork) "链接分享" else network.protocol
}
