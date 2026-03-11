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

private fun String.isLocalFileUrl(): Boolean = startsWith("file://", ignoreCase = true)

class PluginWebViewScreen(
    private val title: String,
    private val url: String,
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val backgroundColor = MaterialTheme.colorScheme.background
        val openExternallyUrl = url.takeUnless { it.isLocalFileUrl() }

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
                            IconButton(onClick = { app.filemanager.openUrl(openExternallyUrl) }) {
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
                modifier = Modifier
                    .fillMaxSize()
                    .background(backgroundColor)
                    .padding(paddingValues),
            )
        }
    }
}

@Composable
internal expect fun PluginWebViewPage(
    title: String,
    url: String,
    modifier: Modifier,
)
