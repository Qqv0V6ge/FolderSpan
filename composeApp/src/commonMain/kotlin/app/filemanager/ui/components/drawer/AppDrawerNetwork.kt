package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.data.main.Network
import app.filemanager.data.main.network.NetowrkShare
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.screen.network.NetworkAddEntryScreen
import app.filemanager.ui.screen.network.NetworkManageScreen
import org.koin.compose.koinInject

@Composable
fun AppDrawerNetwork() {
    val mainState = koinInject<MainState>()
    val fileState = koinInject<FileState>()
    val networkState = koinInject<NetworkState>()
    val drawerState = koinInject<DrawerState>()
    val isExpandNetwork by drawerState.isExpandNetwork.collectAsState()
    val currentDesk by fileState.deskType.collectAsState()
    val isLoading by fileState.isLoading.collectAsState()

    AppDrawerItem(
        "网络",
        actions = {
            Row {
                Icon(
                    Icons.Default.Add,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { mainState.pushScreen(NetworkAddEntryScreen()) }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.Settings,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { mainState.pushScreen(NetworkManageScreen()) }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (isExpandNetwork) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { drawerState.updateExpandNetwork(!isExpandNetwork) }
                )
            }
        }
    ) {
        if (!isExpandNetwork) return@AppDrawerItem
        for (entry in networkState.connectedEntries) {
            val network = entry.network
            val protocolLabel = formatProtocolLabel(network)
            val isConnecting = currentDesk is Network && currentDesk == network && isLoading
            NavigationDrawerItem(
                icon = {
                    if (isConnecting) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    } else {
                        Icon(Icons.Default.Language, contentDescription = null)
                    }
                },
                label = { Text("${network.name} ($protocolLabel)") },
                selected = false,
                badge = {
                    if (isConnecting) {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.tertiary
                        ) { Text("连接中") }
                    } else {
                        Icon(
                            Icons.Default.Close,
                            "断开连接",
                            Modifier
                                .clip(RoundedCornerShape(25.dp))
                                .clickable {
                                    if (network is NetowrkShare) {
                                        network.disconnect()
                                    }
                                    networkState.connectedEntries.removeAll { item -> item.id == entry.id }
                                    if (currentDesk is Network && currentDesk == network) {
                                        fileState.updateDesk(FileProtocol.Local, Local())
                                    }
                                }
                        )
                    }
                },
                onClick = { fileState.updateDesk(FileProtocol.Network, network) },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
        }
    }
}

private fun formatProtocolLabel(network: Network): String {
    return if (network is NetowrkShare) "链接分享" else network.protocol
}
