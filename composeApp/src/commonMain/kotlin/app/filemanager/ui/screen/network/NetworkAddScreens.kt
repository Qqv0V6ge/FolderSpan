package app.filemanager.ui.screen.network

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import app.filemanager.data.main.ShareNetwork
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.utils.parseShareNetworkLink
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import androidx.compose.runtime.rememberCoroutineScope

class NetworkFtpAddScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        NetworkAddScreen(title = "添加 FTP", protocol = NetworkProtocol.FTP)
    }
}

class NetworkSftpAddScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        NetworkAddScreen(title = "添加 SFTP", protocol = NetworkProtocol.SFTP)
    }
}

class NetworkWebDavAddScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        NetworkAddScreen(title = "添加 WebDav", protocol = NetworkProtocol.WebDav)
    }
}

class NetworkShareAddScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        ShareNetworkAddScreen()
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun NetworkAddScreen(title: String, protocol: NetworkProtocol) {
    val navigator = LocalNavigator.currentOrThrow
    val networkState = koinInject<NetworkState>()
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var pathSeparator by remember { mutableStateOf("/") }
    var saveToDatabase by remember { mutableStateOf(true) }

    val nameError = name.isBlank()
    val hostError = host.isBlank()

    AppScaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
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
                    val network = Network(
                        name = name.trim(),
                        pathSeparator = separator,
                        protocol = protocol.name,
                        host = host.trim(),
                        username = username.trim(),
                        password = password
                    )
                    scope.launch {
                        networkState.addNetwork(network, saveToDatabase)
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
                label = { Text("主机") },
                isError = hostError,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("用户名") },
                singleLine = true,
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
                modifier = Modifier.fillMaxWidth()
            )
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

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ShareNetworkAddScreen() {
    val navigator = LocalNavigator.currentOrThrow
    val networkState = koinInject<NetworkState>()
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var saveToDatabase by remember { mutableStateOf(true) }

    val parsed = remember(address) { parseShareNetworkLink(address) }
    val isError = address.isBlank() || parsed == null
    val resolvedBaseUrl = parsed?.baseUrl.orEmpty()
    val errorMessage = when {
        address.isBlank() -> "链接地址不能为空"
        parsed == null -> "链接地址格式错误"
        else -> ""
    }

    AppScaffold(
        topBar = {
            TopAppBar(
                title = { Text("添加链接分享") },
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
                    val link = parsed ?: return@ExtendedFloatingActionButton
                    val resolvedName = name.trim().ifBlank { link.hostLabel }
                    val resolvedPassword = password.trim().ifBlank { link.password.orEmpty() }
                    val shareNetwork = ShareNetwork(
                        name = resolvedName,
                        baseUrl = link.baseUrl,
                        password = resolvedPassword
                    )
                    scope.launch {
                        networkState.addNetwork(shareNetwork, saveToDatabase)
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
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("名称") },
                supportingText = {
                    if (name.isBlank() && parsed != null) {
                        Text("留空将使用 ${parsed.hostLabel}")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text("链接地址") },
                isError = isError,
                supportingText = {
                    if (isError) {
                        Text(errorMessage, color = MaterialTheme.colorScheme.error)
                    } else {
                        Text("将使用 $resolvedBaseUrl")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("访问密码(可选)") },
                supportingText = {
                    if (password.isBlank() && parsed?.password?.isNotBlank() == true) {
                        Text("检测到链接内密码")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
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
