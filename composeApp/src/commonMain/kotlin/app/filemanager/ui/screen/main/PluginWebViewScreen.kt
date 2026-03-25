package app.filemanager.ui.screen.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import app.filemanager.openUrl
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewSessionContext
import app.filemanager.ui.screen.main.pluginwebview.isAppLocalUrl
import app.filemanager.ui.state.main.ToolboxPluginState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

private fun String.isLocalPluginUrl(): Boolean = isAppLocalUrl(this)

internal class PluginWebViewScreen(
    private val title: String,
    private val url: String,
    private val sessionContext: PluginWebViewSessionContext? = null,
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val pluginState = koinInject<ToolboxPluginState>()
        val scope = rememberCoroutineScope()
        val backgroundColor = MaterialTheme.colorScheme.background
        val openExternallyUrl = url.takeUnless { it.isLocalPluginUrl() }
        val permissionPrompt by pluginState.permissionPrompt.collectAsState()

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        if (openExternallyUrl != null) {
                            IconButton(onClick = { openUrl(openExternallyUrl) }) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = "在浏览器打开页面")
                            }
                        }
                    }
                )
            }
        ) { paddingValues ->
            PluginWebViewPage(
                title = title,
                url = url,
                sessionContext = sessionContext,
                modifier = Modifier
                    .fillMaxSize()
                    .background(backgroundColor)
                    .padding(paddingValues),
            )
        }

        if (sessionContext != null && permissionPrompt?.pluginId == sessionContext.pluginId) {
            AlertDialog(
                onDismissRequest = {
                    scope.launch {
                        pluginState.respondToPermissionPrompt(approved = false)
                    }
                },
                title = { Text("插件权限请求") },
                text = {
                    Text("${permissionPrompt?.pluginName} 请求授权：${permissionPrompt?.description.orEmpty()}")
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            scope.launch {
                                pluginState.respondToPermissionPrompt(approved = true)
                            }
                        }
                    ) {
                        Text("允许")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            scope.launch {
                                pluginState.respondToPermissionPrompt(approved = false)
                            }
                        }
                    ) {
                        Text("拒绝")
                    }
                }
            )
        }
    }
}

@Composable
internal expect fun PluginWebViewPage(
    title: String,
    url: String,
    sessionContext: PluginWebViewSessionContext?,
    modifier: Modifier,
)
