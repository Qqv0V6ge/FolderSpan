package app.filemanager.ui.screen.main

import app.filemanager.PlatformType
import app.filemanager.data.main.device.DeviceType
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import app.filemanager.ui.screen.device.DeviceConnectionManagementScreen
import app.filemanager.ui.screen.network.NetworkManageScreen
import app.filemanager.ui.screen.sync.SyncManageScreen
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow

private const val PLUGIN_WEBVIEW_TEST_PAGE_RELATIVE_PATH =
    "src/commonMain/composeResources/files/plugin-webview/test-page.html"
private const val ANDROID_PLUGIN_WEBVIEW_TEST_PAGE_URL =
    "file:///android_asset/compose-resources/files/plugin-webview/test-page.html"

class ToolboxScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val tools = listOf(
            ToolboxEntry(
                title = "同步管理",
                icon = Icons.Default.Sync,
                onClick = { navigator.push(SyncManageScreen) },
            ),
            ToolboxEntry(
                title = "网络管理",
                icon = Icons.Default.Language,
                onClick = { navigator.push(NetworkManageScreen()) },
            ),
            ToolboxEntry(
                title = "设备连接管理",
                icon = Icons.Default.Devices,
                onClick = { navigator.push(DeviceConnectionManagementScreen()) },
            ),
            ToolboxEntry(
                title = "WebView 测试页",
                icon = Icons.Default.Public,
                onClick = {
                    val testPageUrl = buildPluginWebViewTestPageUrl()
                    if (testPageUrl != null) {
                        navigator.push(
                            PluginWebViewScreen(
                                title = "WebView Test",
                                url = testPageUrl,
                            )
                        )
                    } else {
                        LogKit.w("WebView 测试页不可用：未找到测试页面资源")
                    }
                },
            ),
        )

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("工具箱") },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    }
                )
            }
        ) { paddingValues ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
            ) {
                items(tools, key = { item -> item.title }) { item ->
                    ToolboxGridItem(
                        item = item,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.95f),
                    )
                }
            }
        }
    }
}

private fun buildPluginWebViewTestPagePath(): String {
    val appPath = PathUtils.getAppPath().replace('\\', '/').removeSuffix("/")
    return "$appPath/$PLUGIN_WEBVIEW_TEST_PAGE_RELATIVE_PATH"
}

private fun buildPluginWebViewTestPageUrl(): String? {
    if (PlatformType == DeviceType.Android) {
        return ANDROID_PLUGIN_WEBVIEW_TEST_PAGE_URL
    }

    val path = buildPluginWebViewTestPagePath()
    return if (PathUtils.exists(path)) {
        "file://$path"
    } else {
        null
    }
}

private data class ToolboxEntry(
    val title: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

@Composable
private fun ToolboxGridItem(
    item: ToolboxEntry,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = item.onClick,
        modifier = modifier,
        shape = RoundedCornerShape(0.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.Transparent
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(38.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
        }
    }
}
