package app.filemanager.ui.screen.network

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.MainState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject

class NetworkProtocolSelectScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val mainState = koinInject<MainState>()
        val protocols = listOf(
            ProtocolItem("FTP") { mainState.pushScreen(NetworkFtpAddScreen()) },
            ProtocolItem("SFTP") { mainState.pushScreen(NetworkSftpAddScreen()) },
            ProtocolItem("WebDav") { mainState.pushScreen(NetworkWebDavAddScreen()) },
            ProtocolItem("链接分享") { mainState.pushScreen(NetworkShareAddScreen()) },
        )

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("选择网络服务") },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    }
                )
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                items(protocols) { protocol ->
                    ListItem(
                        headlineContent = { Text(protocol.label) },
                        trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                protocol.onClick()
                            }
                    )
                }
            }
        }
    }
}

private data class ProtocolItem(
    val label: String,
    val onClick: () -> Unit
)
