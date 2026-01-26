package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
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
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.main.NetworkState
import org.koin.compose.koinInject

@Composable
fun AppDrawerNetwork() {
    val networkState = koinInject<NetworkState>()
    if (networkState.networks.isEmpty()) return

    val fileState = koinInject<FileState>()
    val drawerState = koinInject<DrawerState>()
    val isExpandNetwork by drawerState.isExpandNetwork.collectAsState()

    AppDrawerItem(
        "网络",
        actions = {
            Icon(
                if (isExpandNetwork) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                null,
                Modifier.clip(RoundedCornerShape(25.dp))
                    .clickable { drawerState.updateExpandNetwork(!isExpandNetwork) }
            )
        }
    ) {
        if (!isExpandNetwork) return@AppDrawerItem
        for (network in networkState.networks) {
            NavigationDrawerItem(
                icon = { Icon(Icons.Default.Public, null) },
                label = { Text(network.name) },
                selected = false,
                badge = {
                    Icon(
                        Icons.Default.Close,
                        "移除",
                        Modifier
                            .clip(RoundedCornerShape(25.dp))
                            .clickable {
                                networkState.networks.remove(network)
                                val currentDesk = fileState.deskType.value
                                if (currentDesk is Network && currentDesk == network) {
                                    fileState.updateDesk(FileProtocol.Local, Local())
                                }
                            }
                    )
                },
                onClick = {
                    fileState.updateDesk(FileProtocol.Network, network)
                },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
        }
    }
}
