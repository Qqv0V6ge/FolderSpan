package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Share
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
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.extensions.DeviceIcon
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.DrawerState
import org.koin.compose.koinInject
@Composable
fun AppDrawerShare() {
    val deviceState = koinInject<DeviceState>()
    if (deviceState.shares.isEmpty()) return

    val fileState = koinInject<FileState>()

    val drawerState = koinInject<DrawerState>()
    val isExpandShare by drawerState.isExpandShare.collectAsState()

    AppDrawerItem(
        "分享",
        actions = {
            Icon(
                if (isExpandShare) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                null,
                Modifier.clip(RoundedCornerShape(25.dp))
                    .clickable { drawerState.updateExpandShare(!isExpandShare) }
            )
        }
    ) {
        if (!isExpandShare) return@AppDrawerItem
        for ((index, share) in deviceState.shares.withIndex()) {
            NavigationDrawerItem(
                icon = {
                    if (share.protocol == ShareProtocol.System) {
                        Icon(Icons.Default.Share, contentDescription = "来自其他应用")
                    } else {
                        share.type.DeviceIcon()
                    }
                },
                label = { Text(share.name) },
                selected = false,
                badge = {
                    Icon(
                        Icons.Default.Close,
                        "取消连接",
                        Modifier
                            .clip(RoundedCornerShape(25.dp))
                            .clickable {
                                if (share.clientManager.disconnect()) {
                                    deviceState.shares.remove(share)
                                    fileState.updateDesk(FileProtocol.Local, Local())
                                }
                            }
                    )
                },
                onClick = {
                    deviceState.shares.firstOrNull {
                        item -> item.id == share.id && item.protocol == share.protocol
                    }?.let { item ->
                        fileState.updateDesk(FileProtocol.Share, item)
                    }
                },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
        }
    }
}
