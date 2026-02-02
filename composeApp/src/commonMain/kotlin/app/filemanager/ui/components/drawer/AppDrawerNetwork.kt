package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkShare
import app.filemanager.ui.components.dialog.NetworkConnectDialog
import app.filemanager.ui.screen.network.NetworkAddEntryScreen
import app.filemanager.ui.screen.network.NetworkManageScreen
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.NetworkState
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
    var pendingConnect by remember { mutableStateOf<app.filemanager.data.main.network.NetworkEntry?>(null) }
    val pinnedEntries = networkState.entries
        .filter { entry ->
            entry.network.pinned &&
                networkState.connectedEntries.none { connected -> connected.id == entry.id }
        }
        .sortedBy { entry -> entry.network.name.lowercase() }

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
                                    network.disconnect()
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
        if (pinnedEntries.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            for (entry in pinnedEntries) {
                val network = entry.network
                val protocolLabel = formatProtocolLabel(network)
                NavigationDrawerItem(
                    icon = { Icon(Icons.Default.Language, contentDescription = null) },
                    label = { Text("${network.name} ($protocolLabel)") },
                    selected = false,
                    onClick = {
                        val isConnected = networkState.connectedEntries.any { item -> item.id == entry.id }
                        if (isConnected) {
                            fileState.updateDesk(FileProtocol.Network, network)
                        } else {
                            pendingConnect = entry
                        }
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
            }
        }
    }

    pendingConnect?.let { entry ->
        NetworkConnectDialog(
            name = entry.network.name,
            onDismissRequest = { pendingConnect = null },
            onConfirm = {
                pendingConnect = null
                networkState.connectEntry(entry)
                fileState.updateDesk(FileProtocol.Network, entry.network)
            }
        )
    }
}

private fun formatProtocolLabel(network: Network): String {
    return if (network is NetworkShare) "链接分享" else network.protocol
}
