package com.folderspan.ui.screen.main

import strings.AppStrings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.screen.device.DeviceMessagesScreen
import com.folderspan.ui.screen.device.DeviceScreen
import com.folderspan.ui.screen.file.filter.FileFilterScreen
import com.folderspan.ui.screen.file.share.FileShareManageScreen
import com.folderspan.ui.screen.mcp.McpManageScreen
import com.folderspan.ui.screen.network.NetworkManageScreen
import com.folderspan.ui.screen.sync.SyncManageScreen
import com.folderspan.utils.SettingsUtils

internal class ToolboxScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val tools = listOf(
            ToolboxEntry(
                id = "transfer-assistant",
                title = AppStrings.transfer_assistant,
                icon = Icons.Default.Forum,
                onClick = { navigator.push(DeviceMessagesScreen()) },
            ),
            ToolboxEntry(
                id = "devices",
                title = AppStrings.ui_device_management,
                icon = Icons.Default.Devices,
                onClick = { navigator.push(DeviceScreen()) },
            ),
            ToolboxEntry(
                id = "shares",
                title = AppStrings.ui_share_management,
                icon = Icons.Default.Share,
                onClick = { navigator.push(FileShareManageScreen()) },
            ),
            ToolboxEntry(
                id = "network",
                title = AppStrings.ui_network_management,
                icon = Icons.Default.Language,
                onClick = { navigator.push(NetworkManageScreen()) },
            ),
            ToolboxEntry(
                id = "sync",
                title = AppStrings.ui_synchronization_management,
                icon = Icons.Default.Sync,
                onClick = { navigator.push(SyncManageScreen) },
            ),
            ToolboxEntry(
                id = "filters",
                title = AppStrings.ui_filter_type,
                icon = Icons.Default.GridView,
                onClick = { navigator.push(FileFilterScreen()) },
            ),
            ToolboxEntry(
                id = "mcp",
                title = AppStrings.ui_mcp,
                icon = Icons.Default.SettingsEthernet,
                onClick = { navigator.push(McpManageScreen) },
            ),
            ToolboxEntry(
                id = "downloads",
                title = AppStrings.download_manager_title,
                icon = Icons.Default.FileDownload,
                onClick = {
                    if (SettingsUtils.ensureSoftwareConsent()) {
                        navigator.push(UrlDownloadManagerScreen())
                    }
                },
            ),
        )

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(AppStrings.ui_toolbox) },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                )
            },
        ) { paddingValues ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "system-tools") {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        tools.forEach { entry ->
                            ToolboxSystemTile(
                                item = entry,
                                modifier = Modifier.width(82.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class ToolboxEntry(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

@Composable
private fun ToolboxSystemTile(
    item: ToolboxEntry,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = item.onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
