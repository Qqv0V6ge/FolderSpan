package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Settings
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
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.screen.network.NetworkManageScreen
import app.filemanager.ui.screen.network.NetworkProtocolSelectScreen
import org.koin.compose.koinInject

@Composable
fun AppDrawerNetwork() {
    val mainState = koinInject<MainState>()
    val drawerState = koinInject<DrawerState>()
    val isExpandNetwork by drawerState.isExpandNetwork.collectAsState()

    AppDrawerItem(
        "网络",
        actions = {
            Row {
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
        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Add, null) },
            label = { Text("添加网络") },
            selected = false,
            onClick = { mainState.pushScreen(NetworkProtocolSelectScreen()) },
            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
        )
    }
}
