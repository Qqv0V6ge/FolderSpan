package app.filemanager.ui.screen.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.filemanager.openUrl
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewSessionContext

@Composable
internal actual fun PluginWebViewPage(
    title: String,
    url: String,
    sessionContext: PluginWebViewSessionContext?,
    modifier: Modifier,
) {
    val openExternallyUrl = url.takeUnless(::isLocalFileUrl)

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Default.OpenInBrowser,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = "当前平台不支持嵌入式 WebView",
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            text = if (isLocalFileUrl(url)) "本地 HTML 页面" else url,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
        )
        if (openExternallyUrl != null) {
            Button(onClick = { openUrl(openExternallyUrl) }) {
                Text("在新标签页打开")
            }
        }
    }
}

private fun isLocalFileUrl(url: String): Boolean = url.startsWith("file://", ignoreCase = true)
