package app.filemanager.ui.screen.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.filemanager.ui.components.scaffold.AppScaffold
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow

private const val DEFAULT_PLUGIN_WEBVIEW_URL = "https://cn.bing.com"

class PluginWebViewScreen(
    private val title: String = "WebView 文件桥接",
    private val url: String = DEFAULT_PLUGIN_WEBVIEW_URL,
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val backgroundColor = MaterialTheme.colorScheme.background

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
                        IconButton(onClick = { app.filemanager.openUrl(url) }) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = "在浏览器打开文档")
                        }
                    }
                )
            }
        ) { paddingValues ->
            PluginWebViewPage(
                title = title,
                url = url,
                modifier = Modifier
                    .fillMaxSize()
                    .background(backgroundColor)
                    .padding(paddingValues),
            )
        }
    }
}

@Composable
expect fun PluginWebViewPage(
    title: String,
    url: String,
    modifier: Modifier,
)
