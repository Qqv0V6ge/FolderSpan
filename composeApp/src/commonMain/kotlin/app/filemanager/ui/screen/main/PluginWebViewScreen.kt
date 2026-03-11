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
import app.filemanager.ui.screen.main.pluginwebview.buildPluginWebViewTestPageHtml
import app.filemanager.ui.components.scaffold.AppScaffold
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow

private val DEFAULT_PLUGIN_WEBVIEW_CONTENT = PluginWebViewContent.Html(buildPluginWebViewTestPageHtml())

internal sealed interface PluginWebViewContent {
    data class Url(val url: String) : PluginWebViewContent
    data class Html(val html: String) : PluginWebViewContent
}

internal fun PluginWebViewContent.openExternallyUrlOrNull(): String? =
    when (this) {
        is PluginWebViewContent.Url -> url
        is PluginWebViewContent.Html -> null
    }

internal fun PluginWebViewContent.displayText(): String =
    when (this) {
        is PluginWebViewContent.Url -> url
        is PluginWebViewContent.Html -> "内置 HTML 测试页"
    }

class PluginWebViewScreen private constructor(
    private val title: String,
    private val content: PluginWebViewContent,
) : Screen {
    constructor() : this(title = "WebView Test", content = DEFAULT_PLUGIN_WEBVIEW_CONTENT)

    constructor(
        title: String,
        url: String,
    ) : this(title = title, content = PluginWebViewContent.Url(url))

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val backgroundColor = MaterialTheme.colorScheme.background
        val openExternallyUrl = content.openExternallyUrlOrNull()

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
                content = content,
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
    content: PluginWebViewContent,
    modifier: Modifier,
)
